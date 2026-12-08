package app.aether.ui.player

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import app.aether.core.designsystem.glass.LocalReduceMotion
import app.aether.ui.placedWhile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

internal data class HalftoneParticle(
    val x: Float,
    val y: Float,
    val radius: Float,
    val colorArgb: Int,
    val delay: Float,
    val seed: Float,
    val driftX: Float,
    val driftY: Float,
)

private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    val t = ((x - edge0) / (edge1 - edge0).coerceAtLeast(1e-5f)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

internal fun halftoneLiveAlpha(progress: Float): Float =
    1f - smoothstep(0.02f, 0.22f, progress.coerceIn(0f, 1f))

internal fun halftoneDotSizeFactor(progress: Float, delay: Float): Float {
    val p = progress.coerceIn(0f, 1f)
    if (p <= 0.001f) return 0f
    val u = ((p - delay) / (1f - 0.45f)).coerceIn(0f, 1f)
    if (u <= 0f || u >= 0.999f) return 0f
    val swell = smoothstep(0f, 0.16f, u)
    val fade = 1f - smoothstep(0.18f, 1f, u)
    return (swell * fade * 1.15f).coerceIn(0f, 1.2f)
}

internal fun halftonePixelStrength(r: Int, g: Int, b: Int, a: Int): Float {
    val alpha = (a.coerceIn(0, 255) / 255f)
    val luma = ((0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 255f)) / 255f
    return (alpha * (0.35f + 0.65f * luma)).coerceIn(0f, 1f)
}

private fun hash01(ix: Int, iy: Int, salt: Int): Float {
    var h = ix * 374761393 + iy * 668265263 + salt * 1442695041
    h = (h xor (h ushr 13)) * 1274126177
    return ((h xor (h ushr 16)) ushr 1).toFloat() / Int.MAX_VALUE.toFloat()
}

/**
 * Samples rendered button chrome into staggered halftone particles on an angled halftone pitch,
 * scaling larger bright dots for icons/rims and fine dots for glass bodies.
 */
internal fun sampleHalftoneParticles(
    pixels: IntArray,
    width: Int,
    height: Int,
    density: Float,
    maxDots: Int = 1800,
): List<HalftoneParticle> {
    if (width <= 0 || height <= 0 || pixels.size < width * height) return emptyList()
    val d = density.coerceAtLeast(1f)
    val minStep = sqrt((width.toFloat() * height.toFloat()) / maxDots.toFloat())
    val step = max(2.0f * d, minStep)
    val safeW = width.toFloat().coerceAtLeast(1f)
    val safeH = height.toFloat().coerceAtLeast(1f)
    val out = ArrayList<HalftoneParticle>(minOf(maxDots, 1024))

    var row = 0
    var y = step * 0.5f
    while (y < height) {
        val py = y.toInt().coerceIn(0, height - 1)
        val xOffset = if (row % 2 == 1) step * 0.5f else 0f
        var x = step * 0.5f + xOffset
        while (x < width) {
            val px = x.toInt().coerceIn(0, width - 1)
            val argb = pixels[py * width + px]
            val a = (argb ushr 24) and 0xFF
            if (a >= 14) {
                val r = (argb ushr 16) and 0xFF
                val g = (argb ushr 8) and 0xFF
                val b = argb and 0xFF
                val strength = halftonePixelStrength(r, g, b, a)
                if (strength >= 0.04f) {
                    val rand1 = hash01(px, py, 1)
                    val rand2 = hash01(px, py, 2)
                    val rand3 = hash01(px, py, 3)
                    val radius = (0.28f + 0.72f * strength) * step * 0.54f
                    val delay = (0.50f * (1f - x / safeW) + 0.28f * (y / safeH) + 0.22f * rand1).coerceIn(0f, 0.45f)
                    val boostA = (a * 1.45f).toInt().coerceIn(a, 255)
                    val tintArgb = (boostA shl 24) or (argb and 0x00FFFFFF)
                    out += HalftoneParticle(
                        x = x,
                        y = y,
                        radius = radius,
                        colorArgb = tintArgb,
                        delay = delay,
                        seed = rand2,
                        driftX = (rand2 - 0.5f) * 34f * d,
                        driftY = -(22f + rand3 * 54f) * d,
                    )
                }
            }
            x += step
        }
        row++
        y += step
    }
    return out
}

/**
 * Wraps UI controls so hiding them snapshots their live pixels into [HalftoneParticle] dots that
 * lift, swirl, and evaporate dot-by-dot, then materialize back into live buttons when shown again.
 */
@Composable
internal fun HalftoneDissolve(
    hidden: Boolean,
    modifier: Modifier = Modifier,
    resetKey: Any? = Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val reduce = LocalReduceMotion.current
    val density = LocalDensity.current.density
    val layer = rememberGraphicsLayer()
    val progress = remember { Animatable(if (hidden) 1f else 0f) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var particles by remember { mutableStateOf<List<HalftoneParticle>?>(null) }

    LaunchedEffect(resetKey) {
        if (hidden) particles = null
    }

    LaunchedEffect(hidden, reduce) {
        if (reduce) {
            particles = null
            progress.animateTo(if (hidden) 1f else 0f, tween(if (hidden) 180 else 220))
            return@LaunchedEffect
        }
        if (hidden) {
            if (particles == null && boxSize.width > 0 && boxSize.height > 0 && progress.value < 0.15f) {
                val sampled = runCatching {
                    val bmp = layer.toImageBitmap().asAndroidBitmap()
                    val soft = if (bmp.config == Bitmap.Config.HARDWARE) {
                        bmp.copy(Bitmap.Config.ARGB_8888, false)
                    } else {
                        bmp
                    }
                    val w = soft.width
                    val h = soft.height
                    val px = IntArray(w * h).also { soft.getPixels(it, 0, w, 0, 0, w, h) }
                    if (soft !== bmp) soft.recycle()
                    withContext(Dispatchers.Default) {
                        sampleHalftoneParticles(px, w, h, density)
                    }
                }.getOrNull()
                if (!sampled.isNullOrEmpty()) particles = sampled
            }
            progress.animateTo(1f, tween(durationMillis = 720, easing = LinearEasing))
        } else {
            progress.animateTo(0f, tween(durationMillis = 620, easing = LinearEasing))
            particles = null
        }
    }

    Box(modifier.onSizeChanged { boxSize = it }) {
        val active = particles
        val keepLive = !hidden || progress.value < 0.24f
        Box(
            Modifier
                .placedWhile { keepLive }
                .graphicsLayer {
                    val p = progress.value
                    alpha = if (reduce || active == null) {
                        1f - p.coerceIn(0f, 1f)
                    } else {
                        halftoneLiveAlpha(p)
                    }
                }
                .drawWithContent {
                    layer.record { this@drawWithContent.drawContent() }
                    drawLayer(layer)
                },
            content = content,
        )
        if (!reduce && active != null) {
            Canvas(
                Modifier
                    .matchParentSize()
                    .placedWhile { val p = progress.value; p > 0.001f && p < 0.999f },
            ) {
                val p = progress.value
                val d = density.coerceAtLeast(1f)
                for (i in active.indices) {
                    val dot = active[i]
                    val r = dot.radius * halftoneDotSizeFactor(p, dot.delay)
                    if (r < 0.35f) continue
                    val u = ((p - dot.delay) / (1f - 0.45f)).coerceIn(0f, 1f)
                    val travel = u * u
                    val swirl = sin(PI.toFloat() * u)
                    val cx = dot.x + dot.driftX * travel + sin(dot.y / (28f * d) + dot.seed * 6.283f + p * 5f) * swirl * 9f * d
                    val cy = dot.y + dot.driftY * travel + (cos(dot.x / (24f * d) + dot.seed * 4.2f + p * 4f) - 0.6f) * swirl * 7f * d
                    val c = Color(dot.colorArgb)
                    if (swirl > 0.08f) {
                        drawCircle(
                            color = c.copy(alpha = c.alpha * 0.24f * swirl),
                            radius = r * 1.65f,
                            center = Offset(cx, cy),
                        )
                    }
                    drawCircle(
                        color = c,
                        radius = r,
                        center = Offset(cx, cy),
                    )
                }
            }
        }
    }
}
