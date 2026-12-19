package app.aether.ui.onboarding

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import app.aether.core.designsystem.component.drawLightCrossMorph
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val POUCH_BODY_SHADER = """
    uniform float2 rectOrigin;
    uniform float2 rectSize;
    uniform float2 tilt;
    uniform float mouthOpen;

    float hash(float2 p) {
        float3 q = fract(float3(p.xyx) * 0.1031);
        q += dot(q, q.yzx + 33.33);
        return fract((q.x + q.y) * q.z);
    }

    float noise(float2 p) {
        float2 i = floor(p);
        float2 f = fract(p);
        f = f * f * (3.0 - 2.0 * f);
        float a = hash(i);
        float b = hash(i + float2(1.0, 0.0));
        float c = hash(i + float2(0.0, 1.0));
        float d = hash(i + float2(1.0, 1.0));
        return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
    }

    float sdRoundBox(float2 p, float2 b, float r) {
        float2 q = abs(p) - b + float2(r);
        return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
    }

    float pouchHeight(float2 q, float sd) {
        float r2 = dot(q * float2(0.84, 0.88), q * float2(0.84, 0.88));
        float dome = sqrt(max(0.05, 1.0 - min(0.95, r2)));
        float welt = exp(-pow(max(0.0001, abs(sd + 0.055)) / 0.020, 2.0)) * 0.042;
        // Subtle molded headphones silhouette embossed into the matte carry shell
        float archDist = abs(length(q - float2(0.0, 0.06)) - 0.44);
        float archMask = smoothstep(0.10, -0.05, q.y - 0.10);
        float moldArch = exp(-pow(max(0.0001, archDist) / 0.065, 2.0)) * archMask * 0.032;
        float leftCup = exp(-pow(max(0.0001, length((q - float2(-0.34, 0.24)) * float2(1.25, 0.92))) / 0.19, 2.0));
        float rightCup = exp(-pow(max(0.0001, length((q - float2(0.34, 0.24)) * float2(1.25, 0.92))) / 0.19, 2.0));
        float moldCups = (leftCup + rightCup) * 0.038;
        float seamGroove = -exp(-pow(max(0.0001, abs(q.y + 0.62)) / 0.032, 2.0)) * 0.055;
        return dome * 0.52 + welt + moldArch + moldCups + seamGroove;
    }

    half4 main(float2 p) {
        float2 q = (p - rectOrigin) / rectSize * 2.0 - 1.0;
        // Gentle pouch taper and sculpted hard-shell silhouette
        float2 shaped = q * float2(1.0 + 0.016 * q.y, 1.0);
        float sd = sdRoundBox(shaped, float2(0.982, 0.982), 0.21);
        float alpha = smoothstep(0.018, -0.016, sd);
        if (alpha <= 0.002) {
            return half4(0.0);
        }

        float eps = 0.012;
        float hC = pouchHeight(q, sd);
        float hX = pouchHeight(q + float2(eps, 0.0), sdRoundBox((q + float2(eps, 0.0)) * float2(1.0 + 0.016 * q.y, 1.0), float2(0.982, 0.982), 0.21));
        float hY = pouchHeight(q + float2(0.0, eps), sdRoundBox((q + float2(0.0, eps)) * float2(1.0 + 0.016 * (q.y + eps), 1.0), float2(0.982, 0.982), 0.21));
        float3 n = normalize(float3((hC - hX) / eps, (hC - hY) / eps, 1.0));

        // Micro-pebbled ballistic weave
        float weave = noise(p * 0.45) * 0.55 + noise(p * 1.35) * 0.45;
        float fine = hash(floor(p * 0.85)) - 0.5;
        n = normalize(n + float3((weave - 0.5) * 0.08, (weave - 0.5) * 0.08, 0.0));

        float3 viewDir = float3(0.0, 0.0, 1.0);
        float3 keyDir = normalize(float3(-0.38 + tilt.x * 0.45, -0.62 + tilt.y * 0.25, 0.72));
        float3 rimDir = normalize(float3(0.62 - tilt.x * 0.25, -0.35, 0.52));

        float diff = max(0.0, dot(n, keyDir));
        float3 halfVec = normalize(keyDir + viewDir);
        float spec = pow(max(0.0001, dot(n, halfVec)), 16.0);
        float rimSpec = pow(max(0.0001, dot(n, normalize(rimDir + viewDir))), 22.0);
        float fresnel = pow(max(0.0001, 1.0 - clamp(n.z, 0.0, 1.0)), 1.65);

        // Obsidian matte base + brushed silver edge catchlight
        float3 base = float3(0.036, 0.039, 0.046);
        float3 lit = float3(0.095, 0.102, 0.118) * diff;
        float3 sheen = float3(0.24, 0.255, 0.285) * spec * 0.52;
        float3 rim = float3(0.55, 0.58, 0.64) * (fresnel * 0.34 + rimSpec * 0.28);

        // Subtle shadow band immediately under the zipper seam and inside collar
        float seamShadow = 1.0 - exp(-pow(max(0.0001, abs(q.y + 0.56)) / 0.06, 2.0)) * 0.35;
        float3 col = (base + lit + sheen + rim) * seamShadow;
        col += (weave - 0.5) * 0.016 + fine * 0.008;

        // Sharp brushed outer bevel hairline
        float outerRim = smoothstep(-0.045, -0.004, sd) * (0.28 + 0.45 * max(0.0, -q.y));
        col += float3(0.32, 0.34, 0.38) * outerRim * 0.42;

        col = clamp(col, 0.0, 1.0);
        return half4(half3(col) * alpha, alpha);
    }
"""

