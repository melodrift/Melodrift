package app.aether.ui.lyrics.kinetic

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import app.aether.core.designsystem.glass.LocalReduceMotion
import org.intellij.lang.annotations.Language
import kotlin.math.hypot

/**
 * Smooth radial saturation curve `r^2 / (1 + 0.65 * r^2)` relative to the text dome radius,
 * normalized by the viewport corner radius so fisheye curvature peaks on central lyrics while
 * keeping every sample strictly inside the layer bounds across portrait and landscape screens.
 */
internal fun fisheyeWarpFactor(
    distanceSqNorm: Float,
    strength: Float,
    cornerNormSq: Float = 1f,
): Float {
    val k = strength.coerceAtLeast(0f)
    if (k <= 0.0001f) return 1f
    val r2 = distanceSqNorm.coerceAtLeast(0f)
    val c2 = cornerNormSq.coerceAtLeast(r2).coerceAtLeast(0.0001f)
    val curved = r2 / (1f + 0.65f * r2)
    val cornerCurved = c2 / (1f + 0.65f * c2)
    return ((1f + k * curved) / (1f + k * cornerCurved)).coerceIn(0.45f, 1.0f)
}

internal fun fisheyeNormalizedRadiusSq(dx: Float, dy: Float, halfW: Float, halfH: Float): Float {
    val domeRadius = (minOf(halfW, halfH) * 0.78f).coerceAtLeast(1f)
    val px = dx / domeRadius
    val py = dy / domeRadius
    return px * px + py * py
}

internal fun fisheyeCornerRadiusSq(halfW: Float, halfH: Float): Float {
    val domeRadius = (minOf(halfW, halfH) * 0.78f).coerceAtLeast(1f)
    val diag = hypot(halfW, halfH) / domeRadius
    return diag * diag
}

@Language("AGSL")
private const val KINETIC_FISHEYE_SHADER = """
    uniform shader content;
    uniform float2 size;
    uniform float strength;
    uniform float chroma;

    half4 sampleSafe(float2 px, float2 maxPx) {
        float2 edgeFade = smoothstep(float2(0.0), float2(3.0), px)
            * smoothstep(maxPx, maxPx - float2(3.0), px);
        float2 clamped = clamp(px, float2(0.5), maxPx - float2(0.5));
        return content.eval(clamped) * (edgeFade.x * edgeFade.y);
    }

    half4 main(float2 coord) {
        float2 halfSize = size * 0.5;
        float2 fromCenter = coord - halfSize;
        float domeR = max(min(halfSize.x, halfSize.y) * 0.78, 1.0);

        float2 p = fromCenter / domeR;
        float r2Raw = dot(p, p);
        float curved = r2Raw / (1.0 + 0.65 * r2Raw);

        float cornerDist = length(halfSize) / domeR;
        float cornerRaw = cornerDist * cornerDist;
        float cornerCurved = cornerRaw / (1.0 + 0.65 * cornerRaw);

        float factor = (1.0 + strength * curved) / max(1.0 + strength * cornerCurved, 1.0);
        float2 sampleCoord = halfSize + fromCenter * factor;

        float2 dir = (r2Raw > 0.0004) ? normalize(fromCenter) : float2(0.0);
        float rim = clamp(curved / max(cornerCurved, 0.001), 0.0, 1.0);
        float2 ca = dir * (chroma * rim);

        half4 sG = sampleSafe(sampleCoord, size);
        half4 sR = sampleSafe(sampleCoord + ca, size);
        half4 sB = sampleSafe(sampleCoord - ca, size);
        half outA = max(sG.a, max(sR.a, sB.a));
        return half4(sR.r, sG.g, sB.b, outA);
    }
"""

/**
 * Applies optical fisheye lens curvature and chromatic edge dispersion exclusively to the kinetic
 * text layer (API 33+ AGSL hardware shader; clean no-op when disabled or reduced motion is active).
 */
@Composable
internal fun Modifier.kineticFisheye(
    enabled: Boolean,
    strength: Float = 0.28f,
    chromaDp: Float = 2.4f,
): Modifier {
    val reduce = LocalReduceMotion.current
    if (!enabled || reduce || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return this
    val density = LocalDensity.current.density
    val shader = remember { RuntimeShader(KINETIC_FISHEYE_SHADER) }
    val cache = remember { arrayOfNulls<Any>(2) }
    return this.graphicsLayer {
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) {
            renderEffect = null
            return@graphicsLayer
        }
        val qStrength = ((strength * 200f).toInt() / 200f).coerceIn(0f, 0.65f)
        val qChroma = chromaDp * density
        val key = Triple(w, h, qStrength)
        if (cache[0] != key) {
            shader.setFloatUniform("size", w, h)
            shader.setFloatUniform("strength", qStrength)
            shader.setFloatUniform("chroma", qChroma)
            cache[0] = key
            cache[1] = RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
        }
        renderEffect = cache[1] as androidx.compose.ui.graphics.RenderEffect
    }
}
