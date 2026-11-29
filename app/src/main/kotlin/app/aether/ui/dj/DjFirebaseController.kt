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
import kotlinx.coroutines.Dispatchers
import com.google.firebase.database.MutableData
import com.google.firebase.database.Transaction
import org.json.JSONArray
import org.json.JSONObject

/** Optional private Firebase command channel. See docs/firebase-dj.md for provisioning and
 * delivery semantics. All ordinary actions use the existing AI DJ batch validator. */
class DjFirebaseController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val dj: DjControls,
    private val tracks: () -> List<Track>,
    private val setAutomix: (Boolean) -> Unit,
) {
    private var commandsRef: DatabaseReference? = null
    private var listener: ChildEventListener? = null
    private var generation = 0
    private var started = false

    fun start() {
        if (BuildConfig.FIREBASE_DATABASE_URL.isBlank() ||
            BuildConfig.FIREBASE_API_KEY.isBlank() ||
            BuildConfig.FIREBASE_APP_ID.isBlank() || BuildConfig.FIREBASE_PROJECT_ID.isBlank()
        ) {
            return
        }
        if (started) return
        started = true
        val session = ++generation
        scope.launch(Dispatchers.Main.immediate) {
            runCatching { initFirebase(session) }.onFailure { error ->
                started = false
                Log.w(TAG, "Firebase DJ could not start (${error.javaClass.simpleName}).")
            }
        }
    }

    fun stop() {
        started = false
        generation++
        listener?.let { commandsRef?.removeEventListener(it) }
        listener = null
        commandsRef = null
    }

    private fun initFirebase(session: Int) {
        val app = FirebaseApp.getApps(context).firstOrNull { it.name == "aura-dj" } ?: FirebaseApp.initializeApp(
            context,
            FirebaseOptions.Builder()
                .setApplicationId(BuildConfig.FIREBASE_APP_ID)
                .setApiKey(BuildConfig.FIREBASE_API_KEY)
                .setDatabaseUrl(BuildConfig.FIREBASE_DATABASE_URL)
                .apply { if (BuildConfig.FIREBASE_PROJECT_ID.isNotBlank()) setProjectId(BuildConfig.FIREBASE_PROJECT_ID) }
                .build(),
            "aura-dj",
        )
        val db = FirebaseDatabase.getInstance(app)
        commandsRef = db.reference.child("dj").child("commands")
        FirebaseAuth.getInstance(app).signInAnonymously()
            .addOnSuccessListener { result ->
                if (session != generation || !started) return@addOnSuccessListener
                val uid = result.user?.uid ?: return@addOnSuccessListener
                db.reference.child("dj").child("device").setValue(
                    mapOf("uid" to uid, "appId" to BuildConfig.FIREBASE_APP_ID,
                        "version" to BuildConfig.VERSION_NAME, "at" to System.currentTimeMillis()),
                ).addOnFailureListener { Log.w(TAG, "Firebase DJ device registration denied; check UID rules.") }
                attachListener(db, session)
                Log.i(TAG, "Firebase DJ listening as $uid")
            }
            .addOnFailureListener { error ->
                if (session == generation) started = false
                Log.w(TAG, "Firebase DJ anonymous sign-in failed (${error.javaClass.simpleName}).")
            }
    }

    private fun attachListener(db: FirebaseDatabase, session: Int) {
        val ref = commandsRef ?: return
        val callback = object : ChildEventListener {
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) = accept(snapshot)
            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) = accept(snapshot)
            private fun accept(snapshot: DataSnapshot) {
                if (session != generation || !started || snapshot.child("status").value != "pending") return
                val id = snapshot.key ?: return
                // Claim before execution: reconnects/restarts must not replay non-idempotent DJ actions.
                ref.child(id).runTransaction(object : Transaction.Handler {
                    override fun doTransaction(data: MutableData): Transaction.Result {
                        if (data.child("status").value != "pending") return Transaction.abort()
                        data.child("status").value = "processing"
                        return Transaction.success(data)
                    }
                    override fun onComplete(error: DatabaseError?, committed: Boolean, current: DataSnapshot?) {
                        if (error != null) Log.w(TAG, "Firebase DJ command claim failed (${error.code}).")
                        if (!committed || current == null || session != generation || !started) return
                        scope.launch(Dispatchers.Main.immediate) {
                            if (session == generation && started) runCommand(db, id, current)
                        }
                    }
                }, false)
            }
            override fun onChildRemoved(snapshot: DataSnapshot) = Unit
            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) = Unit
            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "Firebase DJ listener cancelled (${error.code}); check UID rules and restart the app.")
                stop()
            }
        }
        listener = callback
        ref.addChildEventListener(callback)
    }

    private fun runCommand(db: FirebaseDatabase, id: String, snapshot: DataSnapshot) {
        var dispatched = 0
        var result = "done"
        var message = "Commands dispatched."
        try {
            val raw = snapshot.value as? Map<*, *> ?: error("Command is not a JSON object.")
            val json = JSONObject(raw.mapKeys { it.key.toString() })
            val catalogue = tracks().distinctBy { it.id }.take(100)
            val actions = normalizeFirebaseDjCommand(json, catalogue)
            val commands = prepareFirebaseDjActions(actions, dj, catalogue, setAutomix)
            commands.forEach { command ->
                if (command != null) {
                    check(dj.available) { "Playback service is not ready. Open AURA and try a new command." }
                    command(); dispatched++
                }
            }
        } catch (error: Exception) {
            result = "error"
            message = (error.message ?: "Command failed").take(240)
        }
        // Atomic result: a sender never sees done without the matching ack and deck snapshot.
        db.reference.child("dj").updateChildren(mapOf(
            "status" to firebaseDjStatus(dj).toPlainMap(),
            "commands/$id/status" to result,
            "ack/$id" to mapOf("status" to result, "dispatched" to dispatched,
                "message" to message, "at" to System.currentTimeMillis()),
        )).addOnFailureListener { Log.w(TAG, "Firebase DJ acknowledgement write failed; command will not be replayed.") }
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

        /** Validate every ordinary action together before even Firebase-only actions can run. */
        internal fun prepareFirebaseDjActions(actions: List<JSONObject>, dj: DjControls,
            tracks: List<Track>, automix: (Boolean) -> Unit): List<(() -> Unit)?> {
            require(actions.size in 1..16) { "Expected 1 to 16 actions." }
            val extras = setOf("open", "close", "reset", "status")
            val ordinary = JSONArray()
            actions.filter { it.optString("op") !in extras }.forEach { ordinary.put(it) }
            val validated = prepareDjActions(ordinary, dj, tracks, automix).iterator()
            return actions.map { action ->
                when (action.getString("op")) {
                    "open" -> ({ dj.open() })
                    "close" -> ({ dj.close() })
                    "reset" -> ({ dj.reset() })
                    "status" -> null
                    else -> validated.next()
                }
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
            JSONObject.NULL -> null
            else -> this
        }
    }
}