internal interface PouchSurfacePainter {
    fun drawShell(
        scope: DrawScope,
        pouchRect: Rect,
        cornerRadiusPx: Float,
        tiltX: Float,
        tiltY: Float,
        mouthOpen: Float,
    )
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class ShaderPouchPainter : PouchSurfacePainter {
    private val shader = RuntimeShader(POUCH_BODY_SHADER)
    private val brush = ShaderBrush(shader)

    override fun drawShell(
        scope: DrawScope,
        pouchRect: Rect,
        cornerRadiusPx: Float,
        tiltX: Float,
        tiltY: Float,
        mouthOpen: Float,
    ) = with(scope) {
        shader.setFloatUniform("rectOrigin", pouchRect.left, pouchRect.top)
        shader.setFloatUniform("rectSize", pouchRect.width.coerceAtLeast(1f), pouchRect.height.coerceAtLeast(1f))
        shader.setFloatUniform("tilt", tiltX, tiltY)
        shader.setFloatUniform("mouthOpen", mouthOpen)
        val pad = cornerRadiusPx * 0.12f
        drawRect(
            brush = brush,
            topLeft = Offset(pouchRect.left - pad, pouchRect.top - pad),
            size = Size(pouchRect.width + pad * 2f, pouchRect.height + pad * 2f),
        )
    }
}

private object FallbackPouchPainter : PouchSurfacePainter {
    override fun drawShell(
        scope: DrawScope,
        pouchRect: Rect,
        cornerRadiusPx: Float,
        tiltX: Float,
        tiltY: Float,
        mouthOpen: Float,
    ) = with(scope) {
        val rr = CornerRadius(cornerRadiusPx, cornerRadiusPx)
        drawRoundRect(
            brush = Brush.radialGradient(
                0f to Color(0xFF232730),
                0.62f to Color(0xFF121419),
                1f to Color(0xFF090A0D),
                center = Offset(
                    pouchRect.center.x + tiltX * pouchRect.width * 0.12f,
                    pouchRect.top + pouchRect.height * 0.38f,
                ),
                radius = pouchRect.maxDimension * 0.72f,
            ),
            topLeft = pouchRect.topLeft,
            size = pouchRect.size,
            cornerRadius = rr,
        )
        // Subtle molded headphone ridge silhouette on the shell
        val center = pouchRect.center
        val w = pouchRect.width
        drawArc(
            brush = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.08f), Color.Transparent)),
            startAngle = 195f,
            sweepAngle = 150f,
            useCenter = false,
            topLeft = Offset(center.x - w * 0.24f, center.y - w * 0.18f),
            size = Size(w * 0.48f, w * 0.44f),
            style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round),
        )
        drawRoundRect(
            brush = Brush.linearGradient(
                listOf(Color(0x66C8CFD8), Color(0x22707782), Color(0x55AEB5C0)),
                start = pouchRect.topLeft,
                end = pouchRect.bottomRight,
            ),
            topLeft = pouchRect.topLeft,
            size = pouchRect.size,
            cornerRadius = rr,
            style = Stroke(width = 1.4.dp.toPx()),
        )
    }
}

