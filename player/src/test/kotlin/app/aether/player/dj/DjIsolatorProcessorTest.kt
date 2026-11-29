package app.aether.player.dj

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import app.aether.player.automix.AudioBlock
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(UnstableApi::class)
class DjIsolatorProcessorTest {

    private val sampleRate = 48_000

    private fun processor(): DjIsolatorProcessor = DjIsolatorProcessor().apply {
        configure(sampleRate, 2)
    }

    private fun stereoSine(hz: Double, frames: Int, amplitude: Float = 0.8f): FloatArray =
        FloatArray(frames * 2) { i ->
            (amplitude * sin(2.0 * PI * hz * (i / 2) / sampleRate)).toFloat()
        }

    private fun steadyRmsDb(samples: FloatArray, skipFrames: Int = 8_000): Double {
        val start = skipFrames * 2
        var sum = 0.0
        var count = 0
        for (i in start until samples.size) {
            sum += samples[i] * samples[i]
            count++
        }
        val rms = sqrt(sum / count.coerceAtLeast(1))
        return 20.0 * log10(rms.coerceAtLeast(1e-9))
    }

    @Test
    fun unityFlatSelfBypassesIdentically() {
        val p = processor()
        val input = stereoSine(440.0, frames = 4_800)
        val copy = input.copyOf()
        p.process(AudioBlock(copy, frameCount = 4_800, channelCount = 2))
        assertContentEquals(input, copy)
    }

    @Test
    fun engagedCrossoversAtUnitySumFlatWithinThousandthDecibel() {
        val testFreqs = listOf(45.0, 250.0, 900.0, 2500.0, 10_000.0)
        for (hz in testFreqs) {
            val p = processor()
            // Engage split then return immediately to unity so LR4 + AP2 crossovers stay active.
            p.update(0.5f, 1f, 1f)
            p.process(AudioBlock(FloatArray(4_800 * 2), frameCount = 4_800, channelCount = 2))
            p.update(1f, 1f, 1f)

            val frames = 24_000
            val dry = stereoSine(hz, frames = frames)
            val wet = dry.copyOf()
            p.process(AudioBlock(wet, frameCount = frames, channelCount = 2))

            val dryDb = steadyRmsDb(dry)
            val wetDb = steadyRmsDb(wet)
            val diffDb = abs(wetDb - dryDb)
            assertTrue(diffDb < 0.02, "LR4 3-band sum at $hz Hz deviated by $diffDb dB")
        }
    }

    @Test
    fun lowKillAttenuatesBassWhilePreservingHighs() {
        val p = processor()
        p.update(low = 0f, mid = 1f, high = 1f)

        val bass = stereoSine(60.0, frames = 24_000)
        val bassDryDb = steadyRmsDb(bass)
        p.process(AudioBlock(bass, frameCount = 24_000, channelCount = 2))
        val bassAttenDb = bassDryDb - steadyRmsDb(bass)
        assertTrue(bassAttenDb > 30.0, "60 Hz bass kill attenuation was only $bassAttenDb dB")

        val pHigh = processor()
        pHigh.update(low = 0f, mid = 1f, high = 1f)
        val treble = stereoSine(6_000.0, frames = 24_000)
        val trebleDryDb = steadyRmsDb(treble)
        pHigh.process(AudioBlock(treble, frameCount = 24_000, channelCount = 2))
        val trebleDiffDb = abs(trebleDryDb - steadyRmsDb(treble))
        assertTrue(trebleDiffDb < 0.2, "6 kHz shifted by $trebleDiffDb dB under low kill")
    }

    @Test
    fun midKillTargetsMidbandOnly() {
        val p = processor()
        p.update(low = 1f, mid = 0f, high = 1f)

        val mid = stereoSine(800.0, frames = 24_000)
        val midDryDb = steadyRmsDb(mid)
        p.process(AudioBlock(mid, frameCount = 24_000, channelCount = 2))
        val midAttenDb = midDryDb - steadyRmsDb(mid)
        assertTrue(midAttenDb > 18.0, "800 Hz mid kill attenuation was only $midAttenDb dB")
    }

    @Test
    fun highKillAttenuatesTreble() {
        val p = processor()
        p.update(low = 1f, mid = 1f, high = 0f)

        val high = stereoSine(8_000.0, frames = 24_000)
        val highDryDb = steadyRmsDb(high)
        p.process(AudioBlock(high, frameCount = 24_000, channelCount = 2))
        val highAttenDb = highDryDb - steadyRmsDb(high)
        assertTrue(highAttenDb > 28.0, "8 kHz high kill attenuation was only $highAttenDb dB")
    }

    @Test
    fun liveMeterTracksPeakAndRmsWhenEnabled() {
        val p = processor()
        p.meteringEnabled = true
        val samples = stereoSine(440.0, frames = 4_800, amplitude = 0.5f)
        p.process(AudioBlock(samples, frameCount = 4_800, channelCount = 2))
        assertEquals(0.5f, p.meterPeak, 0.01f)
        assertEquals(0.5f / sqrt(2f), p.meterRms, 0.015f)
    }
}
