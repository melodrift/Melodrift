package app.aether.player.audio

import app.aether.player.automix.AudioBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class VolumeLevelProcessorTest {

    private fun sineBlock(frames: Int, amplitude: Float, freqHz: Float = 1000f, sampleRate: Int = 48_000): AudioBlock =
        AudioBlock(2, frames).apply {
            reset(frames)
            for (i in 0 until frames) {
                val v = (amplitude * sin(2.0 * PI * freqHz * i / sampleRate)).toFloat()
                samples[i * 2] = v
                samples[i * 2 + 1] = v
            }
        }

    private fun rms(block: AudioBlock, startFrame: Int = 0): Float {
        var sumSq = 0.0
        var count = 0
        for (i in startFrame * block.channelCount until block.sampleCount) {
            val s = block.samples[i].toDouble()
            sumSq += s * s
            count++
        }
        return if (count == 0) 0f else sqrt(sumSq / count).toFloat()
    }

    @Test
    fun indexMappingFallsBackToNormalForUnknownValues() {
        assertEquals(VolumeLevel.QUIET, VolumeLevel.fromIndex(0))
        assertEquals(VolumeLevel.NORMAL, VolumeLevel.fromIndex(1))
        assertEquals(VolumeLevel.LOUD, VolumeLevel.fromIndex(2))
        assertEquals(VolumeLevel.NORMAL, VolumeLevel.fromIndex(-1))
        assertEquals(VolumeLevel.NORMAL, VolumeLevel.fromIndex(99))
    }

    @Test
    fun normalModeSelfBypassesWithoutTouchingAnySample() {
        val proc = VolumeLevelProcessor().apply {
            configure(48_000, 2)
            setLevel(VolumeLevel.NORMAL)
        }
        val block = AudioBlock(2, 64).apply {
            reset(64)
            for (i in 0 until sampleCount) {
                samples[i] = (i - 64) * 0.0137f
            }
        }
        val original = block.samples.copyOf()

        proc.process(block)

        for (i in 0 until block.sampleCount) {
            assertEquals("Sample $i must be untouched in Normal mode", original[i], block.samples[i], 0f)
        }
    }

    @Test
    fun quietModeAttenuatesCleanlyBySixDecibels() {
        val proc = VolumeLevelProcessor().apply {
            setLevel(VolumeLevel.QUIET)
            configure(48_000, 2)
        }
        val block = sineBlock(frames = 2048, amplitude = 0.8f)
        val inputRms = rms(block)

        proc.process(block)

        val outputRms = rms(block)
        // -6.0 dB => ~0.5012x amplitude
        assertEquals(inputRms * VolumeLevel.QUIET.gainLinear, outputRms, 1e-4f)
    }

    @Test
    fun loudModeSignificantlyBoostsQuietAudio() {
        val proc = VolumeLevelProcessor().apply {
            setLevel(VolumeLevel.LOUD)
            configure(48_000, 2)
        }
        // Quiet signal stays well below the soft limiter knee even after +7.5 dB drive.
        val block = sineBlock(frames = 2048, amplitude = 0.12f)
        val inputRms = rms(block)

        proc.process(block)

        val outputRms = rms(block)
        assertEquals(inputRms * VolumeLevel.LOUD.gainLinear, outputRms, 2e-3f)
        assertTrue("Expected > 2.2x RMS boost on quiet audio, got ${outputRms / inputRms}", outputRms / inputRms > 2.2f)
    }

    @Test
    fun loudModeLimitsHotMaterialWithoutHardClippingAndPreservesStereoImage() {
        val proc = VolumeLevelProcessor().apply {
            setLevel(VolumeLevel.LOUD)
            configure(48_000, 2)
        }
        val block = AudioBlock(2, 4800).apply {
            reset(4800)
            for (i in 0 until 4800) {
                val base = sin(2.0 * PI * 440.0 * i / 48_000.0).toFloat()
                samples[i * 2] = 0.95f * base
                samples[i * 2 + 1] = 0.38f * base
            }
        }

        proc.process(block)

        var maxPeak = 0f
        for (i in 0 until block.sampleCount) {
            val s = block.samples[i]
            assertTrue("Sample $i must be finite", s.isFinite())
            val a = abs(s)
            if (a > maxPeak) maxPeak = a
            assertTrue("Hot signal clipped past 0.985 ceiling: $s", a <= 0.985f)
        }
        assertTrue("Hot signal should stay loud (> 0.75 peak), was $maxPeak", maxPeak > 0.75f)

        // Stereo-linked gain reduction must preserve L:R ratio (0.95 / 0.38 = 2.5).
        for (frame in 500 until 4800 step 17) {
            val l = block.samples[frame * 2]
            val r = block.samples[frame * 2 + 1]
            if (abs(r) > 0.05f) {
                assertEquals(2.5f, l / r, 0.05f)
            }
        }
    }

    @Test
    fun switchingModesMidStreamGlidesWithoutClicksAndReturnsToExactBypass() {
        val proc = VolumeLevelProcessor().apply {
            setLevel(VolumeLevel.NORMAL)
            configure(48_000, 2)
        }

        // First block establishes active playback in Normal.
        val warmup = sineBlock(frames = 512, amplitude = 0.35f)
        proc.process(warmup)

        // Switch to Loud mid-stream with non-zero initial amplitude: first frame must glide, not snap +7.5 dB.
        proc.setLevel(VolumeLevel.LOUD)
        val switchBlock = AudioBlock(2, 4096).apply {
            reset(4096)
            for (i in 0 until 4096) {
                val v = 0.20f
                samples[i * 2] = v
                samples[i * 2 + 1] = v
            }
        }
        proc.process(switchBlock)

        // With 20 ms smoothing at 48 kHz, first sample moves < 0.2% (~1.0014x -> ~0.2003), never jumping to 0.474.
        assertTrue(
            "Sudden step click on Normal->Loud switch: first=${switchBlock.samples[0]}",
            switchBlock.samples[0] in 0.20f..0.205f,
        )
        // Mid-ramp (~10 ms = 480 frames) should be partway between 1.0x and 2.37x.
        assertTrue(
            "Mid-ramp gain should be partway open: sample480=${switchBlock.samples[480 * 2]}",
            switchBlock.samples[480 * 2] in 0.26f..0.44f,
        )
        // By end of 4096 frames (~85 ms > 4x tau), gain is nearly at full +7.5 dB (~0.474).
        assertTrue(
            "Gain must settle near +7.5 dB by end of block: sample4095=${switchBlock.samples[4095 * 2]}",
            switchBlock.samples[4095 * 2] > 0.455f,
        )

        // Return to Normal and allow glide + release (~250 ms) to settle back into zero-touch bypass.
        proc.setLevel(VolumeLevel.NORMAL)
        val settle = sineBlock(frames = 24_000, amplitude = 0.2f)
        proc.process(settle)

        val bypassCheck = AudioBlock(2, 64).apply {
            reset(64)
            for (i in 0 until sampleCount) samples[i] = 0.123456f * ((i % 7) - 3)
        }
        val expected = bypassCheck.samples.copyOf()
        proc.process(bypassCheck)
        for (i in 0 until bypassCheck.sampleCount) {
            assertEquals("Expected exact bypass after returning to Normal", expected[i], bypassCheck.samples[i], 0f)
        }
    }

    @Test
    fun nonFiniteSamplesNeverPoisonEnvelopeInLoudMode() {
        val proc = VolumeLevelProcessor().apply {
            setLevel(VolumeLevel.LOUD)
            configure(48_000, 2)
        }
        val block = AudioBlock(2, 128).apply {
            reset(128)
            samples[0] = Float.NaN
            samples[1] = Float.POSITIVE_INFINITY
            samples[2] = Float.NEGATIVE_INFINITY
            for (i in 3 until sampleCount) samples[i] = 0.25f
        }
        proc.process(block)
        for (i in 0 until block.sampleCount) {
            assertTrue("Sample $i must be finite after sanitation", block.samples[i].isFinite())
        }
        assertTrue(proc.currentGain.isFinite() && proc.currentLimiterGain.isFinite())
    }
}
