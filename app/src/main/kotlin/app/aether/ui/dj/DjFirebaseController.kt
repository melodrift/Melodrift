package app.aether.ui.dj

import android.content.Context
import android.util.Log
import app.aether.BuildConfig
import app.aether.core.model.Track
import app.aether.player.dj.DjControls
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Remote DJ control over Firebase Realtime Database (docs/firebase-dj.md).
 *
 * A trusted sender (Muse, via the Firebase Admin SDK / REST) writes a command to
 * `dj/commands/{id}` in the `dj-control` project. This controller listens for it,
 * runs it through the same validated [prepareDjActions] path the built-in AI DJ
 * uses, then writes the result to `dj/ack/{id}` and the fresh deck state to
 * `dj/status`. Nothing here invents a second DJ API: the ops, ranges and limits
 * are exactly the AI DJ's (`DjAiClient.instructions`).
 *
 * Command shape — either a batch, or one action on its own:
 * ```
 * {"id": "-Nxxx", "message": "Play Soni on Deck B, then blend",
 *  "actions": [{"op": "load", "deck": "B", "trackId": "ytm:abc"},
 *              {"op": "play", "deck": "B"},
 *              {"op": "blend", "value": 8}]}
 * ```
 * `load` takes a `track` index (as in the AI DJ), a `trackId`, or a `title`
 * matched against the same 100-track catalogue the AI DJ sees (queue + liked
 * + on-phone). Firebase-only extras, handled here before [prepareDjActions]:
 * `open`, `close`, `reset` and `status` (publish deck state, run nothing).
 *
 * Inactive by default: it starts only when `firebase.properties` supplied the
 * Firebase config at build time (see `app/build.gradle.kts`). With no config
 * the app builds and runs exactly as before, and CI needs nothing extra.
 * The database is in locked mode; the app signs in anonymously and its UID is
 * published to `dj/device` so the owner can lock the rules to that UID.
 */
