package app.aether.ui.lyrics.kinetic

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Renders one inline vector [symbol] beside a kinetic lyric word in a poster/editorial weight.
 * Keeping every icon in pure [DrawScope] vectors ensures consistent shapes across Android OEMs
 * and zero bundled asset overhead.
 */
@Composable
fun KineticSymbolBadge(
    symbol: KineticSymbol,
    tint: Color,
    secondaryTint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        drawKineticSymbol(symbol, tint, secondaryTint)
    }
}

internal fun DrawScope.drawKineticSymbol(
    symbol: KineticSymbol,
    tint: Color,
    secondaryTint: Color,
) {
    val w = size.width
    val h = size.height
    val u = minOf(w, h) / 24f
    val ox = (w - 24f * u) / 2f
    val oy = (h - 24f * u) / 2f

    translate(ox, oy) {
        when (symbol) {
            KineticSymbol.Heart -> drawHeartPath(u, secondaryTint)
            KineticSymbol.BrokenHeart -> drawBrokenHeart(u, secondaryTint, tint)
            KineticSymbol.Sparkles -> drawSparkles(u, tint)
            KineticSymbol.Eye -> drawEye(u, tint, secondaryTint)
            KineticSymbol.Hundred -> drawHundred(u, secondaryTint)
            KineticSymbol.Shirt -> drawShirt(u, tint, secondaryTint)
            KineticSymbol.Truck -> drawTruck(u, tint, secondaryTint)
            KineticSymbol.Chain -> drawChain(u, tint)
            KineticSymbol.Block -> drawBlock(u, secondaryTint)
            KineticSymbol.Rose -> drawRosePetal(u, secondaryTint)
            KineticSymbol.Diamond -> drawDiamond(u, tint, secondaryTint)
            KineticSymbol.Person -> drawPerson(u, tint)
            KineticSymbol.Crown -> drawCrown(u, tint)
            KineticSymbol.Fire -> drawFire(u, secondaryTint, tint)
            KineticSymbol.Moon -> drawMoon(u, tint)
            KineticSymbol.Sun -> drawSun(u, tint)
            KineticSymbol.Bolt -> drawBolt(u, tint)
            KineticSymbol.Clock -> drawClock(u, tint)
            KineticSymbol.Cash -> drawCash(u, tint, secondaryTint)
            KineticSymbol.Music -> drawMusic(u, tint)
        }
    }
}

private fun DrawScope.drawHeartPath(u: Float, color: Color) {
    val p = Path().apply {
        moveTo(12f * u, 20.5f * u)
        cubicTo(4.2f * u, 15.2f * u, 2.2f * u, 10.6f * u, 2.4f * u, 7.6f * u)
        cubicTo(2.6f * u, 4.4f * u, 5.2f * u, 2.8f * u, 7.9f * u, 3.0f * u)
        cubicTo(9.8f * u, 3.1f * u, 11.2f * u, 4.3f * u, 12f * u, 5.8f * u)
        cubicTo(12.8f * u, 4.3f * u, 14.2f * u, 3.1f * u, 16.1f * u, 3.0f * u)
        cubicTo(18.8f * u, 2.8f * u, 21.4f * u, 4.4f * u, 21.6f * u, 7.6f * u)
        cubicTo(21.8f * u, 10.6f * u, 19.8f * u, 15.2f * u, 12f * u, 20.5f * u)
        close()
    }
    drawPath(p, color)
}

