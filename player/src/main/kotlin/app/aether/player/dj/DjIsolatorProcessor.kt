@file:OptIn(UnstableApi::class)

package app.aether.player.dj

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import app.aether.player.automix.AudioBlock
import app.aether.player.automix.FloatAudioProcessor
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Linkwitz-Riley 4th-order (LR4, 24 dB/oct) 3-band stereo/multichannel DJ Isolator EQ,
 * channel trim stage, and live peak/RMS meter for [DspChain].
 *
 * Crossover topology per channel:
 * - Crossover 1 ([LOW_MID_HZ] = 250 Hz): LR4 low-pass (`L1`) + LR4 high-pass (`H1`)
 * - Crossover 2 ([MID_HIGH_HZ] = 2500 Hz):
 *   - Low branch: `L1` phase-aligned by a 2nd-order all-pass (`AP2` at 2500 Hz)
 *   - Mid branch: `H1` -> LR4 low-pass at 2500 Hz
 *   - High branch: `H1` -> LR4 high-pass at 2500 Hz
 *
 * Because `LR4_LPF + LR4_HPF = AP2` in exact bilinear transform form,
 * `Low + Mid + High = AP2_2500(AP2_250(x))` — flat unity magnitude (`0.000 dB`) across the
 * full audio spectrum when all three band gains are `1.0f`, with `-inf` kill when a band is `0f`.
 *
 * Self-bypasses with zero per-sample filter work while all bands remain flat (`1.0f`).
 */
internal class DjIsolatorProcessor : FloatAudioProcessor {

    @Volatile private var targetLow: Float = 1f
    @Volatile private var targetMid: Float = 1f
    @Volatile private var targetHigh: Float = 1f
    @Volatile private var targetTrim: Float = 1f

    /** Enables live block Peak / RMS tracking (turned on while the Manual DJ console is visible). */
    @Volatile var meteringEnabled: Boolean = false
        set(value) {
            field = value
            if (!value) {
                meterPeak = 0f
                meterRms = 0f
            }
        }

    /** Most recent output block linear peak amplitude in `0f..1f+` (populated when [meteringEnabled]). */
    @Volatile var meterPeak: Float = 0f
        private set

    /** Most recent output block linear RMS amplitude in `0f..1f+` (populated when [meteringEnabled]). */
    @Volatile var meterRms: Float = 0f
        private set

    private var sampleRate = 48_000
    private var channels = 2

    private var curLow = 1f
    private var curMid = 1f
    private var curHigh = 1f
    private var curTrim = 1f
    private var smoothCoeff = 0.0014f

    /** True once any EQ band deviates from unity during the current playback segment (cleared on flush/reset). */
    private var splitEngaged = false

    // Filter coefficients (double precision prevents limit cycles at low crossovers on 48 kHz streams).
    private var lp1B0 = 0.0; private var lp1B1 = 0.0; private var lp1B2 = 0.0
    private var hp1B0 = 0.0; private var hp1B1 = 0.0; private var hp1B2 = 0.0
    private var a11 = 0.0; private var a12 = 0.0

    private var lp2B0 = 0.0; private var lp2B1 = 0.0; private var lp2B2 = 0.0
    private var hp2B0 = 0.0; private var hp2B1 = 0.0; private var hp2B2 = 0.0
    private var ap2B0 = 0.0; private var ap2B1 = 0.0; private var ap2B2 = 0.0
    private var a21 = 0.0; private var a22 = 0.0

    // Per-channel DF2T biquad states: 7 biquads * 2 state vars * channels
    // Stage indices per channel:
    // 0: lp1a, 1: lp1b, 2: ap2 (Low branch)
    // 3: hp1a, 4: hp1b (Upper split)
    // 5: lp2a, 6: lp2b (Mid branch)
    // 7: hp2a, 8: hp2b (High branch)
    private var z1 = DoubleArray(9 * 2)
    private var z2 = DoubleArray(9 * 2)

    /** Sets linear gains in `0f..2f` (`0f` = kill, `1f` = 0 dB unity, `2f` = +6 dB boost). */
    fun update(low: Float, mid: Float, high: Float, trim: Float = 1f) {
        targetLow = low.coerceIn(0f, MAX_GAIN)
        targetMid = mid.coerceIn(0f, MAX_GAIN)
        targetHigh = high.coerceIn(0f, MAX_GAIN)
        targetTrim = trim.coerceIn(0f, MAX_GAIN)
    }

    /** Restores flat unity EQ and trim. */
    fun resetFlat() {
        targetLow = 1f
        targetMid = 1f
        targetHigh = 1f
        targetTrim = 1f
    }

