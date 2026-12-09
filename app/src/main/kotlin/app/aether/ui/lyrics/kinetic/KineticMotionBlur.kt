package app.aether.ui.lyrics.kinetic

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import app.aether.core.designsystem.glass.LocalReduceMotion
import org.intellij.lang.annotations.Language
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val MAX_BLUR_SPAN_PX = 42f
private const val STATIONARY_BLUR_THRESHOLD = 0.35f

/**
 * Scalar directional + radial camera whip-blur magnitude in pixel-equivalent units.
 * Values below `0.35` keep static lyric typography crisp without extra GPU sampling.
 */
internal fun motionBlurMagnitude(vxPx: Float, vyPx: Float, radialBlur: Float): Float =
    hypot(vxPx, vyPx) + radialBlur.coerceAtLeast(0f) * 220f

@Language("AGSL")
private const val KINETIC_MOTION_BLUR_SHADER = """
    uniform shader content;
    uniform float2 size;
    uniform float2 dirPx;
    uniform float radialBlur;

    half4 sampleSafeBlur(float2 px, float2 maxPx) {
        float2 edge = smoothstep(float2(0.0), float2(4.0), px)
            * smoothstep(maxPx, maxPx - float2(4.0), px);
        float2 clamped = clamp(px, float2(0.5), maxPx - float2(0.5));
        return content.eval(clamped) * (edge.x * edge.y);
    }

    half4 main(float2 coord) {
        float blurMag = length(dirPx) + radialBlur * 220.0;
        if (blurMag < 0.35) {
            return content.eval(coord);
        }
        float2 center = size * 0.5;
        float2 radialOffset = (coord - center) * radialBlur;
        half4 acc = half4(0.0);
        float wSum = 0.0;
        for (int idx = 0; idx < 11; idx++) {
            float t = (float(idx) - 5.0) * 0.2;
            float w = 1.0 - abs(t) * 0.42;
            float2 samplePos = coord + dirPx * t + radialOffset * t;
            acc += sampleSafeBlur(samplePos, size) * w;
            wSum += w;
        }
        return acc / wSum;
    }
"""

/**
 * Applies hardware AGSL directional + radial shutter motion blur across the full stage layer
 * during camera whip-pans, row shifts, and word pop-ins (API 33+ no-op when camera is settled).
 */
@Composable
internal fun Modifier.kineticMotionBlur(
    velocityPxNow: () -> Offset,
    radialBlurNow: () -> Float,
): Modifier {
    val reduce = LocalReduceMotion.current
    if (reduce || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return this
    val shader = remember { RuntimeShader(KINETIC_MOTION_BLUR_SHADER) }
    val cache = remember { arrayOfNulls<Any>(2) }
    return this.graphicsLayer {
        val w = size.width
        val h = size.height
        val vel = velocityPxNow()
        val radial = radialBlurNow().coerceIn(0f, 0.075f)
        if (w <= 1f || h <= 1f || motionBlurMagnitude(vel.x, vel.y, radial) < STATIONARY_BLUR_THRESHOLD) {
            renderEffect = null
            return@graphicsLayer
        }
        val mag = hypot(vel.x, vel.y)
        val scale = if (mag > MAX_BLUR_SPAN_PX) MAX_BLUR_SPAN_PX / mag else 1f
        val qx = ((vel.x * scale) * 2f).roundToInt() / 2f
        val qy = ((vel.y * scale) * 2f).roundToInt() / 2f
        val qr = (radial * 500f).roundToInt() / 500f
        val key = "${w.toInt()}x${h.toInt()}:$qx:$qy:$qr"
        if (cache[0] != key) {
            shader.setFloatUniform("size", w, h)
            shader.setFloatUniform("dirPx", qx, qy)
            shader.setFloatUniform("radialBlur", qr)
            cache[0] = key
            cache[1] = RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
        }
        renderEffect = cache[1] as androidx.compose.ui.graphics.RenderEffect
    }
}