@Composable
internal fun rememberPouchSurfacePainter(): PouchSurfacePainter = remember {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ShaderPouchPainter() else FallbackPouchPainter
}

internal data class PouchGeometry(
    val pouchRect: Rect,
    val zipperLeftX: Float,
    val zipperRightX: Float,
    val zipperY: Float,
    val sliderX: Float,
)

internal fun computePouchGeometry(
    canvasSize: Size,
    unzipProgress: Float,
): PouchGeometry {
    val pouchW = minOf(canvasSize.width * 0.72f, canvasSize.height * 0.68f)
    val pouchH = pouchW * 0.94f
    val left = (canvasSize.width - pouchW) * 0.5f
    val top = (canvasSize.height - pouchH) * 0.5f
    val rect = Rect(left, top, left + pouchW, top + pouchH)
    val margin = pouchW * 0.105f
    val zipLeft = rect.left + margin
    val zipRight = rect.right - margin
    val zipY = rect.top + pouchH * 0.185f
    val sliderX = UnpackPhysics.lerp(zipLeft, zipRight, unzipProgress.coerceIn(0f, 1f))
    return PouchGeometry(
        pouchRect = rect,
        zipperLeftX = zipLeft,
        zipperRightX = zipRight,
        zipperY = zipY,
        sliderX = sliderX,
    )
}

internal fun DrawScope.drawHeadphonesPouch(
    painter: PouchSurfacePainter,
    geometry: PouchGeometry,
    unzipProgress: Float,
    mouthBloom: Float,
    tiltX: Float,
    tiltY: Float,
    pullHeld: Boolean,
    pulsePhase: Float,
    showPullGuide: Boolean,
    sliderDragVelocity: Float,
    showPeekingHeadphones: Boolean,
) {
    val rect = geometry.pouchRect
    val cornerR = rect.width * 0.115f

    // 1. Molded matte-obsidian & brushed-silver pouch shell
    painter.drawShell(
        scope = this,
        pouchRect = rect,
        cornerRadiusPx = cornerR,
        tiltX = tiltX,
        tiltY = tiltY,
        mouthOpen = mouthBloom,
    )

    // 2. Perimeter stitched welt seam
    val inset = rect.width * 0.052f
    val stitchRect = Rect(
        rect.left + inset,
        rect.top + inset,
        rect.right - inset,
        rect.bottom - inset,
    )
    drawRoundRect(
        color = Color(0xFF474C56).copy(alpha = 0.65f),
        topLeft = stitchRect.topLeft,
        size = stitchRect.size,
        cornerRadius = CornerRadius(cornerR * 0.85f, cornerR * 0.85f),
        style = Stroke(
            width = 1.1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.5.dp.toPx(), 3.2.dp.toPx()), 0f),
        ),
    )

    // 3. Embossed Melodrift star medallion in lower-right corner
    val badgeCenter = Offset(rect.right - rect.width * 0.18f, rect.bottom - rect.height * 0.18f)
    val badgeRadius = rect.width * 0.072f
    drawCircle(
        color = Color(0xFF0A0B0E),
        radius = badgeRadius,
        center = badgeCenter,
    )
    drawCircle(
        brush = Brush.linearGradient(
            listOf(Color(0xFF98A0AC), Color(0xFF3E434D), Color(0xFFC2C9D4)),
            start = badgeCenter - Offset(badgeRadius, badgeRadius),
            end = badgeCenter + Offset(badgeRadius, badgeRadius),
        ),
        radius = badgeRadius,
        center = badgeCenter,
        style = Stroke(width = 1.25.dp.toPx()),
    )
    drawLightCrossMorph(
        intensity = 0.62f,
        reach = 1f,
        ringReveal = 1f,
        centre = badgeCenter,
        extent = badgeRadius * 1.55f,
    )

    // 4. Top zipper track, open interior mouth & peeking headphones arch
    drawZipperAssembly(
        geometry = geometry,
        unzipProgress = unzipProgress,
        mouthBloom = mouthBloom,
        showPeekingHeadphones = showPeekingHeadphones,
        pullHeld = pullHeld,
        pulsePhase = pulsePhase,
        showPullGuide = showPullGuide,
        sliderDragVelocity = sliderDragVelocity,
    )
}

