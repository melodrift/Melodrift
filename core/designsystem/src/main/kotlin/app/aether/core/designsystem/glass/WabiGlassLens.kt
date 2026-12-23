package app.aether.core.designsystem.glass

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import org.intellij.lang.annotations.Language
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.max

/**
 * Snapshot of the Wabi-inspired optical glass dome passed to [wabiGlassLens] every frame.
 * All coordinates and radii are in pixels within the modified composable's coordinate space.
 */
data class WabiLensState(
    val centerX: Float = 0f,
    val centerY: Float = 0f,
    val radiusX: Float = 0f,
    val radiusY: Float = 0f,
    val velDirX: Float = 1f,
    val velDirY: Float = 0f,
    val velAmt: Float = 0f,
    val press: Float = 0f,
    val ripplePhase: Float = 0f,
    val rippleAmp: Float = 0f,
    val strength: Float = 1f,
    val time: Float = 0f,
    val dispersion: Float = 0.20f,
)

/**
 * Monochrome editorial AGSL refraction & displacement lens inspired by Wabi's liquid-glass dome.
 *
 * Inside the dome footprint, pixels beneath the lens are magnified in the center, steeply bent at
 * the curved meniscus rim, perturbed by damped concentric ripples, and finished with upper-left
 * softbox speculars, a neutral Fresnel rim, and subtle silver-pearl bevel dispersion.
 * Pixels outside `rho > 1.32` exit immediately with a single unmodified `content.eval`.
 */
