package app.aether.player.audio

import app.aether.player.automix.AudioBlock
import app.aether.player.automix.FloatAudioProcessor
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * Listener-selectable output loudness preset:
 * - [QUIET]: -6.0 dB clean attenuation for late-night or sensitive listening.
 * - [NORMAL]: 0.0 dB unity reference (true zero-touch bypass when settled).
 * - [LOUD]: +7.5 dB upward loudness drive paired with a stereo-linked soft-knee peak limiter so
 *   both quiet masters and hot streams play noticeably louder without harsh digital clipping.
 */
enum class VolumeLevel(val index: Int, val gainDb: Float) {
    QUIET(0, -6.0f),
    NORMAL(1, 0.0f),
    LOUD(2, 7.5f);

    internal val gainLinear: Float = exp(gainDb * ln(10f) / 20f)

    companion object {
        fun fromIndex(index: Int): VolumeLevel = when (index) {
            0 -> QUIET
            2 -> LOUD
            else -> NORMAL
        }
    }
}

/**
 * Output loudness and peak-protection stage on [DspChain]'s Float32 blocks.
 *
 * When settled at [VolumeLevel.NORMAL], [process] returns immediately before touching any sample,
 * preserving bit-exact PCM passthrough for [app.aether.player.automix.PcmBoundary]. Switching presets
 * mid-stream glides smoothly (~20 ms) without clicks, and [VolumeLevel.LOUD] applies stereo-linked
 * soft-knee compression plus an asymptotic peak ceiling below 0 dBFS so peaks never hard-clip.
 */
internal class VolumeLevelProcessor : FloatAudioProcessor {
    @Volatile private var targetLevel: VolumeLevel = VolumeLevel.NORMAL

    private var gainCoeff: Float = coeffFor(GAIN_SMOOTH_SEC, DEFAULT_SAMPLE_RATE)
    private var attackCoeff: Float = coeffFor(ATTACK_SEC, DEFAULT_SAMPLE_RATE)
    private var releaseCoeff: Float = coeffFor(RELEASE_SEC, DEFAULT_SAMPLE_RATE)
    private var holdSamples: Int = (HOLD_SEC * DEFAULT_SAMPLE_RATE).toInt().coerceAtLeast(1)

    private var smoothedGain: Float = 1f
    private var limiterAtten: Float = 1f
    private var holdSamplesRemaining: Int = 0
    private var hasProcessedAudio: Boolean = false

    val currentLevel: VolumeLevel get() = targetLevel
    internal val currentGain: Float get() = smoothedGain
    internal val currentLimiterGain: Float get() = limiterAtten

    /** From any thread: select [VolumeLevel.QUIET], [VolumeLevel.NORMAL], or [VolumeLevel.LOUD]. */
    fun setLevel(level: VolumeLevel) {
        targetLevel = level
    }

    /** Convenience overload accepting preference index `0 = Quiet`, `1 = Normal`, `2 = Loud`. */
    fun setLevel(index: Int) {
        targetLevel = VolumeLevel.fromIndex(index)
    }

    override fun configure(sampleRate: Int, channelCount: Int) {
        val sr = sampleRate.takeIf { it > 0 } ?: DEFAULT_SAMPLE_RATE
        this.gainCoeff = coeffFor(GAIN_SMOOTH_SEC, sr)
        this.attackCoeff = coeffFor(ATTACK_SEC, sr)
        this.releaseCoeff = coeffFor(RELEASE_SEC, sr)
        this.holdSamples = (HOLD_SEC * sr).toInt().coerceAtLeast(1)
        resetEnvelope()
    }