    override fun configure(sampleRate: Int, channelCount: Int) {
        this.sampleRate = sampleRate.coerceAtLeast(8_000)
        this.channels = channelCount.coerceIn(1, MAX_CHANNELS)
        // ~15 ms exponential parameter smoothing prevents zipper noise on rapid EQ sweeps.
        smoothCoeff = (1.0 - exp(-1.0 / (0.015 * this.sampleRate))).toFloat()
        recomputeCoefficients()
        ensureStateCapacity()
        clearFilterStates()
        syncCurrentGains()
    }

    override fun process(block: AudioBlock) {
        val frames = block.frameCount
        val ch = block.channelCount.coerceIn(1, channels)
        if (frames <= 0) return

        val tLow = targetLow
        val tMid = targetMid
        val tHigh = targetHigh
        val tTrim = targetTrim

        if (!splitEngaged && (!isUnity(tLow) || !isUnity(tMid) || !isUnity(tHigh))) {
            splitEngaged = true
        }

        val data = block.samples
        val totalSamples = frames * ch

        // Fast bypass path when isolator EQ has not been moved away from unity.
        if (!splitEngaged) {
            val needTrim = !isUnity(tTrim) || !isUnity(curTrim)
            if (!needTrim) {
                curLow = 1f
                curMid = 1f
                curHigh = 1f
                curTrim = 1f
                if (meteringEnabled) measureBlock(data, frames, ch)
                return
            }
            val k = smoothCoeff
            var gTrim = curTrim
            var peak = 0f
            var sumSq = 0.0
            val meter = meteringEnabled
            for (f in 0 until frames) {
                gTrim += (tTrim - gTrim) * k
                val base = f * ch
                for (c in 0 until ch) {
                    val out = data[base + c] * gTrim
                    data[base + c] = out
                    if (meter) {
                        val a = abs(out)
                        if (a > peak) peak = a
                        sumSq += (out * out).toDouble()
                    }
                }
            }
            curTrim = if (abs(tTrim - gTrim) < 1e-4f) tTrim else gTrim
            if (meter) publishMeter(peak, sumSq, totalSamples)
            return
        }

        val k = smoothCoeff
        var gLow = curLow
        var gMid = curMid
        var gHigh = curHigh
        var gTrim = curTrim
        var peak = 0f
        var sumSq = 0.0
        val meter = meteringEnabled

        val z1Arr = z1
        val z2Arr = z2

        for (f in 0 until frames) {
            gLow += (tLow - gLow) * k
            gMid += (tMid - gMid) * k
            gHigh += (tHigh - gHigh) * k
            gTrim += (tTrim - gTrim) * k

            val frameBase = f * ch
            for (c in 0 until ch) {
                val x = data[frameBase + c].toDouble()
                val sOff = c * STAGES_PER_CHANNEL

                // Low branch: LP1a -> LP1b -> AP2 (matches crossover 2 phase)
                val l1a = lp1B0 * x + z1Arr[sOff + 0]
                z1Arr[sOff + 0] = lp1B1 * x - a11 * l1a + z2Arr[sOff + 0]
                z2Arr[sOff + 0] = lp1B2 * x - a12 * l1a

                val l1b = lp1B0 * l1a + z1Arr[sOff + 1]
                z1Arr[sOff + 1] = lp1B1 * l1a - a11 * l1b + z2Arr[sOff + 1]
                z2Arr[sOff + 1] = lp1B2 * l1a - a12 * l1b

                val lowBand = ap2B0 * l1b + z1Arr[sOff + 2]
                z1Arr[sOff + 2] = ap2B1 * l1b - a21 * lowBand + z2Arr[sOff + 2]
                z2Arr[sOff + 2] = ap2B2 * l1b - a22 * lowBand

                // Upper branch: HP1a -> HP1b -> splits to Mid (LP2a->LP2b) & High (HP2a->HP2b)
                val h1a = hp1B0 * x + z1Arr[sOff + 3]
                z1Arr[sOff + 3] = hp1B1 * x - a11 * h1a + z2Arr[sOff + 3]
                z2Arr[sOff + 3] = hp1B2 * x - a12 * h1a

                val upper = hp1B0 * h1a + z1Arr[sOff + 4]
                z1Arr[sOff + 4] = hp1B1 * h1a - a11 * upper + z2Arr[sOff + 4]
                z2Arr[sOff + 4] = hp1B2 * h1a - a12 * upper

                val m2a = lp2B0 * upper + z1Arr[sOff + 5]
                z1Arr[sOff + 5] = lp2B1 * upper - a21 * m2a + z2Arr[sOff + 5]
                z2Arr[sOff + 5] = lp2B2 * upper - a22 * m2a

                val midBand = lp2B0 * m2a + z1Arr[sOff + 6]
                z1Arr[sOff + 6] = lp2B1 * m2a - a21 * midBand + z2Arr[sOff + 6]
                z2Arr[sOff + 6] = lp2B2 * m2a - a22 * midBand

                val h2a = hp2B0 * upper + z1Arr[sOff + 7]
                z1Arr[sOff + 7] = hp2B1 * upper - a21 * h2a + z2Arr[sOff + 7]
                z2Arr[sOff + 7] = hp2B2 * upper - a22 * h2a

                val highBand = hp2B0 * h2a + z1Arr[sOff + 8]
                z1Arr[sOff + 8] = hp2B1 * h2a - a21 * highBand + z2Arr[sOff + 8]
                z2Arr[sOff + 8] = hp2B2 * h2a - a22 * highBand

                val out = ((lowBand * gLow + midBand * gMid + highBand * gHigh) * gTrim).toFloat()
                data[frameBase + c] = out
                if (meter) {
                    val a = abs(out)
                    if (a > peak) peak = a
                    sumSq += (out * out).toDouble()
                }
            }
        }

        curLow = snapIfClose(tLow, gLow)
        curMid = snapIfClose(tMid, gMid)
        curHigh = snapIfClose(tHigh, gHigh)
        curTrim = snapIfClose(tTrim, gTrim)
        if (meter) publishMeter(peak, sumSq, totalSamples)
    }

