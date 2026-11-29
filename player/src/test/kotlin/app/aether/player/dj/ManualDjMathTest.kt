package app.aether.player.dj

import app.aether.player.automix.TransitionFilterProcessor
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Test

class ManualDjMathTest {

    @Test
    fun smoothCrossfaderPreservesConstantPowerAndEndpoints() {
        val (aLeft, bLeft) = DjMath.crossfaderGains(-1f, CrossfaderCurve.SMOOTH)
        assertEquals(1f, aLeft, 1e-5f)
        assertEquals(0f, bLeft, 1e-5f)

        val (aMid, bMid) = DjMath.crossfaderGains(0f, CrossfaderCurve.SMOOTH)
        val power = aMid * aMid + bMid * bMid
        assertEquals(1f, power, 1e-4f)
        assertEquals(sqrt(0.5f), aMid, 1e-4f)

        val (aRight, bRight) = DjMath.crossfaderGains(1f, CrossfaderCurve.SMOOTH)
        assertEquals(0f, aRight, 1e-5f)
        assertEquals(1f, bRight, 1e-5f)
    }

    @Test
    fun blendAndCutCrossfaderContoursBehaveAsSpecified() {
        val (blendA, blendB) = DjMath.crossfaderGains(0f, CrossfaderCurve.BLEND)
        assertEquals(0.5f, blendA, 1e-5f)
        assertEquals(0.5f, blendB, 1e-5f)

        // Cut keeps both channels near full volume across center, ducking sharply only at edges.
        val (cutMidA, cutMidB) = DjMath.crossfaderGains(0.3f, CrossfaderCurve.CUT)
        assertEquals(1f, cutMidA, 1e-5f)
        assertEquals(1f, cutMidB, 1e-5f)

        val (cutEdgeA, cutEdgeB) = DjMath.crossfaderGains(1f, CrossfaderCurve.CUT)
        assertEquals(0f, cutEdgeA, 1e-5f)
        assertEquals(1f, cutEdgeB, 1e-5f)
    }

    @Test
    fun headroomTrimAppliesOnlyWhenBothChannelsOverlapLoudly() {
        val (vA1, vB1, trim1) = DjMath.mixVolumes(1f, 1f, -1f, CrossfaderCurve.SMOOTH, headroomTrim = true)
        assertEquals(1f, vA1, 1e-5f)
        assertEquals(0f, vB1, 1e-5f)
        assertEquals(1f, trim1, 1e-5f)

        val (vAc, vBc, trimCenter) = DjMath.mixVolumes(1f, 1f, 0f, CrossfaderCurve.SMOOTH, headroomTrim = true)
        assertTrue(vAc > 0.65f && vBc > 0.65f)
        assertTrue(trimCenter < 1f && trimCenter >= 0.68f, "Expected headroom reduction near center, got $trimCenter")

        val (_, _, trimDisabled) = DjMath.mixVolumes(1f, 1f, 0f, CrossfaderCurve.SMOOTH, headroomTrim = false)
        assertEquals(1f, trimDisabled, 1e-5f)
    }

    @Test
    fun bipolarFilterSweepsLogarithmicallyWithCenterBypass() {
        val (centerLp, centerHp) = DjMath.filterCutoffsFor(0.01f)
        assertEquals(TransitionFilterProcessor.OPEN_HZ, centerLp)
        assertEquals(TransitionFilterProcessor.OFF_HZ, centerHp)

        val (leftLp, leftHp) = DjMath.filterCutoffsFor(-1f)
        assertEquals(120f, leftLp, 2f)
        assertEquals(TransitionFilterProcessor.OFF_HZ, leftHp)

        val (rightLp, rightHp) = DjMath.filterCutoffsFor(1f)
        assertEquals(TransitionFilterProcessor.OPEN_HZ, rightLp)
        assertEquals(TransitionFilterProcessor.MAX_HIGH_PASS_HZ, rightHp, 2f)
    }

