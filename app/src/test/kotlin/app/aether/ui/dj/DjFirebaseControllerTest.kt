package app.aether.ui.dj

import app.aether.core.model.ArtistRef
import app.aether.core.model.MediaId
import app.aether.core.model.Track
import app.aether.player.dj.DjControls
import app.aether.ui.dj.DjFirebaseController.Companion.firebaseDjStatus
import app.aether.ui.dj.DjFirebaseController.Companion.normalizeFirebaseDjCommand
import app.aether.ui.dj.DjFirebaseController.Companion.toPlainMap
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DjFirebaseControllerTest {
    private val tracks = listOf(
        Track(MediaId("ytm:one"), "Soni De Nakhre", listOf(ArtistRef("Partner"))),
        Track(MediaId("ytm:two"), "Y Que Fue?", listOf(ArtistRef("Don Miguelo"))),
    )

    @Test fun wrapsASingleActionIntoABatch() {
        val actions = normalizeFirebaseDjCommand(
            JSONObject("""{"op":"play","deck":"A"}"""), tracks)
        assertEquals(1, actions.size)
        assertEquals("play", actions.single().getString("op"))
    }

    @Test fun passesThroughAnActionsBatch() {
        val actions = normalizeFirebaseDjCommand(
            JSONObject("""{"actions":[{"op":"pause","deck":"B"},{"op":"crossfader","value":0.5}]}"""), tracks)
        assertEquals(2, actions.size)
    }

    @Test fun resolvesLoadByTrackIdAndByTitle() {
        val byId = normalizeFirebaseDjCommand(
            JSONObject("""{"actions":[{"op":"load","deck":"B","trackId":"ytm:two"}]}"""), tracks)
        assertEquals(1, byId.single().getInt("track"))
        val byTitle = normalizeFirebaseDjCommand(
            JSONObject("""{"actions":[{"op":"load","deck":"A","title":"soni de nakhre"}]}"""), tracks)
        assertEquals(0, byTitle.single().getInt("track"))
    }

    @Test fun rejectsUnknownTracksAndMissingLoadTargets() {
        listOf(
            """{"actions":[{"op":"load","deck":"A","trackId":"ytm:nope"}]}""",
            """{"actions":[{"op":"load","deck":"A","title":"No Such Song"}]}""",
            """{"actions":[{"op":"load","deck":"A"}]}""",
        ).forEach { json ->
            assertThrows(Exception::class.java) {
                normalizeFirebaseDjCommand(JSONObject(json), tracks)
            }
        }
    }

    @Test fun rejectsUnboundedBatches() {
        val batch = JSONArray()
        repeat(17) { batch.put(JSONObject("""{"op":"cancel_blend"}""")) }
        assertThrows(Exception::class.java) {
            normalizeFirebaseDjCommand(JSONObject().put("actions", batch), tracks)
        }
    }

    @Test fun statusCarriesBothDecks() {
        val status = firebaseDjStatus(DjControls())
        assertFalse(status.getBoolean("active"))
        assertEquals("A", status.getString("master"))
        assertTrue(status.has("A"))
        assertTrue(status.has("B"))
        assertTrue(status.has("updatedAt"))
    }

    @Test fun plainMapHasNoJsonTypesLeft() {
        val plain = JSONObject()
            .put("A", JSONObject().put("eq", JSONArray(listOf(1, 1, 1))))
            .toPlainMap()
        val deck = plain["A"] as Map<*, *>
        assertEquals(listOf(1, 1, 1), deck["eq"])
    }
}
