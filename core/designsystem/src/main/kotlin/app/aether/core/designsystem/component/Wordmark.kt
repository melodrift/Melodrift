package app.aether.core.designsystem.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type

private const val STAR_VIEWBOX_SPAN = 888f
private const val STAR_VERTICAL_CENTER_BIAS = 0.095f

private class CompassGrad(
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val stops: Array<Pair<Float, Color>>,
)

private class CompassFacet(
    val pts: FloatArray,
    val grad: CompassGrad? = null,
    val solid: Color? = null,
)

private val RING_GRAD = CompassGrad(
    -128f, -128f, 129f, 129f,
    arrayOf(
        0.0f to Color(0xFF929595),
        0.22f to Color(0xFFE3E4E2),
        0.49f to Color(0xFF868A8B),
        0.73f to Color(0xFFE6E7E5),
        1.0f to Color(0xFF979A9B),
    ),
)

private val NORTH_LIGHT = CompassGrad(-14f, -551f, -14f, -27f, arrayOf(0f to Color(0xFF919595), 0.46f to Color(0xFFEEEFED), 1f to Color(0xFFD4D6D6)))
private val NORTH_SHADE = CompassGrad(15f, -551f, 15f, -27f, arrayOf(0f to Color(0xFF737879), 0.65f to Color(0xFF9C9FA1), 1f to Color(0xFFA5A7A8)))
private val WEST_LIGHT = CompassGrad(-340f, -10f, -28f, -10f, arrayOf(0f to Color(0xFFA5A9AA), 0.57f to Color(0xFFEEEFED), 1f to Color(0xFFBFC2C3)))
private val WEST_SHADE = CompassGrad(-340f, 12f, -28f, 12f, arrayOf(0f to Color(0xFF93989A), 0.72f to Color(0xFF999DA0), 1f to Color(0xFFC5C8C9)))
private val EAST_LIGHT = CompassGrad(29f, -16f, 341f, 1f, arrayOf(0f to Color(0xFFC1C5C6), 0.47f to Color(0xFFF1F1EE), 1f to Color(0xFF929797)))
private val EAST_SHADE = CompassGrad(29f, 12f, 341f, 0f, arrayOf(0f to Color(0xFFA3A8AA), 0.55f to Color(0xFF989D9F), 1f to Color(0xFF969C9D)))
private val SOUTH_LIGHT = CompassGrad(15f, 29f, 0f, 337f, arrayOf(0f to Color(0xFFCBD0D1), 0.5f to Color(0xFFE7E9E7), 1f to Color(0xFF979D9F)))
private val SOUTH_SHADE = CompassGrad(-15f, 29f, 0f, 337f, arrayOf(0f to Color(0xFFA6ABAD), 0.58f to Color(0xFF8C9397), 1f to Color(0xFFA0A5A5)))

private val DIAGONAL_LIGHT = CompassGrad(
    -149f, -149f, 149f, 149f,
    arrayOf(
        0.0f to Color(0xFFB3B7B7),
        0.27f to Color(0xFFE9EBE9),
        0.50f to Color(0xFFFFFFFF),
        0.73f to Color(0xFFE6E8E6),
        1.0f to Color(0xFFAFB5B5),
    ),
)

private val DIAGONAL_SHADE = CompassGrad(
    -148f, -148f, 148f, 148f,
    arrayOf(
        0.0f to Color(0xFF8E9597),
        0.30f to Color(0xFFB9BEC0),
        0.50f to Color(0xFFE5E8E7),
        0.74f to Color(0xFFA8AFB2),
        1.0f to Color(0xFF929A9C),
    ),
)

