package app.aether.player

import app.aether.automix.CurveWindow
import app.aether.automix.LEVEL_FRAME_RATE
import app.aether.automix.TrackAnalysis
import app.aether.automix.levelFromRms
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

    @Test
    fun transitionLoudnessTrimAttenuatesHotIncomingAndRespectsReplayGain() {
        fun levelled(id: String, rms: Double): TrackAnalysis {
            val lvl = levelFromRms(rms).toFloat()
            return TrackAnalysis(
                status = TrackAnalysis.STATUS_READY,
                trackId = id,
                duration = 180.0,
                bpm = 120.0,
                levelWindows = listOf(CurveWindow(0.0, LEVEL_FRAME_RATE, FloatArray(1800) { lvl })),
            )
        }

        val quietOut = levelled("q", 0.12)
        val hotIn = levelled("h", 0.24)
        val ratio = transitionEntryGainRatio(
            outgoing = quietOut,
            incoming = hotIn,
            outStartSec = 160.0,
            outEndSec = 172.0,
            inStartSec = 2.0,
            inSpanSec = 10.0,
        )
        assertEquals(0.62f, ratio, 0.01f, "2x hotter incoming should be gently capped to safe floor")

        // When ReplayGain already halved the hotter incoming track, no extra trim is applied.
        val rgNormalized = transitionEntryGainRatio(
            outgoing = quietOut,
            incoming = hotIn,
            outStartSec = 160.0,
            outEndSec = 172.0,
            inStartSec = 2.0,
            inSpanSec = 10.0,
            outgoingReplayGain = 1f,
            incomingReplayGain = 0.5f,
        )
        assertEquals(1f, rgNormalized, 1e-4f)

        // Entry trim holds cleanly early in the fade and opens smoothly to 1.0 by the end.
        assertEquals(ratio, entryLevelScale(ratio, 0.2f), 1e-4f)
        assertTrue(entryLevelScale(ratio, 0.8f) in ratio..1f)
        assertEquals(1f, entryLevelScale(ratio, 1f), 1e-4f)
    }
}
