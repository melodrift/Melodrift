package app.aether.ui.common

import app.aether.core.model.PlaybackStatus
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KeepScreenOnTest {

    @Test
    fun `stays awake only when enabled, visible on player or lyrics, and actively playing`() {
        for (status in listOf(PlaybackStatus.PLAYING, PlaybackStatus.BUFFERING, PlaybackStatus.LOADING, PlaybackStatus.SEEKING)) {
            assertTrue(shouldKeepScreenOn(enabled = true, screenVisible = true, status = status), status.name)
            assertFalse(shouldKeepScreenOn(enabled = false, screenVisible = true, status = status), status.name)
            assertFalse(shouldKeepScreenOn(enabled = true, screenVisible = false, status = status), status.name)
        }
        for (status in listOf(PlaybackStatus.IDLE, PlaybackStatus.PAUSED, PlaybackStatus.ENDED, PlaybackStatus.ERROR)) {
            assertFalse(shouldKeepScreenOn(enabled = true, screenVisible = true, status = status), status.name)
        }
    }

    @Test
    fun `coordinator keeps display awake until both player and lyrics release their hold`() {
        val coordinator = KeepScreenCoordinator()
        val host = Any()
        val playerToken = Any()
        val lyricsToken = Any()
        var currentKeepOn = false

        coordinator.update(host, playerToken, active = true) { currentKeepOn = it }
        assertTrue(currentKeepOn)

        coordinator.update(host, lyricsToken, active = true) { currentKeepOn = it }
        assertTrue(currentKeepOn)

        // Closing Lyrics must not turn off keepScreenOn while Now Playing still holds it.
        coordinator.update(host, lyricsToken, active = false) { currentKeepOn = it }
        assertTrue(currentKeepOn)

        // Idempotent second release of an already-released token keeps Player's lock intact.
        coordinator.update(host, lyricsToken, active = false) { currentKeepOn = it }
        assertTrue(currentKeepOn)

        // Releasing the last active holder disables keepScreenOn.
        coordinator.update(host, playerToken, active = false) { currentKeepOn = it }
        assertEquals(false, currentKeepOn)
    }
}