private val STAR_FACETS = listOf(
    CompassFacet(floatArrayOf(0f, -551f, -19.6f, -72f, -22.8f, -48f, -29.8f, -28f, 0f, -96f), grad = NORTH_LIGHT),
    CompassFacet(floatArrayOf(0f, -551f, 19.6f, -72f, 22.8f, -48f, 29.8f, -28f, 0f, -96f), grad = NORTH_SHADE),
    CompassFacet(floatArrayOf(0f, -551f, -2.6f, -103.5f, -29.8f, -28f, 0f, -92f, 29.8f, -28f, 2.6f, -103.5f), solid = Color(0xFFFAFBF8)),
    CompassFacet(floatArrayOf(-340f, 0f, -66f, -19.2f, -47f, -23f, -28f, -29.8f, -96f, 0f), grad = WEST_LIGHT),
    CompassFacet(floatArrayOf(-340f, 0f, -66f, 19.2f, -47f, 23f, -28f, 29.8f, -96f, 0f), grad = WEST_SHADE),
    CompassFacet(floatArrayOf(-340f, 0f, -98.5f, -2.6f, -28f, -29.8f, -92f, 0f, -28f, 29.8f, -98.5f, 2.6f), solid = Color(0xFFF3F5F2)),
    CompassFacet(floatArrayOf(341f, 0f, 66f, -19.2f, 47f, -23f, 28f, -29.8f, 96f, 0f), grad = EAST_LIGHT),
    CompassFacet(floatArrayOf(341f, 0f, 66f, 19.2f, 47f, 23f, 28f, 29.8f, 96f, 0f), grad = EAST_SHADE),
    CompassFacet(floatArrayOf(341f, 0f, 98.5f, -2.6f, 28f, -29.8f, 92f, 0f, 28f, 29.8f, 98.5f, 2.6f), solid = Color(0xFFF5F6F3)),
    CompassFacet(floatArrayOf(0f, 337f, -19.2f, 66f, -23f, 47f, -29.8f, 28f, 0f, 96f), grad = SOUTH_SHADE),
    CompassFacet(floatArrayOf(0f, 337f, 19.2f, 66f, 23f, 47f, 29.8f, 28f, 0f, 96f), grad = SOUTH_LIGHT),
    CompassFacet(floatArrayOf(0f, 337f, -2.6f, 98.5f, -29.8f, 28f, 0f, 92f, 29.8f, 28f, 2.6f, 98.5f), solid = Color(0xFFF5F6F3)),
    CompassFacet(floatArrayOf(-149f, -149f, 0f, -15f, 0f, 0f), grad = DIAGONAL_LIGHT),
    CompassFacet(floatArrayOf(-149f, -149f, -15f, 0f, 0f, 0f), grad = DIAGONAL_SHADE),
    CompassFacet(floatArrayOf(-149f, -149f, 1f, -1f, -1f, 1f), solid = Color(0xFFF3F5F2)),
    CompassFacet(floatArrayOf(148f, -148f, 0f, -15f, 0f, 0f), grad = DIAGONAL_LIGHT),
    CompassFacet(floatArrayOf(148f, -148f, 15f, 0f, 0f, 0f), grad = DIAGONAL_SHADE),
    CompassFacet(floatArrayOf(148f, -148f, 1f, 1f, -1f, -1f), solid = Color(0xFFF5F6F3)),
    CompassFacet(floatArrayOf(-147f, 147f, -15f, 0f, 0f, 0f), grad = DIAGONAL_SHADE),
    CompassFacet(floatArrayOf(-147f, 147f, 0f, 15f, 0f, 0f), grad = DIAGONAL_LIGHT),
    CompassFacet(floatArrayOf(-147f, 147f, -1f, -1f, 1f, 1f), solid = Color(0xFFF3F5F2)),
    CompassFacet(floatArrayOf(148f, 148f, 0f, 15f, 0f, 0f), grad = DIAGONAL_SHADE),
    CompassFacet(floatArrayOf(148f, 148f, 15f, 0f, 0f, 0f), grad = DIAGONAL_LIGHT),
    CompassFacet(floatArrayOf(148f, 148f, -1f, 1f, 1f, -1f), solid = Color(0xFFF3F5F2)),
    CompassFacet(
        floatArrayOf(0f, -76f, 5.5f, -12f, 12f, -5.5f, 77f, 0f, 12f, 5.5f, 5.5f, 12f, 0f, 77f, -5.5f, 12f, -12f, 5.5f, -76f, 0f, -12f, -5.5f, -5.5f, -12f),
        solid = Color(0xFFFCFDF9),
    ),
)

private fun buildFacetPath(pts: FloatArray, cx: Float, cy: Float, scale: Float): Path = Path().apply {
    moveTo(cx + pts[0] * scale, cy + pts[1] * scale)
    var i = 2
    while (i + 1 < pts.size) {
        lineTo(cx + pts[i] * scale, cy + pts[i + 1] * scale)
        i += 2
    }
    close()
}

private fun CompassGrad.brush(cx: Float, cy: Float, scale: Float): Brush = Brush.linearGradient(
    *stops,
    start = Offset(cx + x1 * scale, cy + y1 * scale),
    end = Offset(cx + x2 * scale, cy + y2 * scale),
)

/**
 * The Melodrift eight-point metallic silver compass star with elongated northern spire, two
 * concentric rings, central four-point sparkle, and soft additive white core glow.
 */
@Composable
fun LightCross(modifier: Modifier = Modifier, size: Dp = 120.dp, intensity: Float = 1f) {
    Canvas(modifier.size(size)) { drawLightCross(intensity) }
}

fun DrawScope.drawLightCross(intensity: Float = 1f, centre: Offset = center, extent: Float = size.minDimension) =
    drawCompassStar(intensity = intensity, centre = centre, extent = extent, reach = 1f, ringReveal = 1f)

/**
 * Draws the Melodrift star mark mid-bloom during an opening transformation: concentric silver rings
 * lock in via [ringReveal] while the eight metallic compass spires extend radially via [reach].
 */
