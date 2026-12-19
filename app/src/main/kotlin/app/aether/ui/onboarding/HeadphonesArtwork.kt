package app.aether.ui.onboarding

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import app.aether.core.designsystem.component.drawLightCrossMorph
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

internal fun DrawScope.drawWiredHeadphones(
    centre: Offset,
    extent: Float,
    alpha: Float = 1f,
    cableLagY: Float = 0f,
    cableSwayX: Float = 0f,
    morphState: MorphState? = null,
) {
    if (extent <= 2f) return
    val converge = morphState?.converge ?: 0f
    val bodyAlpha = (alpha * (morphState?.headphonesAlpha ?: 1f)).coerceIn(0f, 1f)
    val opticalCore = Offset(centre.x, centre.y + extent * 0.095f)

    if (bodyAlpha > 0.004f) {
        drawHeadphonesBody(
            centre = centre,
            opticalCore = opticalCore,
            extent = extent,
            alpha = bodyAlpha,
            converge = converge,
            cableLagY = cableLagY,
            cableSwayX = cableSwayX,
        )
    }

    if (morphState != null) {
        if (morphState.particleAlpha > 0.004f) {
            drawMorphParticles(
                centre = centre,
                opticalCore = opticalCore,
                extent = extent,
                progress = morphState.particleProgress,
                alpha = morphState.particleAlpha * alpha,
            )
        }
        if (morphState.ringReveal > 0.004f || morphState.starReach > 0.004f) {
            drawLightCrossMorph(
                intensity = morphState.starIntensity * alpha,
                reach = morphState.starReach,
                ringReveal = morphState.ringReveal,
                centre = centre,
                extent = extent,
            )
        }
        if (morphState.coreFlash > 0.004f) {
            val flashR = extent * (0.14f + 0.28f * morphState.coreFlash)
            drawCircle(
                brush = Brush.radialGradient(
                    0f to Color.White.copy(alpha = (0.95f * morphState.coreFlash * alpha).coerceAtMost(1f)),
                    0.35f to Color(0xFFDDE6F5).copy(alpha = (0.55f * morphState.coreFlash * alpha).coerceAtMost(1f)),
                    1f to Color.Transparent,
                    center = opticalCore,
                    radius = flashR,
                ),
                radius = flashR,
                center = opticalCore,
                blendMode = BlendMode.Plus,
            )
        }
    }
}