    @Suppress("DEPRECATION")
    override fun flush() {
        clearFilterStates()
        syncCurrentGains()
        splitEngaged = !isUnity(targetLow) || !isUnity(targetMid) || !isUnity(targetHigh)
        if (!meteringEnabled) {
            meterPeak = 0f
            meterRms = 0f
        }
    }

    override fun reset() {
        clearFilterStates()
        syncCurrentGains()
        splitEngaged = false
        meterPeak = 0f
        meterRms = 0f
    }

    private fun measureBlock(data: FloatArray, frames: Int, ch: Int) {
        var peak = 0f
        var sumSq = 0.0
        val total = frames * ch
        for (i in 0 until total) {
            val s = data[i]
            val a = abs(s)
            if (a > peak) peak = a
            sumSq += (s * s).toDouble()
        }
        publishMeter(peak, sumSq, total)
    }

    private fun publishMeter(peak: Float, sumSq: Double, sampleCount: Int) {
        meterPeak = peak
        meterRms = if (sampleCount > 0) sqrt(sumSq / sampleCount).toFloat() else 0f
    }

    private fun ensureStateCapacity() {
        val needed = channels * STAGES_PER_CHANNEL
        if (z1.size < needed) {
            z1 = DoubleArray(needed)
            z2 = DoubleArray(needed)
        }
    }

    private fun clearFilterStates() {
        z1.fill(0.0)
        z2.fill(0.0)
    }

    private fun syncCurrentGains() {
        curLow = targetLow
        curMid = targetMid
        curHigh = targetHigh
        curTrim = targetTrim
    }

    private fun recomputeCoefficients() {
        val sr = sampleRate.toDouble()
        val f1 = min(LOW_MID_HZ, sr * 0.40)
        val k1 = tan(PI * f1 / sr)
        val k1Sq = k1 * k1
        val norm1 = 1.0 / (1.0 + SQRT2 * k1 + k1Sq)
        lp1B0 = k1Sq * norm1
        lp1B1 = 2.0 * lp1B0
        lp1B2 = lp1B0
        hp1B0 = norm1
        hp1B1 = -2.0 * norm1
        hp1B2 = norm1
        a11 = 2.0 * (k1Sq - 1.0) * norm1
        a12 = (1.0 - SQRT2 * k1 + k1Sq) * norm1

        val f2 = min(MID_HIGH_HZ, sr * 0.42)
        val k2 = tan(PI * f2 / sr)
        val k2Sq = k2 * k2
        val norm2 = 1.0 / (1.0 + SQRT2 * k2 + k2Sq)
        lp2B0 = k2Sq * norm2
        lp2B1 = 2.0 * lp2B0
        lp2B2 = lp2B0
        hp2B0 = norm2
        hp2B1 = -2.0 * norm2
        hp2B2 = norm2
        a21 = 2.0 * (k2Sq - 1.0) * norm2
        a22 = (1.0 - SQRT2 * k2 + k2Sq) * norm2
        // Phase-matching 2nd-order all-pass for the Low branch across crossover 2:
        // AP2(z) = (a2 + a1 * z^-1 + z^-2) / (1 + a1 * z^-1 + a2 * z^-2).
        ap2B0 = a22
        ap2B1 = a21
        ap2B2 = 1.0
    }

    private fun snapIfClose(target: Float, current: Float): Float =
        if (abs(target - current) < 1e-4f) target else current

    private fun isUnity(gain: Float): Boolean = abs(gain - 1f) < 1e-4f

    companion object {
        const val LOW_MID_HZ = 250.0
        const val MID_HIGH_HZ = 2500.0
        const val MAX_GAIN = 2f
        private const val MAX_CHANNELS = 8
        private const val STAGES_PER_CHANNEL = 9
        private const val SQRT2 = 1.4142135623730951
    }
}