fun DrawScope.drawLightCrossMorph(
    intensity: Float = 1f,
    reach: Float = 1f,
    ringReveal: Float = 1f,
    centre: Offset = center,
    extent: Float = size.minDimension,
) = drawCompassStar(intensity = intensity, centre = centre, extent = extent, reach = reach, ringReveal = ringReveal)

private fun DrawScope.drawCompassStar(
    intensity: Float,
    centre: Offset,
    extent: Float,
    reach: Float,
    ringReveal: Float,
) {
    val glow = intensity.coerceIn(0f, 1.5f)
    val facetAlpha = intensity.coerceIn(0f, 1f)
    val ringAlpha = (facetAlpha * ringReveal.coerceIn(0f, 1f))
    val spireReach = reach.coerceIn(0f, 1.15f)
    if (facetAlpha <= 0.005f || extent <= 1f) return

    val scale = (extent * 0.90f) / STAR_VIEWBOX_SPAN
    val cx = centre.x
    val cy = centre.y + extent * STAR_VERTICAL_CENTER_BIAS
    val opticalCore = Offset(cx, cy)

    val haloR = 218f * scale * (0.45f + 0.55f * spireReach.coerceAtMost(1f))
    drawCircle(
        brush = Brush.radialGradient(
            0.0f to Color.White.copy(alpha = (0.27f * glow).coerceAtMost(0.42f)),
            0.23f to Color.White.copy(alpha = (0.19f * glow).coerceAtMost(0.30f)),
            0.50f to Color.White.copy(alpha = (0.08f * glow).coerceAtMost(0.14f)),
            0.75f to Color.White.copy(alpha = (0.018f * glow).coerceAtMost(0.04f)),
            1.0f to Color.Transparent,
            center = opticalCore,
            radius = haloR,
        ),
        radius = haloR,
        center = opticalCore,
        blendMode = BlendMode.Plus,
    )

    if (ringAlpha > 0.005f) {
        val ringScale = scale * (0.86f + 0.14f * ringReveal.coerceIn(0f, 1f))
        val ringBrush = RING_GRAD.brush(cx, cy, ringScale)
        drawCircle(ringBrush, radius = 127.5f * ringScale, center = opticalCore, alpha = ringAlpha, style = Stroke(width = maxOf(0.9f, 2.5f * ringScale)))
        drawCircle(ringBrush, radius = 112.5f * ringScale, center = opticalCore, alpha = ringAlpha, style = Stroke(width = maxOf(1.0f, 2.8f * ringScale)))
    }

    if (spireReach > 0.02f) {
        val spireScale = scale * spireReach
        val spireFade = ((spireReach - 0.02f) / 0.22f).coerceIn(0f, 1f)
        val alpha = facetAlpha * spireFade
        STAR_FACETS.forEach { facet ->
            val path = buildFacetPath(facet.pts, cx, cy, spireScale)
            facet.grad?.let { grad ->
                drawPath(path, brush = grad.brush(cx, cy, spireScale), alpha = alpha)
            } ?: facet.solid?.let { color ->
                drawPath(path, color = color, alpha = alpha)
            }
        }
    }

    val coreR = 74f * scale
    drawCircle(
        brush = Brush.radialGradient(
            0.0f to Color.White.copy(alpha = glow.coerceAtMost(1f)),
            0.12f to Color.White.copy(alpha = (0.97f * glow).coerceAtMost(1f)),
            0.27f to Color.White.copy(alpha = (0.65f * glow).coerceAtMost(0.85f)),
            0.50f to Color.White.copy(alpha = (0.22f * glow).coerceAtMost(0.36f)),
            0.75f to Color.White.copy(alpha = (0.045f * glow).coerceAtMost(0.09f)),
            1.0f to Color.Transparent,
            center = opticalCore,
            radius = coreR,
        ),
        radius = coreR,
        center = opticalCore,
        blendMode = BlendMode.Plus,
    )
    drawCircle(color = Color.White, radius = maxOf(1f, 8f * scale), center = opticalCore, alpha = facetAlpha)
}

/** Melodrift, signed in the script, beneath the silver compass star mark, with the year below. */
@Composable
fun Wordmark(modifier: Modifier = Modifier, crossSize: Dp = 132.dp, showYear: Boolean = true, aside: String? = "A Music Sanctuary") {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        LightCross(size = crossSize)
        Spacer(Modifier.height(20.dp))
        Txt("Melodrift", Type.Inscription)
        if (aside != null) {
            Spacer(Modifier.height(6.dp))
            Txt(aside, Type.Aside, color = Ink.Grey)
        }
        if (showYear) {
            Spacer(Modifier.height(28.dp))
            Txt("MMXXVI", Type.Label.copy(fontSize = 10.sp), color = Ink.Dim)
        }
    }
}