private fun DrawScope.drawHeadphonesBody(
    centre: Offset,
    opticalCore: Offset,
    extent: Float,
    alpha: Float,
    converge: Float,
    cableLagY: Float,
    cableSwayX: Float,
) {
    val cx = centre.x
    val cy = centre.y
    val s = extent

    // Converging coordinates: earcups glide inward and shrink onto LightCross's exact ring radius (0.1292 * s)
    val cupXOffset = UnpackPhysics.lerp(0.305f * s, 0f, converge)
    val cupY = UnpackPhysics.lerp(cy + 0.075f * s, opticalCore.y, converge)
    val cupRx = UnpackPhysics.lerp(0.105f * s, 0.1292f * s, converge)
    val cupRy = UnpackPhysics.lerp(0.148f * s, 0.1292f * s, converge)
    val cupTilt = UnpackPhysics.lerp(9f, 0f, converge)

    val leftCupCenter = Offset(cx - cupXOffset, cupY)
    val rightCupCenter = Offset(cx + cupXOffset, cupY)

    // 1. Wired audio cable + 3.5mm TRS stereo jack (drawn behind earcups, curling naturally)
    drawWiredCable(
        leftCupCenter = leftCupCenter,
        opticalCore = opticalCore,
        extent = s,
        cupRy = cupRy,
        converge = converge,
        cableLagY = cableLagY,
        cableSwayX = cableSwayX,
        alpha = alpha,
    )

    // 2. Sculpted brushed-silver headband arch & leather cushion pad
    val bandWidth = UnpackPhysics.lerp(0.68f * s, 0.18f * s, converge)
    val bandTopY = UnpackPhysics.lerp(cy - 0.37f * s, opticalCore.y - 0.09f * s, converge)
    val bandLeft = Offset(cx - bandWidth * 0.5f, UnpackPhysics.lerp(cy - 0.07f * s, opticalCore.y, converge))
    val bandRight = Offset(cx + bandWidth * 0.5f, UnpackPhysics.lerp(cy - 0.07f * s, opticalCore.y, converge))

    val bandPath = Path().apply {
        moveTo(bandLeft.x, bandLeft.y)
        cubicTo(
            bandLeft.x, bandTopY,
            bandRight.x, bandTopY,
            bandRight.x, bandRight.y,
        )
    }

    // Inner cushioned leather pad under crown
    if (converge < 0.85f) {
        val padAlpha = alpha * (1f - converge / 0.85f)
        val padPath = Path().apply {
            moveTo(cx - bandWidth * 0.34f, UnpackPhysics.lerp(cy - 0.255f * s, opticalCore.y, converge))
            cubicTo(
                cx - bandWidth * 0.18f, bandTopY + 0.036f * s,
                cx + bandWidth * 0.18f, bandTopY + 0.036f * s,
                cx + bandWidth * 0.34f, UnpackPhysics.lerp(cy - 0.255f * s, opticalCore.y, converge),
            )
        }
        drawPath(
            path = padPath,
            brush = Brush.verticalGradient(
                listOf(Color(0xFF1F232C), Color(0xFF0B0C0F)),
                startY = bandTopY,
                endY = bandTopY + 0.09f * s,
            ),
            alpha = padAlpha,
            style = Stroke(width = (0.048f * s).coerceAtLeast(3.dp.toPx()), cap = StrokeCap.Round),
        )
    }

    // Outer metallic brushed-silver spring-steel headband
    drawPath(
        path = bandPath,
        brush = Brush.linearGradient(
            listOf(Color(0xFF565C67), Color(0xFFCED5DF), Color(0xFFFFFFFF), Color(0xFFA7AFBC), Color(0xFF4B515C)),
            start = bandLeft,
            end = bandRight,
        ),
        alpha = alpha,
        style = Stroke(
            width = UnpackPhysics.lerp(0.046f * s, 0.016f * s, converge).coerceAtLeast(2.dp.toPx()),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        ),
    )

    // Thin top specular highlight along the metal crown
    drawPath(
        path = bandPath,
        brush = Brush.horizontalGradient(
            listOf(Color.Transparent, Color.White.copy(alpha = 0.72f), Color.Transparent),
            startX = bandLeft.x,
            endX = bandRight.x,
        ),
        alpha = alpha,
        style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round),
    )

    // 3. Brushed silver telescoping stems & Y-yoke gimbals connecting band to cups
    if (converge < 0.78f) {
        val stemAlpha = alpha * (1f - converge / 0.78f)
        drawYokeArm(bandLeft, leftCupCenter, cupRx, isLeft = true, extent = s, alpha = stemAlpha)
        drawYokeArm(bandRight, rightCupCenter, cupRx, isLeft = false, extent = s, alpha = stemAlpha)
    }

    // 4. Left & right earcups (plush matte black cushions + obsidian/silver housing + engraved star)
    drawEarcup(
        center = leftCupCenter,
        rx = cupRx,
        ry = cupRy,
        tiltDeg = cupTilt,
        isLeft = true,
        converge = converge,
        alpha = alpha,
    )
    drawEarcup(
        center = rightCupCenter,
        rx = cupRx,
        ry = cupRy,
        tiltDeg = -cupTilt,
        isLeft = false,
        converge = converge,
        alpha = alpha,
    )
}

