package app.aether.player

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

/** What the cover's morph reads each frame: where the blend is, between the engine's reports. */
class BlendTest {
    @Test
    fun itMovesOnAtItsOwnRateBetweenReports() {
        val blend = Blend("a", "b", progress = 0.25f, atNanos = 1_000_000_000L, perSecond = 0.1f)
        assertEquals(0.25f, blend.progressAt(1_000_000_000L), 1e-6f)
        assertEquals(0.35f, blend.progressAt(2_000_000_000L), 1e-6f)
    }

    @Test
    fun pausedItHoldsStill() {
        val blend = Blend("a", "b", progress = 0.6f, atNanos = 0L, perSecond = 0f)
        assertEquals(0.6f, blend.progressAt(5_000_000_000L), 1e-6f)
    }

    @Test
    fun itNeverRunsPastEitherEnd() {
        val blend = Blend("a", "b", progress = 0.95f, atNanos = 0L, perSecond = 0.5f)
        assertEquals(1f, blend.progressAt(10_000_000_000L), 1e-6f)
        assertEquals(0.95f, blend.progressAt(-5_000_000_000L), 1e-6f)
    }

    @Test
    fun morphWindowRespectsConfiguredCrossfadeSeconds() {
        // 16s audio L-cut with 6s configured crossfade centers dispersion [5s..11s] around 8s handoff.
        val beforeWindow = morphWindowFor(
            audioProgress = 0.2f, // 3.2s
            audioSpanMs = 16_000f,
            handoffFraction = 0.5f,
            crossfadeSeconds = 6,
            playbackRate = 1f,
            isPlaying = true,
        )
        assertFalse(beforeWindow.started)

        val midWindow = morphWindowFor(
            audioProgress = 0.5f, // 8.0s
            audioSpanMs = 16_000f,
            handoffFraction = 0.5f,
            crossfadeSeconds = 6,
            playbackRate = 1f,
            isPlaying = true,
        )
        assertTrue(midWindow.started)
        assertEquals(0.5f, midWindow.progress, 1e-4f)
        assertEquals(1f / 6f, midWindow.perSecond, 1e-4f)
        assertEquals(6f, midWindow.durationSec, 1e-4f)

        // When crossfade == 0 (Off), falls back to full audio blend span.
        val autoSpan = morphWindowFor(
            audioProgress = 0.25f,
            audioSpanMs = 8_000f,
            handoffFraction = 0.5f,
            crossfadeSeconds = 0,
            playbackRate = 1f,
            isPlaying = true,
        )
        assertTrue(autoSpan.started)
        assertEquals(0.25f, autoSpan.progress, 1e-4f)
        assertEquals(8f, autoSpan.durationSec, 1e-4f)
    }
}
