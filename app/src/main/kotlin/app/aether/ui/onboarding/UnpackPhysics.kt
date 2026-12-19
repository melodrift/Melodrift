package app.aether.ui.onboarding

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

internal enum class UnpackPhase {
    Sealed,
    Unzipping,
    Ejecting,
    Dropping,
    Headphones,
    Morphing,
    Revealed,
}

internal data class EjectPose(
    val pouchLiftFraction: Float,
    val pouchTiltXDeg: Float,
    val pouchRotateZDeg: Float,
    val pouchMouthOpen: Float,
    val pouchAlpha: Float,
    val headphonesYFraction: Float,
    val headphonesScale: Float,
    val headphonesRotateZDeg: Float,
    val headphonesAlpha: Float,
    val cableLagY: Float,
)

internal data class DropPose(
    val yFraction: Float,
    val scale: Float,
    val rotateZDeg: Float,
    val squashX: Float,
    val squashY: Float,
    val cableLagY: Float,
    val cableSwayX: Float,
    val shadowScale: Float,
    val shadowAlpha: Float,
)

internal data class MorphState(
    val converge: Float,
    val headphonesAlpha: Float,
    val ringReveal: Float,
    val starReach: Float,
    val coreFlash: Float,
    val particleProgress: Float,
    val particleAlpha: Float,
    val starIntensity: Float,
)

internal object UnpackPhysics {
    const val UNZIP_COMPLETE_PROGRESS = 0.65f
    const val UNZIP_FLICK_MIN_PROGRESS = 0.32f
    const val UNZIP_FLICK_VELOCITY_PX = 550f
    const val ZIPPER_TOOTH_TICKS = 9

    fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val span = (edge1 - edge0).coerceAtLeast(1e-5f)
        val t = ((x - edge0) / span).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    fun shouldCompleteUnzip(progress: Float, velocityPxPerSec: Float): Boolean =
        progress >= UNZIP_COMPLETE_PROGRESS || (progress >= UNZIP_FLICK_MIN_PROGRESS && velocityPxPerSec >= UNZIP_FLICK_VELOCITY_PX)

    fun zipperToothIndex(progress: Float, toothCount: Int = ZIPPER_TOOTH_TICKS): Int =
        (progress.coerceIn(0f, 1f) * toothCount).toInt()

    fun evalEjectPose(t: Float): EjectPose {
        val p = t.coerceIn(0f, 1f)
        val openCurve = smoothstep(0f, 0.36f, p)
        val liftCurve = smoothstep(0.24f, 1f, p)
        val phoneAppear = smoothstep(0.12f, 0.32f, p)
        val phoneDrop = smoothstep(0.18f, 1f, p)
        return EjectPose(
            pouchLiftFraction = -1.65f * liftCurve * liftCurve,
            pouchTiltXDeg = lerp(0f, 34f, openCurve) * (1f - 0.55f * liftCurve),
            pouchRotateZDeg = -7f * sin(liftCurve * PI).toFloat(),
            pouchMouthOpen = lerp(0.36f, 1f, openCurve),
            pouchAlpha = 1f - smoothstep(0.54f, 0.98f, p),
            headphonesYFraction = lerp(-0.14f, 0.18f, phoneDrop),
            headphonesScale = lerp(0.56f, 0.88f, phoneDrop),
            headphonesRotateZDeg = lerp(-6f, -20f, phoneDrop),
            headphonesAlpha = phoneAppear,
            cableLagY = lerp(0.05f, -0.24f, phoneDrop),
        )
    }

    private fun impactBell(t: Float, center: Float, width: Float): Float {
        val d = (t - center) / width
        return exp(-(d * d))
    }

    fun evalDropPose(t: Float): DropPose {
        val p = t.coerceIn(0f, 1f)
        val y: Float
        val rot: Float
        when {
            p < 0.35f -> {
                val u = p / 0.35f
                y = lerp(0.18f, 1f, u * u)
                rot = lerp(-20f, 8f, u)
            }
            p < 0.68f -> {
                val u = (p - 0.35f) / 0.33f
                val arch = 4f * u * (1f - u)
                y = 1f - 0.44f * arch
                rot = lerp(8f, -4f, smoothstep(0f, 0.7f, u)) + 4f * smoothstep(0.7f, 1f, u)
            }
            p < 0.90f -> {
                val u = (p - 0.68f) / 0.22f
                val arch = 4f * u * (1f - u)
                y = 1f - 0.12f * arch
                rot = lerp(0f, 1.5f, arch) * (1f - u)
            }
            else -> {
                y = 1f
                rot = 0f
            }
        }
        val bump1 = impactBell(p, 0.35f, 0.055f)
        val bump2 = impactBell(p, 0.68f, 0.045f)
        val squashAmt = bump1 * 0.13f + bump2 * 0.055f
        val cableLag = when {
            p < 0.35f -> lerp(-0.24f, -0.34f, p / 0.35f)
            p < 0.56f -> lerp(-0.34f, 0.24f, smoothstep(0.35f, 0.56f, p))
            else -> lerp(0.24f, 0f, smoothstep(0.56f, 0.94f, p))
        }
        val cableSway = sin(p * PI * 2.5f).toFloat() * (1f - p) * 0.16f
        val floorProximity = (y.coerceIn(0f, 1f))
        return DropPose(
            yFraction = y,
            scale = lerp(0.88f, 0.95f, smoothstep(0f, 0.9f, p)),
            rotateZDeg = rot,
            squashX = 1f + squashAmt * 0.85f,
            squashY = 1f - squashAmt,
            cableLagY = cableLag,
            cableSwayX = cableSway,
            shadowScale = lerp(0.45f, 1f, floorProximity),
            shadowAlpha = lerp(0.25f, 1f, floorProximity),
        )
    }

    fun impactStage(t: Float): Int = when {
        t >= 0.68f -> 2
        t >= 0.35f -> 1
        else -> 0
    }

    fun evalMorphState(t: Float): MorphState {
        val p = t.coerceIn(0f, 1f)
        val converge = smoothstep(0f, 0.44f, p)
        val headphonesAlpha = 1f - smoothstep(0.32f, 0.50f, p)
        val ringReveal = smoothstep(0.24f, 0.56f, p)
        val starU = ((p - 0.35f) / 0.57f).coerceIn(0f, 1f)
        val baseSettle = 1f - (1f - starU) * (1f - starU) * (1f - starU)
        val overshoot = sin(starU * PI).toFloat() * (1f - starU) * 0.15f
        val starReach = if (p < 0.35f) 0f else (baseSettle + overshoot).coerceIn(0f, 1.05f)
        val flashDist = (p - 0.42f) / 0.11f
        val coreFlash = exp(-(flashDist * flashDist))
        val particleProgress = ((p - 0.04f) / 0.90f).coerceIn(0f, 1f)
        val particleAlpha = smoothstep(0.04f, 0.20f, p) * (1f - smoothstep(0.76f, 0.98f, p))
        return MorphState(
            converge = converge,
            headphonesAlpha = headphonesAlpha,
            ringReveal = ringReveal,
            starReach = starReach,
            coreFlash = coreFlash,
            particleProgress = particleProgress,
            particleAlpha = particleAlpha,
            starIntensity = 1f + 0.34f * coreFlash,
        )
    }
}
