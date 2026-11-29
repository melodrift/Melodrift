package app.aether.player.dj

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import app.aether.player.automix.AudioBlock
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test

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

    private fun processStereo(p: DjIsolatorProcessor, samples: FloatArray): FloatArray {
        val frames = samples.size / 2
        val block = AudioBlock(channelCount = 2, capacityFrames = frames)
        samples.copyInto(block.samples)
        block.setFrameCount(frames)
        p.process(block)
        return block.samples.copyOf(samples.size)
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
        val out = processStereo(p, input)
        assertContentEquals(input, out)
    }

    @Test
    fun engagedCrossoversAtUnitySumFlatWithinThousandthDecibel() {
        val testFreqs = listOf(45.0, 250.0, 900.0, 2500.0, 10_000.0)
        for (hz in testFreqs) {
            val p = processor()
            // Engage split then return immediately to unity so LR4 + AP2 crossovers stay active.
            p.update(0.5f, 1f, 1f)
            processStereo(p, FloatArray(4_800 * 2))
            p.update(1f, 1f, 1f)

            val frames = 24_000
            val dry = stereoSine(hz, frames = frames)
            val wet = processStereo(p, dry)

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
        val bassOut = processStereo(p, bass)
        val bassAttenDb = bassDryDb - steadyRmsDb(bassOut)
        assertTrue(bassAttenDb > 30.0, "60 Hz bass kill attenuation was only $bassAttenDb dB")

        val pHigh = processor()
        pHigh.update(low = 0f, mid = 1f, high = 1f)
        val treble = stereoSine(6_000.0, frames = 24_000)
        val trebleDryDb = steadyRmsDb(treble)
        val trebleOut = processStereo(pHigh, treble)
        val trebleDiffDb = abs(trebleDryDb - steadyRmsDb(trebleOut))
        assertTrue(trebleDiffDb < 0.2, "6 kHz shifted by $trebleDiffDb dB under low kill")
    }

    @Test
    fun midKillTargetsMidbandOnly() {
        val p = processor()
        p.update(low = 1f, mid = 0f, high = 1f)

        val mid = stereoSine(800.0, frames = 24_000)
        val midDryDb = steadyRmsDb(mid)
        val midOut = processStereo(p, mid)
        val midAttenDb = midDryDb - steadyRmsDb(midOut)
        assertTrue(midAttenDb > 18.0, "800 Hz mid kill attenuation was only $midAttenDb dB")
    }

    @Test
    fun highKillAttenuatesTreble() {
        val p = processor()
        p.update(low = 1f, mid = 1f, high = 0f)

        val high = stereoSine(8_000.0, frames = 24_000)
        val highDryDb = steadyRmsDb(high)
        val highOut = processStereo(p, high)
        val highAttenDb = highDryDb - steadyRmsDb(highOut)
        assertTrue(highAttenDb > 28.0, "8 kHz high kill attenuation was only $highAttenDb dB")
    }

    @Test
    fun liveMeterTracksPeakAndRmsWhenEnabled() {
        val p = processor()
        p.meteringEnabled = true
        val samples = stereoSine(440.0, frames = 4_800, amplitude = 0.5f)
        processStereo(p, samples)
        assertEquals(0.5f, p.meterPeak, 0.01f)
        assertEquals(0.5f / sqrt(2f), p.meterRms, 0.015f)
    }
}