    override fun process(block: AudioBlock) {
        val frameCount = block.frameCount
        val chCount = block.channelCount.coerceAtLeast(1)
        if (frameCount <= 0) return

        val level = targetLevel
        val desiredGain = level.gainLinear

        // Snap on first audio block after configure/flush so tracks start immediately at the chosen
        // loudness, while subsequent mid-playback level changes glide smoothly without clicks.
        if (!hasProcessedAudio) {
            smoothedGain = desiredGain
            limiterAtten = 1f
            holdSamplesRemaining = 0
            hasProcessedAudio = true
        }

        if (level == VolumeLevel.NORMAL &&
            abs(smoothedGain - 1f) < BYPASS_EPSILON &&
            limiterAtten >= 1f - BYPASS_EPSILON
        ) {
            smoothedGain = 1f
            limiterAtten = 1f
            holdSamplesRemaining = 0
            return
        }

        val samples = block.samples
        val gCoeff = gainCoeff
        val aCoeff = attackCoeff
        val rCoeff = releaseCoeff
        val holdLimit = holdSamples
        val limitActive = level == VolumeLevel.LOUD ||
            smoothedGain > 1f + BYPASS_EPSILON ||
            limiterAtten < 1f - BYPASS_EPSILON

        var g = smoothedGain
        var atten = limiterAtten
        var hold = holdSamplesRemaining
        var idx = 0

        for (frame in 0 until frameCount) {
            g = desiredGain + (g - desiredGain) * gCoeff

            if (limitActive) {
                var framePeak = 0f
                for (ch in 0 until chCount) {
                    val s = samples[idx + ch]
                    if (s.isFinite()) {
                        val a = abs(s)
                        if (a > framePeak) framePeak = a
                    }
                }
                val prePeak = framePeak * g
                val targetAtten = softLimiterTargetAtten(prePeak)
                if (targetAtten < atten) {
                    atten = targetAtten + (atten - targetAtten) * aCoeff
                    hold = holdLimit
                } else if (hold > 0) {
                    hold--
                } else {
                    atten = targetAtten + (atten - targetAtten) * rCoeff
                }
            } else {
                atten = 1f
                hold = 0
            }

            val totalGain = g * atten
            for (ch in 0 until chCount) {
                val raw = samples[idx + ch]
                val clean = if (raw.isFinite()) raw else 0f
                val scaled = clean * totalGain
                samples[idx + ch] = if (limitActive) softCeiling(scaled) else scaled
            }
            idx += chCount
        }

        if (level == VolumeLevel.NORMAL &&
            abs(g - 1f) < BYPASS_EPSILON &&
            atten >= 1f - BYPASS_EPSILON
        ) {
            smoothedGain = 1f
            limiterAtten = 1f
            holdSamplesRemaining = 0
        } else {
            smoothedGain = g
            limiterAtten = atten
            holdSamplesRemaining = hold
        }
    }

    override fun flush() = resetEnvelope()

    override fun reset() = resetEnvelope()

    private fun resetEnvelope() {
        smoothedGain = targetLevel.gainLinear
        limiterAtten = 1f
        holdSamplesRemaining = 0
        hasProcessedAudio = false
    }

    private companion object {
        const val DEFAULT_SAMPLE_RATE = 48_000
        const val GAIN_SMOOTH_SEC = 0.020f
        const val ATTACK_SEC = 0.00025f
        const val RELEASE_SEC = 0.180f
        const val HOLD_SEC = 0.015f
        const val BYPASS_EPSILON = 1e-4f

        // Soft-knee envelope reduction above 0.55 (-5.2 dBFS), asymptoting toward 0.91.
        const val KNEE_THRESHOLD = 0.55f
        const val LIMIT_HEADROOM = 0.36f

        // Instantaneous C1-smooth transient catcher above 0.90, strictly bounded below 0.985.
        const val CEILING_START = 0.90f
        const val CEILING_HEADROOM = 0.085f

        fun coeffFor(tauSec: Float, sampleRate: Int): Float {
            if (tauSec <= 0f || sampleRate <= 0) return 0f
            return exp(-1.0f / (tauSec * sampleRate.toFloat()))
        }

        fun softLimiterTargetAtten(prePeak: Float): Float {
            if (prePeak <= KNEE_THRESHOLD) return 1f
            val excess = prePeak - KNEE_THRESHOLD
            val compressedPeak = KNEE_THRESHOLD + LIMIT_HEADROOM * (excess / (excess + LIMIT_HEADROOM))
            return (compressedPeak / prePeak).coerceIn(0.05f, 1f)
        }

        fun softCeiling(sample: Float): Float {
            val absVal = abs(sample)
            if (absVal <= CEILING_START) return sample
            val excess = absVal - CEILING_START
            val limited = CEILING_START + CEILING_HEADROOM * (excess / (excess + CEILING_HEADROOM))
            return if (sample >= 0f) limited else -limited
        }
    }
}