private fun DrawScope.drawYokeArm(
    bandEnd: Offset,
    cupCenter: Offset,
    cupRx: Float,
    isLeft: Boolean,
    extent: Float,
    alpha: Float,
) {
    val sign = if (isLeft) -1f else 1f
    val shoulder = Offset(bandEnd.x + sign * 0.015f * extent, (bandEnd.y + cupCenter.y) * 0.5f)
    val outerAttach = Offset(cupCenter.x + sign * (cupRx * 0.85f), cupCenter.y)

    val arm = Path().apply {
        moveTo(bandEnd.x, bandEnd.y)
        lineTo(shoulder.x, shoulder.y)
        quadraticTo(outerAttach.x + sign * 0.03f * extent, cupCenter.y - 0.05f * extent, outerAttach.x, outerAttach.y)
    }
    drawPath(
        path = arm,
        brush = Brush.verticalGradient(
            listOf(Color(0xFF9EA6B4), Color(0xFFE7ECF4), Color(0xFF5D636F)),
            startY = bandEnd.y,
            endY = outerAttach.y,
        ),
        alpha = alpha,
        style = Stroke(width = (0.024f * extent).coerceAtLeast(2.dp.toPx()), cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

private fun DrawScope.drawEarcup(
    center: Offset,
    rx: Float,
    ry: Float,
    tiltDeg: Float,
    isLeft: Boolean,
    converge: Float,
    alpha: Float,
) {
    val dir = if (isLeft) 1f else -1f
    rotate(degrees = tiltDeg, pivot = center) {
        // Plush inward-facing lambskin ear cushion
        if (converge < 0.72f) {
            val padAlpha = alpha * (1f - converge / 0.72f)
            val cushionCenter = Offset(center.x + dir * rx * 0.28f, center.y)
            val cushionRect = Rect(
                cushionCenter.x - rx * 0.74f,
                cushionCenter.y - ry * 0.96f,
                cushionCenter.x + rx * 0.74f,
                cushionCenter.y + ry * 0.96f,
            )
            drawRoundRect(
                brush = Brush.linearGradient(
                    listOf(Color(0xFF232730), Color(0xFF0E1014), Color(0xFF07080B)),
                    start = cushionRect.topLeft,
                    end = cushionRect.bottomRight,
                ),
                topLeft = cushionRect.topLeft,
                size = cushionRect.size,
                cornerRadius = CornerRadius(rx * 0.74f, ry * 0.74f),
                alpha = padAlpha,
            )
            // Cushion sheen crease
            drawRoundRect(
                color = Color.White.copy(alpha = 0.08f * padAlpha),
                topLeft = cushionRect.topLeft,
                size = cushionRect.size,
                cornerRadius = CornerRadius(rx * 0.74f, ry * 0.74f),
                style = Stroke(width = 1.dp.toPx()),
            )
        }

        // Outer anodized obsidian & brushed-silver housing dome
        val shellCenter = Offset(center.x - dir * rx * 0.14f * (1f - converge), center.y)
        val shellRect = Rect(
            shellCenter.x - rx,
            shellCenter.y - ry,
            shellCenter.x + rx,
            shellCenter.y + ry,
        )
        val shellAlpha = alpha * (1f - 0.65f * converge)
        if (shellAlpha > 0.01f) {
            drawRoundRect(
                brush = Brush.radialGradient(
                    0f to Color(0xFF333844),
                    0.58f to Color(0xFF171920),
                    1f to Color(0xFF0A0B0F),
                    center = Offset(shellCenter.x - rx * 0.25f, shellCenter.y - ry * 0.25f),
                    radius = maxOf(rx, ry) * 1.4f,
                ),
                topLeft = shellRect.topLeft,
                size = shellRect.size,
                cornerRadius = CornerRadius(rx, ry),
                alpha = shellAlpha,
            )
        }

        // Machined brushed-silver chamfer ring (morphs smoothly into LightCross concentric rings!)
        val ringColorShift = converge
        val rimBrush = Brush.linearGradient(
            listOf(
                Color(0xFF7B828E).copy(alpha = alpha),
                Color(0xFFF3F6FA).copy(alpha = alpha),
                Color(0xFF686F7A).copy(alpha = alpha),
                Color(0xFFDCE2EC).copy(alpha = alpha),
            ),
            start = shellRect.topLeft,
            end = shellRect.bottomRight,
        )
        drawRoundRect(
            brush = rimBrush,
            topLeft = shellRect.topLeft,
            size = shellRect.size,
            cornerRadius = CornerRadius(rx, ry),
            style = Stroke(width = UnpackPhysics.lerp(2.4.dp.toPx(), 1.8.dp.toPx(), ringColorShift)),
        )

        // Delicate 4-point silver Melodrift sparkle etched on the outer earcup face
        val etchAlpha = alpha * (1f - converge * 0.85f) * 0.65f
        if (etchAlpha > 0.02f) {
            val emblemR = minOf(rx, ry) * 0.38f
            val glint = Path().apply {
                moveTo(shellCenter.x, shellCenter.y - emblemR)
                lineTo(shellCenter.x + emblemR * 0.16f, shellCenter.y - emblemR * 0.16f)
                lineTo(shellCenter.x + emblemR, shellCenter.y)
                lineTo(shellCenter.x + emblemR * 0.16f, shellCenter.y + emblemR * 0.16f)
                lineTo(shellCenter.x, shellCenter.y + emblemR)
                lineTo(shellCenter.x - emblemR * 0.16f, shellCenter.y + emblemR * 0.16f)
                lineTo(shellCenter.x - emblemR, shellCenter.y)
                lineTo(shellCenter.x - emblemR * 0.16f, shellCenter.y - emblemR * 0.16f)
                close()
            }
            drawPath(glint, color = Color(0xFFDCE2EC).copy(alpha = etchAlpha))
        }
    }
}

private fun DrawScope.drawWiredCable(
    leftCupCenter: Offset,
    opticalCore: Offset,
    extent: Float,
    cupRy: Float,
    converge: Float,
    cableLagY: Float,
    cableSwayX: Float,
    alpha: Float,
) {
    val start = Offset(
        leftCupCenter.x + 0.01f * extent * (1f - converge),
        leftCupCenter.y + cupRy * 0.92f * (1f - converge),
    )
    val lagPx = cableLagY * extent * 0.42f * (1f - converge)
    val swayPx = cableSwayX * extent * 0.45f * (1f - converge)

    val end = Offset(
        UnpackPhysics.lerp(leftCupCenter.x + 0.48f * extent + swayPx, opticalCore.x, converge),
        UnpackPhysics.lerp(leftCupCenter.y + 0.25f * extent + lagPx, opticalCore.y, converge),
    )
    val c1 = Offset(
        UnpackPhysics.lerp(start.x - 0.03f * extent + swayPx * 0.35f, opticalCore.x, converge),
        UnpackPhysics.lerp(start.y + 0.22f * extent + lagPx * 0.45f, opticalCore.y + 0.26f * extent * (1f - converge), converge),
    )
    val c2 = Offset(
        UnpackPhysics.lerp(leftCupCenter.x + 0.24f * extent + swayPx * 0.8f, opticalCore.x, converge),
        UnpackPhysics.lerp(leftCupCenter.y + 0.40f * extent + lagPx * 0.9f, opticalCore.y + 0.16f * extent * (1f - converge), converge),
    )

    val cablePath = Path().apply {
        moveTo(start.x, start.y)
        cubicTo(c1.x, c1.y, c2.x, c2.y, end.x, end.y)
    }

    // Strain relief silver collar at earcup socket
    if (converge < 0.72f) {
        val collarAlpha = alpha * (1f - converge / 0.72f)
        drawRoundRect(
            brush = Brush.horizontalGradient(listOf(Color(0xFF7B828E), Color(0xFFE5EAF2), Color(0xFF565C67))),
            topLeft = Offset(start.x - 3.dp.toPx(), start.y - 2.dp.toPx()),
            size = Size(6.dp.toPx(), 10.dp.toPx()),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            alpha = collarAlpha,
        )
    }

    // Dark matte cable sheath + bright silver highlight spine so wire pops against pure black
    val wireWidth = UnpackPhysics.lerp(4.0.dp.toPx(), 1.8.dp.toPx(), converge)
    drawPath(
        path = cablePath,
        color = Color(0xFF282C35).copy(alpha = alpha * (1f - 0.6f * converge)),
        style = Stroke(width = wireWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    drawPath(
        path = cablePath,
        brush = Brush.linearGradient(
            listOf(Color(0xFF8A92A0), Color(0xFFE7ECF4), Color(0xFF9BA3B2)),
            start = start,
            end = end,
        ),
        alpha = alpha * (0.78f + 0.22f * converge),
        style = Stroke(width = UnpackPhysics.lerp(1.5.dp.toPx(), 2.2.dp.toPx(), converge), cap = StrokeCap.Round),
    )

    // Machined brushed-silver 3.5mm TRS stereo audio jack at cable tip
    val jackFade = alpha * (1f - UnpackPhysics.smoothstep(0.45f, 0.85f, converge))
    if (jackFade > 0.02f) {
        val tangentAngleRad = atan2((end.y - c2.y).toDouble(), (end.x - c2.x).toDouble())
        val angleDeg = (tangentAngleRad * 180.0 / PI).toFloat()
        rotate(degrees = angleDeg, pivot = end) {
            // Barrel grip
            val barrelL = 13.5.dp.toPx()
            val barrelH = 5.4.dp.toPx()
            drawRoundRect(
                brush = Brush.verticalGradient(listOf(Color(0xFF6B727E), Color(0xFFF3F6FA), Color(0xFF4F5560))),
                topLeft = Offset(end.x, end.y - barrelH * 0.5f),
                size = Size(barrelL, barrelH),
                cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx()),
                alpha = jackFade,
            )
            // Collar shoulder
            drawRect(
                color = Color(0xFF8A92A0),
                topLeft = Offset(end.x + barrelL, end.y - 2.0.dp.toPx()),
                size = Size(2.4.dp.toPx(), 4.0.dp.toPx()),
                alpha = jackFade,
            )
            // Stepped 3.5mm chrome/warm-silver TRS pin with twin insulator rings
            val pinStart = end.x + barrelL + 2.4.dp.toPx()
            val pinLen = 10.5.dp.toPx()
            val pinH = 2.4.dp.toPx()
            drawRoundRect(
                brush = Brush.verticalGradient(listOf(Color(0xFFDDE2EB), Color(0xFFFFFFFF), Color(0xFF9EA6B4))),
                topLeft = Offset(pinStart, end.y - pinH * 0.5f),
                size = Size(pinLen, pinH),
                cornerRadius = CornerRadius(1.2.dp.toPx(), 1.2.dp.toPx()),
                alpha = jackFade,
            )
            // Twin black TRS insulator bands
            drawRect(
                color = Color(0xFF0A0B0E),
                topLeft = Offset(pinStart + pinLen * 0.34f, end.y - pinH * 0.5f),
                size = Size(1.3.dp.toPx(), pinH),
                alpha = jackFade,
            )
            drawRect(
                color = Color(0xFF0A0B0E),
                topLeft = Offset(pinStart + pinLen * 0.68f, end.y - pinH * 0.5f),
                size = Size(1.3.dp.toPx(), pinH),
                alpha = jackFade,
            )
        }
    }
}

private fun DrawScope.drawMorphParticles(
    centre: Offset,
    opticalCore: Offset,
    extent: Float,
    progress: Float,
    alpha: Float,
) {
    if (alpha <= 0.005f) return
    val p = progress.coerceIn(0f, 1f)
    val count = 40
    for (i in 0 until count) {
        val seed1 = ((i * 73 + 19) % 100) / 100f
        val seed2 = ((i * 41 + 7) % 100) / 100f
        val axisAngle = (i % 8) * (PI / 4.0).toFloat()
        val startAngle = seed1 * (2f * PI.toFloat())
        val startR = extent * (0.14f + 0.24f * seed2)
        val startPt = Offset(
            centre.x + cos(startAngle) * startR,
            centre.y + sin(startAngle) * startR * 0.85f,
        )
        val burstMaxR = if (i % 8 == 6) extent * 0.48f else extent * (0.28f + 0.14f * seed2)
        val burstPt = Offset(
            opticalCore.x + cos(axisAngle) * burstMaxR,
            opticalCore.y + sin(axisAngle) * burstMaxR,
        )
        val pos = if (p < 0.40f) {
            val u = UnpackPhysics.smoothstep(0f, 0.40f, p)
            val swirlAngle = startAngle + u * 0.7f
            val r = UnpackPhysics.lerp(startR, extent * 0.03f, u)
            Offset(
                UnpackPhysics.lerp(startPt.x, opticalCore.x, u) + cos(swirlAngle) * r * (1f - u) * 0.35f,
                UnpackPhysics.lerp(startPt.y, opticalCore.y, u) + sin(swirlAngle) * r * (1f - u) * 0.35f,
            )
        } else {
            val u = UnpackPhysics.smoothstep(0.40f, 1f, p)
            Offset(
                UnpackPhysics.lerp(opticalCore.x, burstPt.x, u),
                UnpackPhysics.lerp(opticalCore.y, burstPt.y, u),
            )
        }
        val radius = (1.1f + 1.9f * seed1).dp.toPx() * (1f - 0.5f * p)
        drawCircle(
            color = Color(0xFFEAEFF7).copy(alpha = alpha * (0.45f + 0.55f * seed2)),
            radius = radius,
            center = pos,
            blendMode = BlendMode.Plus,
        )
    }
}