@Language("AGSL")
const val WABI_LENS_SHADER: String = """
uniform shader content;
uniform float2 size;
uniform float2 center;
uniform float2 radii;
uniform float2 velDir;
uniform float velAmt;
uniform float press;
uniform float ripplePhase;
uniform float rippleAmp;
uniform float strength;
uniform float time;
uniform float dispersion;

half4 main(float2 coord) {
    float2 safeSize = max(size, float2(1.0));
    float2 cMax = max(safeSize - float2(0.5), float2(0.5));
    float2 safeRadii = max(radii, float2(1.0));

    if (strength <= 0.001) {
        return content.eval(clamp(coord, float2(0.5), cMax));
    }

    float2 p = coord - center;
    float dLen = length(velDir);
    float2 dir = dLen > 0.0001 ? (velDir / dLen) : float2(1.0, 0.0);
    float2 perp = float2(-dir.y, dir.x);

    float lp = dot(p, dir);
    float lq = dot(p, perp);
    float2 q = float2(lp / safeRadii.x, lq / safeRadii.y);
    float rho = length(q);

    if (rho > 1.34) {
        return content.eval(clamp(coord, float2(0.5), cMax));
    }

    // Soft meniscus collar and contact shadow immediately outside the dome.
    if (rho >= 1.0) {
        float t = (rho - 1.0) / 0.34;
        float shadow = exp(-t * t * 4.6) * (0.20 + 0.07 * press) * strength;
        float pullPx = (1.0 - t) * (1.0 - t) * 2.5 * strength;
        float2 rawDir = dir * (q.x * safeRadii.x) + perp * (q.y * safeRadii.y);
        float rawLen = length(rawDir);
        float2 sDir = rawLen > 0.0001 ? (rawDir / rawLen) : float2(0.0, 1.0);
        half4 outer = content.eval(clamp(coord + sDir * pullPx, float2(0.5), cMax));
        float halo = exp(-t * t * 28.0) * 0.09 * strength;
        float3 outerRgb = float3(outer.rgb) * (1.0 - shadow) + float3(0.95, 0.97, 1.0) * halo;
        return half4(half3(clamp(outerRgb, float3(0.0), float3(float(outer.a)))), outer.a);
    }

    float z = sqrt(max(0.0, 1.0 - rho * rho));
    float2 qDir = rho > 0.0001 ? (q / rho) : float2(0.0, 0.0);
    float2 rawDir = dir * (qDir.x * safeRadii.x) + perp * (qDir.y * safeRadii.y);
    float rawLen = length(rawDir);
    float2 screenDir = rawLen > 0.0001 ? (rawDir / rawLen) : float2(0.0, 1.0);

    float avgR = 0.5 * (safeRadii.x + safeRadii.y);

    // Damped concentric ripple across the meniscus surface (smooth liquid wave without UV folding).
    float waveArg = rho * 10.5 - ripplePhase;
    float rippleEnv = rippleAmp * exp(-rho * 1.25);
    float rippleDisp = sin(waveArg) * rippleEnv * 6.5;
    float rippleSlope = cos(waveArg) * rippleEnv * 0.16;

    // Convex center magnification + steep edge Snell bend along the glass bevel.
    float breath = 1.0 + 0.02 * sin(time * 1.15);
    float mag = (0.22 + 0.12 * press) * (1.0 - rho * rho * 0.42) * breath;
    float edgeBend = pow(max(0.0, rho), 3.2) * (0.34 + 0.14 * press);
    float2 magOffset = -p * mag * strength;
    float2 edgeOffset = -screenDir * (edgeBend * avgR * 0.46 * strength);
    float2 waveOffset = screenDir * (rippleDisp * strength);
    float2 refracted = coord + magOffset + edgeOffset + waveOffset;

    half4 base = content.eval(clamp(refracted, float2(0.5), cMax));
    float3 col = float3(base.rgb);

    // Subtle monochrome-pearl edge dispersion near the rim only (center stays pure neutral).
    float edgeBand = pow(max(0.0, rho), 2.65);
    float dispPx = edgeBand * avgR * 0.036 * dispersion * strength;
    if (dispPx > 0.05) {
        float2 dispVec = screenDir * dispPx;
        float rCh = float(content.eval(clamp(refracted + dispVec, float2(0.5), cMax)).r);
        float bCh = float(content.eval(clamp(refracted - dispVec, float2(0.5), cMax)).b);
        col = mix(col, float3(rCh, col.g, bCh), 0.72);
    }

    // Physical Fresnel rim & crisp neutral studio softbox reflections.
    float rimSlope = (rho * (1.10 + 0.10 * velAmt)) / max(z, 0.14);
    float3 normal = normalize(float3(screenDir * (rimSlope + rippleSlope), 1.0));
    float ndotv = clamp(normal.z, 0.0, 1.0);
    float fresnel = pow(max(0.0, 1.0 - ndotv), 2.85);

    float3 lightKey = normalize(float3(-0.56, -0.72, 0.42));
    float3 lightFill = normalize(float3(0.62, 0.70, 0.36));
    float3 halfKey = normalize(lightKey + float3(0.0, 0.0, 1.0));
    float3 halfFill = normalize(lightFill + float3(0.0, 0.0, 1.0));

    float specKey = pow(max(0.0, dot(normal, halfKey)), 52.0) * (0.42 + 0.14 * press);
    float specSoft = pow(max(0.0, dot(normal, halfKey)), 8.0) * 0.06;
    float specFill = pow(max(0.0, dot(normal, halfFill)), 26.0) * 0.18;

    float rimHairline = smoothstep(0.855, 0.968, rho) * (1.0 - smoothstep(0.968, 1.0, rho));
    float causticAngle = atan(screenDir.y, screenDir.x);
    float innerMeniscus = smoothstep(0.66, 0.97, rho) * (0.09 + 0.045 * sin(causticAngle * 2.0 + time * 0.9));
    float innerShade = smoothstep(0.58, 0.99, rho) * 0.16;
    col *= (1.0 - innerShade * 0.52);

    float domeBody = 1.0 - smoothstep(0.88, 1.0, rho);
    col += float3(0.014, 0.015, 0.018) * domeBody;

    float lightSum = specKey + specSoft + specFill + rimHairline * (0.38 + 0.12 * press) + fresnel * 0.22 + innerMeniscus * 0.42;
    col += float3(0.96, 0.98, 1.0) * lightSum * strength;

    if (rho > 0.96) {
        float edgeAA = 1.0 - smoothstep(0.96, 1.0, rho);
        float3 orig = float3(content.eval(clamp(coord, float2(0.5), cMax)).rgb);
        col = mix(orig, col, edgeAA);
    }

    return half4(half3(clamp(col, float3(0.0), float3(float(base.a)))), base.a);
}
"""

