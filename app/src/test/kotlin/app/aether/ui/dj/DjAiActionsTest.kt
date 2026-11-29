package app.aether.ui.dj

import app.aether.player.dj.DjControls
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class DjAiActionsTest {
    private val dj = DjControls()

    @Test fun validatesWholeBatchBeforeApplyingAnything() {
        var changed = false
        assertThrows(Exception::class.java) {
            prepareDjActions(JSONArray("""[{"op":"automix","enabled":true},{"op":"crossfader","value":9}]"""), dj, emptyList()) { changed = it }
        }
        assertFalse(changed)
    }

    @Test fun dispatchIsExplicit() {
        var enabled = false
        val commands = prepareDjActions(JSONArray("""[{"op":"automix","enabled":true}]"""), dj, emptyList()) { enabled = it }
        assertFalse(enabled)
        commands.single()()
        assertTrue(enabled)
    }

    @Test fun rejectsInvalidDecksAndUnknownOperations() {
        listOf("""[{"op":"play","deck":"C"}]""", """[{"op":"shell","deck":"A"}]""",
            """[{"op":"load","deck":"A","track":0}]""", """[{"op":"hotcue","deck":"A","slot":1.5}]""",
            """[{"op":"echo","deck":"A","value":0.9,"beats":1}]""").forEach { json ->
            assertThrows(Exception::class.java) { prepareDjActions(JSONArray(json), dj, emptyList()) {} }
        }
    }

    @Test fun rejectsUnboundedBatches() {
        val batch = JSONArray()
        repeat(17) { batch.put(org.json.JSONObject("""{"op":"cancel_blend"}""")) }
        assertThrows(Exception::class.java) { prepareDjActions(batch, dj, emptyList()) {} }
    }

    @Test fun refusesBlendIntoEmptyDeck() {
        val command = prepareDjActions(JSONArray("""[{"op":"blend","value":8}]"""), dj, emptyList()) {}.single()
        assertThrows(IllegalStateException::class.java) { command() }
    }
}