private fun DrawScope.drawZipperAssembly(
    geometry: PouchGeometry,
    unzipProgress: Float,
    mouthBloom: Float,
    showPeekingHeadphones: Boolean,
    pullHeld: Boolean,
    pulsePhase: Float,
    showPullGuide: Boolean,
    sliderDragVelocity: Float,
) {
    val rect = geometry.pouchRect
    val zipLeft = geometry.zipperLeftX
    val zipRight = geometry.zipperRightX
    val zipY = geometry.zipperY
    val splitX = geometry.sliderX
    val trackW = (zipRight - zipLeft).coerceAtLeast(1f)
    val openSpan = (splitX - zipLeft).coerceAtLeast(0f)

    // Dark recessed zipper tape channel across the top collar
    drawLine(
        color = Color(0xFF050608),
        start = Offset(zipLeft - 4.dp.toPx(), zipY),
        end = Offset(zipRight + 4.dp.toPx(), zipY),
        strokeWidth = 7.dp.toPx(),
        cap = StrokeCap.Round,
    )

    // Parted 3D mouth cavity where unzipped
    val openDepth = (rect.height * 0.095f * unzipProgress.coerceIn(0f, 1f) + rect.height * 0.165f * mouthBloom.coerceIn(0f, 1f))
    if (openSpan > 4.dp.toPx() && openDepth > 1.dp.toPx()) {
        val lipLift = openDepth * 0.56f
        val lipDrop = openDepth * 0.44f
        val mouthPath = Path().apply {
            moveTo(zipLeft, zipY)
            cubicTo(
                zipLeft + openSpan * 0.25f, zipY - lipLift * 1.15f,
                splitX - openSpan * 0.22f, zipY - lipLift,
                splitX, zipY,
            )
            cubicTo(
                splitX - openSpan * 0.22f, zipY + lipDrop,
                zipLeft + openSpan * 0.25f, zipY + lipDrop * 1.15f,
                zipLeft, zipY,
            )
            close()
        }

        // Suede interior lining
        drawPath(
            path = mouthPath,
            brush = Brush.verticalGradient(
                listOf(Color(0xFF040507), Color(0xFF151820), Color(0xFF08090C)),
                startY = zipY - lipLift,
                endY = zipY + lipDrop,
            ),
        )

        // Subtle silver headphones headband arch peeking inside the dark pouch interior
        if (showPeekingHeadphones && openDepth > 8.dp.toPx()) {
            val reveal = ((openDepth - 8.dp.toPx()) / (rect.height * 0.12f)).coerceIn(0f, 1f)
            clipPath(mouthPath) {
                val peekCenterX = rect.center.x
                val peekTop = zipY - lipLift * 0.25f + (1f - reveal) * 14.dp.toPx()
                val arcW = rect.width * 0.42f
                val arcH = rect.height * 0.36f
                drawArc(
                    brush = Brush.linearGradient(
                        listOf(Color(0xFF5D6370), Color(0xFFF3F6FA), Color(0xFF8E96A4)),
                        start = Offset(peekCenterX - arcW * 0.5f, peekTop),
                        end = Offset(peekCenterX + arcW * 0.5f, peekTop + arcH * 0.4f),
                    ),
                    startAngle = 200f,
                    sweepAngle = 140f,
                    useCenter = false,
                    topLeft = Offset(peekCenterX - arcW * 0.5f, peekTop),
                    size = Size(arcW, arcH),
                    alpha = reveal * 0.92f,
                    style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }

        // Upper & lower parted zipper rims + split silver teeth
        val upperLip = Path().apply {
            moveTo(zipLeft, zipY)
            cubicTo(
                zipLeft + openSpan * 0.25f, zipY - lipLift * 1.15f,
                splitX - openSpan * 0.22f, zipY - lipLift,
                splitX, zipY,
            )
        }
        val lowerLip = Path().apply {
            moveTo(zipLeft, zipY)
            cubicTo(
                zipLeft + openSpan * 0.25f, zipY + lipDrop * 1.15f,
                splitX - openSpan * 0.22f, zipY + lipDrop,
                splitX, zipY,
            )
        }
        drawPath(upperLip, color = Color(0xFF9BA3B0).copy(alpha = 0.72f), style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round))
        drawPath(lowerLip, color = Color(0xFFD5DCE6).copy(alpha = 0.80f), style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round))
    }

    // Interlocking silver metallic teeth on closed segment (splitX .. zipRight)
    val toothPitch = 4.2.dp.toPx()
    var x = splitX + 4.dp.toPx()
    var idx = 0
    while (x < zipRight - 2.dp.toPx()) {
        val stagger = if (idx % 2 == 0) -1.2.dp.toPx() else 1.2.dp.toPx()
        val shade = if (idx % 2 == 0) Color(0xFFD2D8E2) else Color(0xFF8E96A4)
        drawLine(
            color = shade,
            start = Offset(x, zipY + stagger - 1.5.dp.toPx()),
            end = Offset(x, zipY + stagger + 1.5.dp.toPx()),
            strokeWidth = 2.1.dp.toPx(),
            cap = StrokeCap.Round,
        )
        x += toothPitch
        idx++
    }

    // End-stop silver crimp on the right
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(Color(0xFFE5EAF2), Color(0xFF757D8A))),
        topLeft = Offset(zipRight - 2.dp.toPx(), zipY - 4.dp.toPx()),
        size = Size(5.5.dp.toPx(), 8.dp.toPx()),
        cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx()),
    )

    // Zipper slider carriage & hinged brushed-silver pull tab
    val sliderCenter = Offset(splitX, zipY)
    val pullAngle = (-sliderDragVelocity * 0.018f).coerceIn(-36f, 22f)
    if (unzipProgress < 0.995f || showPullGuide) {
        rotate(degrees = pullAngle, pivot = sliderCenter) {
            val tabRect = Rect(
                sliderCenter.x - 3.8.dp.toPx(),
                sliderCenter.y + 3.dp.toPx(),
                sliderCenter.x + 3.8.dp.toPx(),
                sliderCenter.y + 19.dp.toPx(),
            )
            drawRoundRect(
                brush = Brush.linearGradient(
                    listOf(Color(0xFF9EA6B2), Color(0xFFF3F6FB), Color(0xFF5D636F)),
                    start = tabRect.topLeft,
                    end = tabRect.bottomRight,
                ),
                topLeft = tabRect.topLeft,
                size = tabRect.size,
                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
            )
            drawCircle(
                color = Color(0xFF0A0B0E),
                radius = 1.4.dp.toPx(),
                center = Offset(sliderCenter.x, sliderCenter.y + 15.dp.toPx()),
            )
        }

        // Slider carriage body
        val bodyW = 13.dp.toPx()
        val bodyH = 10.dp.toPx()
        drawRoundRect(
            brush = Brush.verticalGradient(listOf(Color(0xFFF4F6FA), Color(0xFF8C94A2), Color(0xFF474C57))),
            topLeft = Offset(sliderCenter.x - bodyW * 0.5f, sliderCenter.y - bodyH * 0.5f),
            size = Size(bodyW, bodyH),
            cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
        )
    }

    // Pulsing luminous silver drag indicator dot
    if (showPullGuide) {
        val dotCenter = Offset(
            (sliderCenter.x).coerceIn(zipLeft, zipRight),
            zipY,
        )
        if (pulsePhase > 0.01f && !pullHeld) {
            val ringR = UnpackPhysics.lerp(10.dp.toPx(), 27.dp.toPx(), pulsePhase)
            val ringAlpha = (1f - pulsePhase) * 0.42f
            drawCircle(
                color = Color(0xFFE3E9F3).copy(alpha = ringAlpha),
                radius = ringR,
                center = dotCenter,
                style = Stroke(width = 1.4.dp.toPx()),
            )
        }
        val glowRadius = if (pullHeld) 24.dp.toPx() else 18.dp.toPx()
        drawCircle(
            brush = Brush.radialGradient(
                0f to Color.White.copy(alpha = if (pullHeld) 0.55f else 0.36f),
                0.5f to Color(0xFFC8D3E6).copy(alpha = 0.14f),
                1f to Color.Transparent,
                center = dotCenter,
                radius = glowRadius,
            ),
            radius = glowRadius,
            center = dotCenter,
            blendMode = BlendMode.Plus,
        )
        val dotR = if (pullHeld) 10.2.dp.toPx() else 8.6.dp.toPx()
        drawCircle(
            color = Color(0xFFFFFFFF),
            radius = dotR,
            center = dotCenter,
        )
        drawCircle(
            color = Color(0xFF98A3B6),
            radius = dotR,
            center = dotCenter,
            style = Stroke(width = 2.dp.toPx()),
        )
    }

    // Keep track width referenced cleanly
    if (trackW <= 0f) return
}