class DjFirebaseController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val dj: DjControls,
    private val tracks: () -> List<Track>,
    private val setAutomix: (Boolean) -> Unit,
) {
    private var commandsRef: DatabaseReference? = null
    private var listener: ChildEventListener? = null
    private val processed = HashSet<String>()

    fun start() {
        if (BuildConfig.FIREBASE_DATABASE_URL.isBlank() ||
            BuildConfig.FIREBASE_API_KEY.isBlank() ||
            BuildConfig.FIREBASE_APP_ID.isBlank()
        ) {
            Log.i(TAG, "Firebase DJ off: no Firebase config in this build (docs/firebase-dj.md).")
            return
        }
        scope.launch {
            runCatching { initFirebase() }.onFailure { error ->
                Log.w(TAG, "Firebase DJ could not start: ${error.message}")
            }
        }
    }

    fun stop() {
        listener?.let { commandsRef?.removeEventListener(it) }
        listener = null
        commandsRef = null
    }

    private fun initFirebase() {
        val app = FirebaseApp.getApps(context).firstOrNull() ?: FirebaseApp.initializeApp(
            context,
            FirebaseOptions.Builder()
                .setApplicationId(BuildConfig.FIREBASE_APP_ID)
                .setApiKey(BuildConfig.FIREBASE_API_KEY)
                .setDatabaseUrl(BuildConfig.FIREBASE_DATABASE_URL)
                .apply { if (BuildConfig.FIREBASE_PROJECT_ID.isNotBlank()) setProjectId(BuildConfig.FIREBASE_PROJECT_ID) }
                .build(),
        )
        val db = FirebaseDatabase.getInstance(app)
        commandsRef = db.reference.child("dj").child("commands")
        FirebaseAuth.getInstance(app).signInAnonymously()
            .addOnSuccessListener { result ->
                val uid = result.user?.uid ?: return@addOnSuccessListener
                db.reference.child("dj").child("device").setValue(
                    mapOf("uid" to uid, "appId" to BuildConfig.FIREBASE_APP_ID,
                        "version" to BuildConfig.VERSION_NAME, "at" to System.currentTimeMillis()),
                )
                attachListener(db)
                Log.i(TAG, "Firebase DJ listening as $uid")
            }
            .addOnFailureListener { error ->
                Log.w(TAG, "Firebase DJ anonymous sign-in failed: ${error.message}")
            }
    }

    private fun attachListener(db: FirebaseDatabase) {
        val ref = commandsRef ?: return
        val listener = object : ChildEventListener {
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                val id = snapshot.key ?: return
                if (!processed.add(id)) return
                // Only act on commands still marked pending (or with no status yet).
                val status = snapshot.child("status").getValue(String::class.java)
                if (status != null && status != "pending") return
                scope.launch { runCommand(db, id, snapshot) }
            }

            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) = Unit
            override fun onChildRemoved(snapshot: DataSnapshot) = Unit
            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) = Unit
            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "Firebase DJ listener cancelled: ${error.message}")
            }
        }
        this.listener = listener
        ref.addChildEventListener(listener)
    }

    private fun runCommand(db: FirebaseDatabase, id: String, snapshot: DataSnapshot) {
        val djRef = db.reference.child("dj")
        try {
            val raw = snapshot.value as? Map<*, *> ?: error("Command is not a JSON object.")
            val json = JSONObject(raw.mapKeys { it.key.toString() })
            val actions = normalizeFirebaseDjCommand(json, tracks())
            var dispatched = 0
            for (action in actions) {
                val op = (action as JSONObject).optString("op")
                when (op) {
                    "open" -> dj.open()
                    "close" -> dj.close()
                    "reset" -> dj.reset()
                    "status" -> Unit // publish below; runs nothing.
                    else -> {
                        val single = JSONArray().put(action)
                        prepareDjActions(single, dj, tracks(), setAutomix).single()()
                    }
                }
                dispatched++
            }
            publishStatus(db)
            djRef.child("commands").child(id).child("status").setValue("done")
            djRef.child("ack").child(id).setValue(
                mapOf("status" to "done", "dispatched" to dispatched,
                    "message" to json.optString("message", "Commands dispatched."),
                    "at" to System.currentTimeMillis()),
            )
        } catch (error: Exception) {
            Log.w(TAG, "Firebase DJ command $id failed: ${error.message}")
            publishStatus(db)
            djRef.child("commands").child(id).child("status").setValue("error")
            djRef.child("ack").child(id).setValue(
                mapOf("status" to "error",
                    "message" to (error.message ?: "Command failed").take(240),
                    "at" to System.currentTimeMillis()),
            )
        }
    }

    private fun publishStatus(db: FirebaseDatabase) {
        runCatching {
            // Firebase setValue takes plain Maps/Lists, not org.json types.
            db.reference.child("dj").child("status").setValue(firebaseDjStatus(dj).toPlainMap())
        }.onFailure { error -> Log.w(TAG, "Firebase DJ status publish failed: ${error.message}") }
    }

    companion object {
        private const val TAG = "DjFirebase"

        /**
         * Normalise a Firebase command into the AI DJ's `actions` array.
         * Accepts `{"actions": [...]}` or a single action object. Resolves `load`
         * by `track` index, `trackId`, or `title` against [tracks]. Throws on an
         * unknown track, a missing load target, or more than 16 actions — before
         * anything is dispatched, mirroring [prepareDjActions].
         */
        internal fun normalizeFirebaseDjCommand(raw: JSONObject, tracks: List<Track>): List<JSONObject> {
            val actionsJson = if (raw.has("actions")) raw.getJSONArray("actions") else JSONArray().put(raw)
            require(actionsJson.length() in 1..16) { "Too many AI actions." }
            return (0 until actionsJson.length()).map { index ->
                val action = actionsJson.getJSONObject(index)
                if (action.optString("op") != "load") return@map action
                if (action.has("track")) return@map action
                val resolved = when {
                    action.has("trackId") -> {
                        val wanted = action.getString("trackId")
                        tracks.indexOfFirst { it.id.value == wanted }
                            .takeIf { it >= 0 } ?: error("Unknown trackId: $wanted")
                    }
                    action.has("title") -> {
                        val wanted = action.getString("title")
                        tracks.indexOfFirst { it.title.equals(wanted, ignoreCase = true) }
                            .takeIf { it >= 0 } ?: error("Unknown track title: $wanted")
                    }
                    else -> error("load needs track, trackId or title")
                }
                JSONObject(action.toString()).put("track", resolved)
            }
        }

        /** Deck state for `dj/status`, in the AI DJ's own shape plus booth-level fields. */
        internal fun firebaseDjStatus(dj: DjControls): JSONObject {
            val state = dj.state.value
            return JSONObject()
                .put("active", state.active)
                .put("crossfader", state.crossfader)
                .put("master", state.masterDeck.name)
                .put("blendActive", state.autoBlendActive)
                .put("blendProgress", state.autoBlendProgress)
                .put("A", deckContext(state.deckA))
                .put("B", deckContext(state.deckB))
                .put("updatedAt", System.currentTimeMillis())
        }

        /** Recursively convert org.json types to the plain Maps/Lists Firebase accepts. */
        internal fun JSONObject.toPlainMap(): Map<String, Any?> {
            val out = LinkedHashMap<String, Any?>()
            keys().forEach { key -> out[key] = get(key).toPlainValue() }
            return out
        }

        private fun Any?.toPlainValue(): Any? = when (this) {
            is JSONObject -> toPlainMap()
            is JSONArray -> (0 until length()).map { get(it).toPlainValue() }
            else -> this
        }
    }
}