    @Test
    fun tempoSyncRespectsOctaveFoldingAndClampsAtHardwareRange() {
        // Double/half-time lock (64 BPM -> 128 BPM) requires 0% pitch change.
        assertEquals(0f, DjMath.syncedPitchPercent(128.0, 64.0), 1e-3f)

        // 128 -> 124 requires +3.226% speedup.
        val pct = DjMath.syncedPitchPercent(128.0, 124.0)
        assertEquals(((128.0 / 124.0) - 1.0).toFloat() * 100f, pct, 0.02f)

        // Extreme gap clamps safely within +/-16% (unambiguous octave selection).
        assertEquals(DjMath.MAX_PITCH_PERCENT, DjMath.syncedPitchPercent(160.0, 110.0))
        assertEquals(DjMath.MIN_PITCH_PERCENT, DjMath.syncedPitchPercent(96.0, 120.0))
    }

    @Test
    fun phaseOffsetMeasuresSignedSubBeatErrorAndSnapsLoopsOnGrid() {
        // 120 BPM = 0.5s per beat; master at 10.0s (phase 0), slave at 10.125s (phase +0.25 beat).
        val err = DjMath.phaseOffsetBeats(120.0, 0.0, 10.0, 120.0, 0.0, 10.125)
        assertEquals(0.25, err, 1e-5)

        // 4 beats at 120 BPM starting near 10.04s snaps to 10_000ms .. 12_000ms.
        val window = DjMath.snappedLoopWindow(
            posSec = 10.04,
            beats = 4.0,
            bpm = 120.0,
            firstBeatSec = 0.0,
            durationSec = 180.0,
        )
        assertNotNull(window)
        assertEquals(10_000L, window.first)
        assertEquals(12_000L, window.second)
    }

    @Test
    fun deckClockInterpolatesUsingPlaybackSpeedWhenPlaying() {
        val playingClock = DeckClock(anchorPositionMs = 10_000L, anchorNanos = 1_000_000_000L, speed = 1.05f, isPlaying = true)
        val t1sLater = 2_000_000_000L
        assertEquals(11_050L, playingClock.positionAt(t1sLater, durationMs = 200_000L))

        val pausedClock = playingClock.copy(isPlaying = false)
        assertEquals(10_000L, pausedClock.positionAt(t1sLater, durationMs = 200_000L))
    }

    @Test
    fun echoDelayTracksBpmAndCapsInsideBufferBounds() {
        // 120 BPM = 500 ms beat; 3/4 dotted echo = 375 ms.
        assertEquals(0.375f, DjMath.echoDelaySeconds(120.0, 0.75), 1e-4f)
        // Very slow BPM clamps safely below 1.0s buffer size.
        val clamped = DjMath.echoDelaySeconds(60.0, 2.0)
        assertTrue(abs(clamped - 0.95f) < 1e-4f)
    }

    @Test
    fun deckDominanceOnExitHandlesEmptyDeckAAndCrossfaderPosition() {
        // When Deck A is empty and Deck B is playing near center crossfader, Deck B takes focus.
        assertTrue(
            DjMath.isDeckBDominant(
                hasDeckATrack = false,
                deckAPlaying = false,
                hasDeckBTrack = true,
                deckBPlaying = true,
                volA = 0.707f,
                volB = 0.707f,
                crossfader = 0f,
            ),
        )
        // When Deck A is empty and Deck B is muted at full-A crossfader, don't unmute Deck B on close.
        assertFalse(
            DjMath.isDeckBDominant(
                hasDeckATrack = false,
                deckAPlaying = false,
                hasDeckBTrack = true,
                deckBPlaying = true,
                volA = 1f,
                volB = 0f,
                crossfader = -1f,
            ),
        )
        // When both decks carry tracks and Deck B dominates volume, Deck B takes focus.
        assertTrue(
            DjMath.isDeckBDominant(
                hasDeckATrack = true,
                deckAPlaying = true,
                hasDeckBTrack = true,
                deckBPlaying = true,
                volA = 0.1f,
                volB = 0.9f,
                crossfader = 0.8f,
            ),
        )
        // If Deck B is paused while Deck A is playing, Deck A keeps focus.
        assertFalse(
            DjMath.isDeckBDominant(
                hasDeckATrack = true,
                deckAPlaying = true,
                hasDeckBTrack = true,
                deckBPlaying = false,
                volA = 0.2f,
                volB = 0.8f,
                crossfader = 0.8f,
            ),
        )
    }
}
