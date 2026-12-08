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

/**
 * Corner-normalized radial fisheye lookup scale (`(1 + k*r^2)/(1 + k)`):
 * returns `< 1` at the center (magnified dome) and `1.0` at every viewport corner
 * regardless of portrait or landscape aspect ratio so corners never clip black.
 */
internal fun fisheyeWarpFactor(rSquared: Float, strength: Float): Float {
    val k = strength.coerceAtLeast(0f)
    if (k <= 0.0001f) return 1f
    val r2 = rSquared.coerceIn(0f, 1.25f)
    return ((1f + k * r2) / (1f + k)).coerceIn(0.45f, 1.25f)
}

@Language("AGSL")
private const val KINETIC_FISHEYE_SHADER = """
    uniform shader content;
    uniform float2 size;
    uniform float strength;
    uniform float chroma;
    uniform float vignette;

    half4 sampleSafe(float2 px, float2 maxPx) {
        float2 edgeFade = smoothstep(float2(0.0), float2(3.0), px)
            * smoothstep(maxPx, maxPx - float2(3.0), px);
        float2 clamped = clamp(px, float2(0.5), maxPx - float2(0.5));
        return content.eval(clamped) * (edgeFade.x * edgeFade.y);
    }

    half4 main(float2 coord) {
        float2 halfSize = size * 0.5;
        float2 fromCenter = coord - halfSize;
        float invDiag = 1.0 / max(length(halfSize), 1.0);
        float2 p = fromCenter * invDiag;
        float r2 = clamp(dot(p, p), 0.0, 1.0);

        float factor = (1.0 + strength * r2) / max(1.0 + strength, 1.0);
        float2 sampleCoord = halfSize + fromCenter * factor;

        float2 dir = (r2 > 0.0004) ? normalize(fromCenter) : float2(0.0);
        float2 ca = dir * (chroma * r2);

        half4 cG = sampleSafe(sampleCoord, size);
        half rC = sampleSafe(sampleCoord + ca, size).r;
        half bC = sampleSafe(sampleCoord - ca, size).b;
        half4 outCol = half4(rC, cG.g, bC, cG.a);

        float vig = clamp(1.0 - vignette * r2 * 1.15, 0.55, 1.0);
        return half4(outCol.rgb * vig, outCol.a);
    }
"""

/**
 * Applies a smooth optical fisheye barrel lens and subtle outer prism dispersion to the
 * kinetic lyrics stage (API 33+ AGSL hardware shader; clean no-op when reduced motion is active).
 */
@Composable
internal fun Modifier.kineticFisheye(
    enabled: Boolean,
    strength: Float = 0.24f,
    chromaDp: Float = 2.6f,
    vignette: Float = 0.22f,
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
        // Quantize animated strength slightly to reuse RenderEffect instances across resting frames.
        val qStrength = ((strength * 200f).toInt() / 200f).coerceIn(0f, 0.6f)
        val qChroma = chromaDp * density
        val key = Triple(w, h, qStrength)
        if (cache[0] != key) {
            shader.setFloatUniform("size", w, h)
            shader.setFloatUniform("strength", qStrength)
            shader.setFloatUniform("chroma", qChroma)
            shader.setFloatUniform("vignette", vignette)
            cache[0] = key
            cache[1] = RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
        }
        renderEffect = cache[1] as androidx.compose.ui.graphics.RenderEffect
    }
}