/**
 * Applies the Wabi-inspired liquid glass displacement dome over this composable's rendered content.
 *
 * - On Android 13+ (API 33+) it runs [WABI_LENS_SHADER] directly on the GPU via [RenderEffect].
 * - On Android 10–12 (API 29–32) it renders a clean monochrome specular glass dome overlay so
 *   every supported API level displays the lens without errors.
 * - Pass [stateProvider] as a lambda so updates happen inside the draw/graphicsLayer phase with
 *   zero Compose recompositions per frame.
 */
@Composable
fun Modifier.wabiGlassLens(
    stateProvider: () -> WabiLensState,
    simple: Boolean = false,
): Modifier {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val shader = remember { RuntimeShader(WABI_LENS_SHADER) }
        return this.graphicsLayer {
            val s = stateProvider()
            if (size.width <= 0f || size.height <= 0f || s.radiusX <= 1f || s.radiusY <= 1f || s.strength <= 0.001f) {
                renderEffect = null
                return@graphicsLayer
            }
            shader.setFloatUniform("size", size.width, size.height)
            shader.setFloatUniform("center", s.centerX, s.centerY)
            shader.setFloatUniform("radii", s.radiusX, s.radiusY)
            shader.setFloatUniform("velDir", s.velDirX, s.velDirY)
            shader.setFloatUniform("velAmt", s.velAmt.coerceIn(0f, 1f))
            shader.setFloatUniform("press", s.press.coerceIn(0f, 1.5f))
            shader.setFloatUniform("ripplePhase", s.ripplePhase)
            shader.setFloatUniform("rippleAmp", s.rippleAmp.coerceIn(0f, 1.5f))
            shader.setFloatUniform("strength", s.strength.coerceIn(0f, 1f))
            shader.setFloatUniform("time", s.time)
            shader.setFloatUniform("dispersion", if (simple) 0f else s.dispersion.coerceIn(0f, 1f))
            renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
        }
    }
    return this.drawWithContent {
        drawContent()
        val s = stateProvider()
        if (s.radiusX <= 1f || s.radiusY <= 1f || s.strength <= 0.001f) return@drawWithContent
        val angleDeg = (atan2(s.velDirY, s.velDirX) * 180.0 / PI).toFloat()
        val rMax = max(s.radiusX, s.radiusY)
        val c = Offset(s.centerX, s.centerY)
        rotate(angleDeg, pivot = c) {
            scale(scaleX = s.radiusX / rMax, scaleY = s.radiusY / rMax, pivot = c) {
                val topLeft = Offset(c.x - rMax, c.y - rMax)
                val ovalSize = Size(rMax * 2f, rMax * 2f)
                drawOval(
                    brush = Brush.radialGradient(
                        0f to Color.White.copy(alpha = 0.08f * s.strength),
                        0.72f to Color.White.copy(alpha = 0.02f * s.strength),
                        0.94f to Color.White.copy(alpha = (0.18f + 0.08f * s.press) * s.strength),
                        1f to Color.Transparent,
                        center = c,
                        radius = rMax,
                    ),
                    topLeft = topLeft,
                    size = ovalSize,
                )
                drawOval(
                    brush = Brush.linearGradient(
                        0f to Color.White.copy(alpha = (0.62f + 0.16f * s.press) * s.strength),
                        0.45f to Color.White.copy(alpha = 0.10f * s.strength),
                        1f to Color.White.copy(alpha = 0.30f * s.strength),
                        start = topLeft,
                        end = Offset(topLeft.x + ovalSize.width, topLeft.y + ovalSize.height),
                    ),
                    topLeft = topLeft,
                    size = ovalSize,
                    style = Stroke(width = 1.2.dp.toPx()),
                )
            }
        }
    }
}
