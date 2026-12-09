package app.aether.ui.lyrics.kinetic

import kotlin.math.exp

/**
 * Adaptive real-time audio envelope follower converting raw 3-band PCM levels (`rms`, `bass`, `high`)
 * into normalized [energy], transient [kick], and upper-harmonic [sparkle] drives in `[0, 1]`.
 */
internal class KineticAudioEnvelope {
    private var rmsAvg = 0.08f
    private var bassAvg = 0.06f
    private var highAvg = 0.03f

    var energy: Float = 0f
        private set
    var kick: Float = 0f
        private set
    var sparkle: Float = 0f
        private set

    fun update(rms: Float, bass: Float, high: Float, dtSec: Float) {
        val dt = dtSec.coerceIn(0f, 0.08f)
        if (rms < 0.003f) {
            // Release smoothly to dark calm on digital silence instead of amplifying noise floor.
            energy *= exp(-dt * 7.5f)
            kick *= exp(-dt * 9.0f)
            sparkle *= exp(-dt * 9.0f)
            if (energy < 0.002f) energy = 0f
            if (kick < 0.002f) kick = 0f
            if (sparkle < 0.002f) sparkle = 0f
            return
        }

        val avgBlend = 1f - exp(-dt * 1.15f)
        val fastAvgBlend = 1f - exp(-dt * 1.6f)
        rmsAvg = (rmsAvg + (rms - rmsAvg) * avgBlend).coerceAtLeast(0.035f)
        bassAvg = (bassAvg + (bass - bassAvg) * fastAvgBlend).coerceAtLeast(0.025f)
        highAvg = (highAvg + (high - highAvg) * avgBlend).coerceAtLeast(0.012f)

        val loudnessFloor = (rms / 0.045f).coerceIn(0.18f, 1.0f)
        val relRms = (rms / rmsAvg - 0.35f) * 0.85f
        val targetEnergy = (relRms * loudnessFloor).coerceIn(0f, 1f)
        val energyRate = if (targetEnergy > energy) 16f else 4.8f
        energy += (targetEnergy - energy) * (1f - exp(-dt * energyRate))

        val bassRatio = bass / bassAvg
        val bassFloor = (bass / 0.025f).coerceIn(0.20f, 1.0f)
        val excessKick = ((bassRatio - 1.12f) * 1.65f * bassFloor).coerceIn(0f, 1f)
        val sustainedBass = ((bassRatio - 0.65f) * 0.65f * bassFloor).coerceIn(0f, 0.72f)
        val kickPeak = maxOf(excessKick, sustainedBass)
        if (kickPeak > kick) {
            kick += (kickPeak - kick) * (1f - exp(-dt * 28f))
        } else {
            kick *= exp(-dt * 7.2f)
        }

        val highRatio = high / highAvg
        val highFloor = (high / 0.010f).coerceIn(0.15f, 1.0f)
        val targetSparkle = ((highRatio - 0.85f) * 1.25f * highFloor).coerceIn(0f, 1f)
        if (targetSparkle > sparkle) {
            sparkle += (targetSparkle - sparkle) * (1f - exp(-dt * 22f))
        } else {
            sparkle *= exp(-dt * 8.5f)
        }
    }

    fun decay(dtSec: Float) = update(0f, 0f, 0f, dtSec)
}
