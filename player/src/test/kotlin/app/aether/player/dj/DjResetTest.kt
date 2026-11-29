package app.aether.player.dj

import org.junit.Assert.*
import org.junit.Test

class DjResetTest {
    @Test fun resetsPerformanceControlsButPreservesAnalysisAndPosition() {
        val before = DeckState(
            id = DeckId.B, isPlaying = true, isReady = true, analyzedBpm = 128.0, key = "Am",
            pitchPercent = 8f, syncEnabled = true, eqLow = 0f, eqMid = 2f, eqHigh = 0.5f,
            killLow = true, killMid = true, killHigh = true, filterPos = 0.8f,
            echoWet = 0.5f, echoBeats = 1.0, trimGain = 1.5f, channelFader = 0.2f,
            cuePointMs = 1000L, isCuePreviewing = true, hotCues = mapOf(0 to HotCue(0, 1000L)),
            loop = BeatLoopState(active = true), meterPeak = 1f, meterRms = 0.7f,
        )
        val reset = before.resetControls(5000L, 123L)
        assertFalse(reset.isPlaying)
        assertFalse(reset.syncEnabled)
        assertFalse(reset.loop.active)
        assertFalse(reset.isCuePreviewing)
        assertFalse(reset.killLow || reset.killMid || reset.killHigh)
        assertTrue(reset.hotCues.isEmpty())
        assertEquals(0L, reset.cuePointMs)
        assertEquals(0f, reset.pitchPercent, 0f)
        assertEquals(listOf(1f, 1f, 1f), listOf(reset.eqLow, reset.eqMid, reset.eqHigh))
        assertEquals(1f, reset.trimGain, 0f)
        assertEquals(1f, reset.channelFader, 0f)
        assertEquals(0f, reset.echoWet, 0f)
        assertEquals(0f, reset.filterPos, 0f)
        assertEquals(DeckClock(5000L, 123L, 1f, false), reset.clock)
        assertEquals(before.analyzedBpm, reset.analyzedBpm, 0.0)
        assertEquals(before.key, reset.key)
        assertEquals(before.isReady, reset.isReady)
        assertEquals(before.id, reset.id)
    }
}