private fun DrawScope.drawBrokenHeart(u: Float, color: Color, crack: Color) {
    drawHeartPath(u, color)
    val zigzag = Path().apply {
        moveTo(12.2f * u, 5.4f * u)
        lineTo(10.1f * u, 9.6f * u)
        lineTo(13.6f * u, 12.6f * u)
        lineTo(10.8f * u, 16.6f * u)
        lineTo(12.4f * u, 20.2f * u)
    }
    drawPath(zigzag, crack.copy(alpha = 0.85f), style = Stroke(width = 1.8f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private fun DrawScope.drawSparkles(u: Float, color: Color) {
    fun fourPoint(cx: Float, cy: Float, rOuter: Float, rInner: Float) {
        val p = Path()
        for (i in 0 until 8) {
            val angle = i * PI / 4.0 - PI / 2.0
            val r = if (i % 2 == 0) rOuter else rInner
            val x = cx + (cos(angle) * r).toFloat()
            val y = cy + (sin(angle) * r).toFloat()
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
        drawPath(p, color)
    }
    fourPoint(9.2f * u, 11.2f * u, 7.4f * u, 2.1f * u)
    fourPoint(18.5f * u, 6.0f * u, 3.6f * u, 1.0f * u)
    fourPoint(17.8f * u, 17.5f * u, 3.0f * u, 0.9f * u)
}

private fun DrawScope.drawEye(u: Float, rim: Color, iris: Color) {
    val outline = Path().apply {
        moveTo(1.8f * u, 12f * u)
        cubicTo(5.6f * u, 5.2f * u, 18.4f * u, 5.2f * u, 22.2f * u, 12f * u)
        cubicTo(18.4f * u, 18.8f * u, 5.6f * u, 18.8f * u, 1.8f * u, 12f * u)
        close()
    }
    drawPath(outline, rim)
    drawCircle(Color(0xFF14110E), radius = 3.8f * u, center = Offset(12f * u, 12f * u))
    drawCircle(iris.copy(alpha = 0.9f), radius = 1.4f * u, center = Offset(13.1f * u, 10.9f * u))
}

private fun DrawScope.drawHundred(u: Float, accent: Color) {
    val s = Stroke(width = 2.2f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
    rotate(-8f, pivot = Offset(12f * u, 11f * u)) {
        // Numeral 1
        drawLine(accent, Offset(4.5f * u, 5.8f * u), Offset(4.5f * u, 14.4f * u), strokeWidth = 2.3f * u, cap = StrokeCap.Round)
        drawLine(accent, Offset(3.1f * u, 7.2f * u), Offset(4.5f * u, 5.8f * u), strokeWidth = 2.1f * u, cap = StrokeCap.Round)
        // First 0
        drawOval(accent, topLeft = Offset(7.4f * u, 5.8f * u), size = Size(5.0f * u, 8.6f * u), style = s)
        // Second 0
        drawOval(accent, topLeft = Offset(14.5f * u, 5.8f * u), size = Size(5.0f * u, 8.6f * u), style = s)
        // Double score underline
        drawLine(accent, Offset(3.6f * u, 17.2f * u), Offset(19.8f * u, 16.5f * u), strokeWidth = 2.0f * u, cap = StrokeCap.Round)
        drawLine(accent, Offset(5.2f * u, 19.9f * u), Offset(18.8f * u, 19.3f * u), strokeWidth = 1.9f * u, cap = StrokeCap.Round)
    }
}

private fun DrawScope.drawShirt(u: Float, fill: Color, detail: Color) {
    val p = Path().apply {
        moveTo(7.4f * u, 4.2f * u)
        quadraticTo(12f * u, 7.0f * u, 16.6f * u, 4.2f * u)
        lineTo(21.4f * u, 8.4f * u)
        lineTo(19.0f * u, 12.0f * u)
        lineTo(16.8f * u, 10.5f * u)
        lineTo(16.8f * u, 20.0f * u)
        lineTo(7.2f * u, 20.0f * u)
        lineTo(7.2f * u, 10.5f * u)
        lineTo(5.0f * u, 12.0f * u)
        lineTo(2.6f * u, 8.4f * u)
        close()
    }
    drawPath(p, fill)
    drawLine(detail.copy(alpha = 0.65f), Offset(9.4f * u, 11.4f * u), Offset(14.6f * u, 11.4f * u), strokeWidth = 1.4f * u, cap = StrokeCap.Round)
}

private fun DrawScope.drawTruck(u: Float, body: Color, accent: Color) {
    drawRoundRect(body, Offset(2.2f * u, 6.2f * u), Size(12.2f * u, 9.6f * u), CornerRadius(1.4f * u))
    val cab = Path().apply {
        moveTo(14.8f * u, 8.2f * u)
        lineTo(19.0f * u, 8.2f * u)
        lineTo(21.6f * u, 12.0f * u)
        lineTo(21.6f * u, 15.8f * u)
        lineTo(14.8f * u, 15.8f * u)
        close()
    }
    drawPath(cab, accent)
    drawCircle(Color(0xFF14110E), 2.5f * u, Offset(6.8f * u, 16.6f * u))
    drawCircle(body, 1.3f * u, Offset(6.8f * u, 16.6f * u))
    drawCircle(Color(0xFF14110E), 2.5f * u, Offset(17.8f * u, 16.6f * u))
    drawCircle(body, 1.3f * u, Offset(17.8f * u, 16.6f * u))
}

private fun DrawScope.drawChain(u: Float, tint: Color) {
    val s = Stroke(width = 2.4f * u, cap = StrokeCap.Round)
    rotate(-45f, pivot = Offset(12f * u, 12f * u)) {
        drawRoundRect(tint, Offset(4.2f * u, 8.6f * u), Size(8.4f * u, 6.8f * u), CornerRadius(3.4f * u), style = s)
        drawRoundRect(tint, Offset(11.4f * u, 8.6f * u), Size(8.4f * u, 6.8f * u), CornerRadius(3.4f * u), style = s)
    }
}

private fun DrawScope.drawBlock(u: Float, accent: Color) {
    val s = Stroke(width = 2.5f * u, cap = StrokeCap.Round)
    drawCircle(accent, radius = 8.8f * u, center = Offset(12f * u, 12f * u), style = s)
    drawLine(accent, Offset(6.0f * u, 6.0f * u), Offset(18.0f * u, 18.0f * u), strokeWidth = 2.5f * u, cap = StrokeCap.Round)
}

private fun DrawScope.drawRosePetal(u: Float, accent: Color) {
    // Wind-swept petal silhouette with inner vein stroke matching editorial poster flora.
    val petal = Path().apply {
        moveTo(3.2f * u, 9.0f * u)
        cubicTo(9.0f * u, 3.6f * u, 18.2f * u, 4.4f * u, 21.0f * u, 12.0f * u)
        cubicTo(19.2f * u, 18.8f * u, 11.2f * u, 20.6f * u, 5.4f * u, 16.0f * u)
        cubicTo(3.8f * u, 14.6f * u, 2.6f * u, 11.4f * u, 3.2f * u, 9.0f * u)
        close()
    }
    drawPath(petal, accent)
    val vein = Path().apply {
        moveTo(5.6f * u, 11.8f * u)
        quadraticTo(11.6f * u, 9.8f * u, 17.6f * u, 12.6f * u)
    }
    drawPath(vein, Color(0xFF1A0F08).copy(alpha = 0.55f), style = Stroke(width = 1.5f * u, cap = StrokeCap.Round))
}

private fun DrawScope.drawDiamond(u: Float, fill: Color, highlight: Color) {
    val p = Path().apply {
        moveTo(6.4f * u, 4.2f * u)
        lineTo(17.6f * u, 4.2f * u)
        lineTo(21.8f * u, 9.6f * u)
        lineTo(12f * u, 20.6f * u)
        lineTo(2.2f * u, 9.6f * u)
        close()
    }
    drawPath(p, fill)
    val facet = Path().apply {
        moveTo(2.4f * u, 9.6f * u)
        lineTo(21.6f * u, 9.6f * u)
        moveTo(8.0f * u, 4.2f * u)
        lineTo(12.0f * u, 20.2f * u)
        lineTo(16.0f * u, 4.2f * u)
    }
    drawPath(facet, highlight.copy(alpha = 0.7f), style = Stroke(width = 1.3f * u, cap = StrokeCap.Round))
}

private fun DrawScope.drawPerson(u: Float, fill: Color) {
    drawCircle(fill, radius = 4.0f * u, center = Offset(12f * u, 7.6f * u))
    val shoulders = Path().apply {
        moveTo(4.2f * u, 20.2f * u)
        cubicTo(4.5f * u, 14.4f * u, 8.0f * u, 13.0f * u, 12f * u, 13.0f * u)
        cubicTo(16.0f * u, 13.0f * u, 19.5f * u, 14.4f * u, 19.8f * u, 20.2f * u)
        close()
    }
    drawPath(shoulders, fill)
}

private fun DrawScope.drawCrown(u: Float, fill: Color) {
    val p = Path().apply {
        moveTo(3.2f * u, 17.8f * u)
        lineTo(2.4f * u, 7.2f * u)
        lineTo(7.8f * u, 11.8f * u)
        lineTo(12.0f * u, 5.2f * u)
        lineTo(16.2f * u, 11.8f * u)
        lineTo(21.6f * u, 7.2f * u)
        lineTo(20.8f * u, 17.8f * u)
        close()
    }
    drawPath(p, fill)
    drawRoundRect(fill, Offset(3.4f * u, 18.8f * u), Size(17.2f * u, 2.0f * u), CornerRadius(1f * u))
}

private fun DrawScope.drawFire(u: Float, outer: Color, core: Color) {
    val p = Path().apply {
        moveTo(12.2f * u, 2.2f * u)
        cubicTo(17.4f * u, 6.8f * u, 20.2f * u, 11.4f * u, 18.8f * u, 16.4f * u)
        cubicTo(17.6f * u, 20.0f * u, 14.8f * u, 21.4f * u, 12.0f * u, 21.4f * u)
        cubicTo(8.4f * u, 21.4f * u, 5.4f * u, 18.8f * u, 5.4f * u, 14.2f * u)
        cubicTo(5.4f * u, 10.6f * u, 7.4f * u, 8.2f * u, 9.2f * u, 6.4f * u)
        cubicTo(9.0f * u, 9.0f * u, 10.8f * u, 10.2f * u, 11.4f * u, 8.4f * u)
        cubicTo(12.0f * u, 6.6f * u, 11.6f * u, 4.4f * u, 12.2f * u, 2.2f * u)
        close()
    }
    drawPath(p, outer)
    drawOval(core, Offset(9.4f * u, 13.0f * u), Size(5.2f * u, 6.4f * u))
}

private fun DrawScope.drawMoon(u: Float, tint: Color) {
    drawArc(
        color = tint,
        startAngle = 35f,
        sweepAngle = 250f,
        useCenter = false,
        topLeft = Offset(4.2f * u, 4.2f * u),
        size = Size(15.6f * u, 15.6f * u),
        style = Stroke(width = 3.2f * u, cap = StrokeCap.Round),
    )
}

private fun DrawScope.drawSun(u: Float, tint: Color) {
    drawCircle(tint, radius = 5.2f * u, center = Offset(12f * u, 12f * u))
    for (i in 0 until 8) {
        val a = i * PI / 4.0
        val p1 = Offset(12f * u + (cos(a) * 7.4f * u).toFloat(), 12f * u + (sin(a) * 7.4f * u).toFloat())
        val p2 = Offset(12f * u + (cos(a) * 10.2f * u).toFloat(), 12f * u + (sin(a) * 10.2f * u).toFloat())
        drawLine(tint, p1, p2, strokeWidth = 1.9f * u, cap = StrokeCap.Round)
    }
}

private fun DrawScope.drawBolt(u: Float, tint: Color) {
    val p = Path().apply {
        moveTo(13.6f * u, 2.4f * u)
        lineTo(5.6f * u, 13.4f * u)
        lineTo(11.4f * u, 13.4f * u)
        lineTo(10.0f * u, 21.6f * u)
        lineTo(18.6f * u, 10.2f * u)
        lineTo(12.6f * u, 10.2f * u)
        close()
    }
    drawPath(p, tint)
}

private fun DrawScope.drawClock(u: Float, tint: Color) {
    drawCircle(tint, radius = 8.8f * u, center = Offset(12f * u, 12f * u), style = Stroke(width = 2.2f * u))
    drawLine(tint, Offset(12f * u, 12f * u), Offset(12f * u, 7.2f * u), strokeWidth = 2.0f * u, cap = StrokeCap.Round)
    drawLine(tint, Offset(12f * u, 12f * u), Offset(15.8f * u, 14.0f * u), strokeWidth = 2.0f * u, cap = StrokeCap.Round)
}

private fun DrawScope.drawCash(u: Float, tint: Color, stripe: Color) {
    drawRoundRect(tint, Offset(2.6f * u, 6.2f * u), Size(18.8f * u, 11.6f * u), CornerRadius(2.0f * u))
    drawCircle(stripe, radius = 3.2f * u, center = Offset(12f * u, 12f * u))
}

private fun DrawScope.drawMusic(u: Float, tint: Color) {
    drawCircle(tint, radius = 3.0f * u, center = Offset(7.4f * u, 17.6f * u))
    drawCircle(tint, radius = 3.0f * u, center = Offset(16.8f * u, 15.8f * u))
    val stem = Path().apply {
        moveTo(9.8f * u, 17.2f * u)
        lineTo(9.8f * u, 5.4f * u)
        lineTo(19.2f * u, 3.8f * u)
        lineTo(19.2f * u, 15.4f * u)
    }
    drawPath(stem, tint, style = Stroke(width = 2.2f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
