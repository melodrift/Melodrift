package app.aether.ui.player

import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import app.aether.core.designsystem.art.ArtTreatment
import app.aether.core.designsystem.art.DotMorph
import app.aether.core.designsystem.art.DotMorphLayer
import app.aether.core.designsystem.art.Pictures
import app.aether.core.designsystem.glass.LocalReduceMotion
import app.aether.core.designsystem.theme.Motion
import app.aether.core.model.Track
import app.aether.player.Blend
import app.aether.ui.PrintPx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * Automix and song-transition visual state on the cover/canvas:
 * - On Android 14+, drives the hardware-accelerated halftone [DotMorph] particle transition
 *   when [blends] is running (`state.carrying = true`).
 * - Across ALL Android versions (API 29–37) and ALL track endings/changes, adds twinkling
 *   star-glint sparkles and floating color/silver stardust across the poster and Canvas video.
 */
@Stable
internal class CoverMorphState {
    /** How much of the print/film shows: 1 except while the full halftone dots stand in for it. */
    val veil = mutableFloatStateOf(1f)

    /**
     * True while full halftone dots carry the transition, so the print's own slide/wipe stands down.
     */
    var carrying by mutableStateOf(false)
        internal set
}

private fun printShown(t: Float): Float = when {
    t < 0.05f -> 1f - t / 0.05f
    t < 0.94f -> 0f
    else -> ((t - 0.94f) / 0.06f).coerceIn(0f, 1f)
}

private fun dotsShown(t: Float): Float =
    (t / 0.05f).coerceIn(0f, 1f) * (1f - ((t - 0.94f) / 0.06f).coerceIn(0f, 1f))

@Composable
internal fun CoverMorph(
    blends: StateFlow<Blend?>,
    planned: StateFlow<Pair<String, String>?>,
    queue: List<Track>,
    currentId: String,
    treatment: ArtTreatment,
    state: CoverMorphState,
    modifier: Modifier = Modifier,
    sparkleModifier: Modifier = modifier,
) {
    if (LocalReduceMotion.current) return

    val colour = treatment == ArtTreatment.Original
    val context = LocalContext.current
    val songs by rememberUpdatedState(queue)

    var activeBlendProgress by remember { mutableFloatStateOf(0f) }
    var activeBlendRunning by remember { mutableStateOf(false) }

    // Hardware mesh halftone particle morph on Android 14+ when Automix blends two tracks.
    if (Build.VERSION.SDK_INT >= 34) {
        CoverMorph34(
            blends = blends,
            planned = planned,
            queue = queue,
            currentId = currentId,
            colour = colour,
            state = state,
            onProgress = { running, prog ->
                activeBlendRunning = running
                activeBlendProgress = prog
            },
            modifier = modifier,
        )
    } else {
        // Pre-Android 14 phones still follow the live blend clock smoothly for particle sparkles.
        BlendProgressTracker(
            blends = blends,
            onProgress = { running, prog ->
                activeBlendRunning = running
                activeBlendProgress = prog
            },
        )
    }

    // Track song endings & transitions (both natural track changes, skips, and Automix handoffs)
    // to trigger a luminous sparkling star-dust burst across the arriving poster / Canvas.
    val sparkleBurst = remember { Animatable(0f) }
    var burstActive by remember { mutableStateOf(false) }
    var lastTrackId by remember { mutableStateOf(currentId) }
    var sparklePalette by remember { mutableStateOf(MONOCHROME_SPARKLES) }

    LaunchedEffect(currentId, colour) {
        if (!colour) {
            sparklePalette = MONOCHROME_SPARKLES
        } else {
            val url = songs.firstOrNull { it.id.value == currentId }?.artwork?.url(128)
            val bmp = url?.let { runCatching { Pictures.bitmap(context, it, 128) }.getOrNull() }
            sparklePalette = if (bmp != null) {
                withContext(Dispatchers.Default) { sampleSparklePalette(bmp) }
            } else {
                MONOCHROME_SPARKLES
            }
        }

        if (lastTrackId == currentId) return@LaunchedEffect
        lastTrackId = currentId

        burstActive = true
        sparkleBurst.snapTo(0f)
        sparkleBurst.animateTo(1f, tween(durationMillis = SparkleDurationMs, easing = LinearEasing))
        burstActive = false
    }

    // Also render twinkling sparkles continuously throughout active Automix blends (API 29+)
    // and during song-end arrival bursts across both Poster (`printSpot`) and Canvas (`filmFoot`).
    if (activeBlendRunning || burstActive) {
        val seeds = remember { buildSparkleField() }
        val progress = when {
            activeBlendRunning && burstActive -> max(activeBlendProgress, sparkleBurst.value)
            activeBlendRunning -> activeBlendProgress
            else -> sparkleBurst.value
        }
        val envelope = sparkleEnvelope(progress)
        SparkleOverlayCanvas(
            seeds = seeds,
            palette = sparklePalette,
            progress = progress,
            intensity = envelope,
            includeDriftDots = activeBlendRunning && (!state.carrying || Build.VERSION.SDK_INT < 34) || burstActive,
            modifier = sparkleModifier,
        )
    }
}

@Composable
private fun BlendProgressTracker(
    blends: StateFlow<Blend?>,
    onProgress: (Boolean, Float) -> Unit,
) {
    var activeKey by remember { mutableStateOf<Pair<String, String>?>(null) }
    LaunchedEffect(blends) {
        blends.map { b -> b?.let { it.fromId to it.toId } }.distinctUntilChanged().collect { activeKey = it }
    }
    LaunchedEffect(activeKey) {
        val pair = activeKey ?: run {
            onProgress(false, 0f)
            return@LaunchedEffect
        }
        var shown = -1f
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val blend = blends.value
                if (blend != null && blend.fromId == pair.first && blend.toId == pair.second) {
                    val truth = blend.progressAt(now)
                    val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceIn(0f, 0.1f)
                    val ahead = shown + blend.perSecond * dt
                    shown = when {
                        shown < 0f || abs(truth - ahead) > ResyncAt -> truth
                        else -> ahead + (truth - ahead) * (dt / FollowSeconds).coerceAtMost(1f)
                    }.coerceIn(0f, 1f)
                    onProgress(true, shown)
                }
                last = now
            }
        }
    }
}

@RequiresApi(34)
@Composable
private fun CoverMorph34(
    blends: StateFlow<Blend?>,
    planned: StateFlow<Pair<String, String>?>,
    queue: List<Track>,
    currentId: String,
    colour: Boolean,
    state: CoverMorphState,
    onProgress: (Boolean, Float) -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val songs by rememberUpdatedState(queue)
    val current by rememberUpdatedState(currentId)
    var box by remember { mutableStateOf(IntSize.Zero) }
    var pair by remember { mutableStateOf<Pair<String, String>?>(null) }
    var dots by remember { mutableStateOf<DotMorph?>(null) }
    val t = remember { mutableFloatStateOf(0f) }
    val presence = remember { Animatable(1f) }
    val made = remember { mutableStateOf<Made?>(null) }
    val making = remember { Mutex() }

    suspend fun make(from: String, to: String): DotMorph? = making.withLock {
        made.value?.takeIf { it.from == from && it.to == to && it.colour == colour && it.box == box }?.let { return@withLock it.morph }
        val a = songs.firstOrNull { it.id.value == from }?.artwork?.url(PrintPx)
        val b = songs.firstOrNull { it.id.value == to }?.artwork?.url(PrintPx)
        val size = box
        if (size.width <= 0 || size.height <= 0) return@withLock null
        runCatching {
            val first = Pictures.bitmap(context, a, PrintPx) ?: return@runCatching null
            val next = Pictures.bitmap(context, b, PrintPx) ?: return@runCatching null
            withContext(Dispatchers.Default) {
                DotMorph.build(
                    first, next, size.width, size.height,
                    CoverDotDp * density, CoverAngle, CoverContrast, density,
                    colour = colour, sparkle = true,
                )
            }
        }.onFailure { Log.w("AURA", "cover morph unavailable", it) }.getOrNull()
            ?.also { made.value = Made(from, to, colour, size, it) }
    }

    LaunchedEffect(blends) {
        blends.map { b -> b?.let { it.fromId to it.toId } }.distinctUntilChanged().collect { pair = it }
    }
    DisposableEffect(state) {
        onDispose {
            state.carrying = false
            state.veil.floatValue = 1f
            onProgress(false, 0f)
        }
    }

    LaunchedEffect(planned, colour) {
        planned.collect { next ->
            if (next == null || pair != null || next.first != current) return@collect
            snapshotFlow { box }.first { it != IntSize.Zero }
            make(next.first, next.second)
        }
    }

    LaunchedEffect(pair) {
        val (from, to) = pair ?: run {
            if (dots != null && t.floatValue < 0.94f) {
                val hidden = 1f - printShown(t.floatValue)
                presence.animateTo(0f, Motion.fluid(0.35f, 1f)) { state.veil.floatValue = 1f - hidden * value }
            }
            dots = null
            made.value = null
            state.carrying = false
            state.veil.floatValue = 1f
            presence.snapTo(1f)
            onProgress(false, 0f)
            return@LaunchedEffect
        }
        snapshotFlow { box }.first { it != IntSize.Zero }
        songs.firstOrNull { it.id.value == to }?.artwork?.url(PrintPx)?.let { Pictures.prefetch(context, it, PrintPx) }
        val morph = make(from, to)
        val dotMorphReady = morph != null && current == from
        if (dotMorphReady) {
            dots = morph
            state.carrying = true
            presence.snapTo(1f)
        }
        var shown = -1f
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val blend = blends.value
                if (blend != null && blend.fromId == from && blend.toId == to) {
                    val truth = blend.progressAt(now)
                    val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceIn(0f, 0.1f)
                    val ahead = shown + blend.perSecond * dt
                    shown = when {
                        shown < 0f || abs(truth - ahead) > ResyncAt -> truth
                        else -> ahead + (truth - ahead) * (dt / FollowSeconds).coerceAtMost(1f)
                    }.coerceIn(0f, 1f)
                    t.floatValue = shown
                    onProgress(true, shown)
                }
                last = now
                if (dotMorphReady) {
                    state.veil.floatValue = printShown(t.floatValue)
                }
            }
        }
    }

    Box(modifier.onSizeChanged { box = it }) {
        dots?.let { morph ->
            DotMorphLayer(
                morph,
                { t.floatValue },
                Modifier.fillMaxSize().graphicsLayer { alpha = dotsShown(t.floatValue) * presence.value },
            )
        }
    }
}

internal fun sparkleEnvelope(progress: Float): Float =
    sin(PI.toFloat() * progress.coerceIn(0f, 1f)).coerceIn(0f, 1f)

internal data class SparkleParticle(
    val xFrac: Float,
    val yFrac: Float,
    val dxFrac: Float,
    val dyFrac: Float,
    val sizeDp: Float,
    val phase: Float,
    val freq: Float,
    val delay: Float,
    val isStar: Boolean,
    val paletteIdx: Int,
)

@Composable
private fun SparkleOverlayCanvas(
    seeds: List<SparkleParticle>,
    palette: List<Color>,
    progress: Float,
    intensity: Float,
    includeDriftDots: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f || intensity <= 0.005f) return@Canvas
        val pSize = palette.size.coerceAtLeast(1)

        for (p in seeds) {
            val localT = ((progress - p.delay * 0.35f) / (1f - p.delay * 0.35f).coerceAtLeast(0.25f)).coerceIn(0f, 1f)
            if (localT <= 0f || localT >= 1f) continue

            val bell = sin(PI.toFloat() * localT)
            val cx = (p.xFrac + p.dxFrac * localT + 0.015f * sin(progress * 6f + p.phase)) * w
            val cy = (p.yFrac + p.dyFrac * localT - 0.06f * bell) * h
            val tint = palette[p.paletteIdx % pSize]

            if (p.isStar) {
                val twinkle = ((0.5f + 0.5f * sin(progress * p.freq + p.phase)).pow(3.0f) * bell * intensity).coerceIn(0f, 1f)
                if (twinkle > 0.03f) {
                    drawSparkleStar(
                        center = Offset(cx, cy),
                        arm = p.sizeDp * density * (0.65f + 0.85f * twinkle),
                        tint = tint,
                        alpha = twinkle,
                        angleDeg = (progress * 38f + p.phase * 15f),
                    )
                }
            } else if (includeDriftDots) {
                val pulse = 0.45f + 0.55f * (0.5f + 0.5f * sin(progress * (p.freq * 0.7f) + p.phase))
                val a = (bell * pulse * intensity * 0.72f).coerceIn(0f, 1f)
                if (a > 0.02f) {
                    val r = p.sizeDp * density * (0.7f + 0.5f * bell)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(tint.copy(alpha = a), tint.copy(alpha = a * 0.25f), Color.Transparent),
                            center = Offset(cx, cy),
                            radius = r * 2.2f,
                        ),
                        radius = r * 2.2f,
                        center = Offset(cx, cy),
                        blendMode = BlendMode.Plus,
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawSparkleStar(
    center: Offset,
    arm: Float,
    tint: Color,
    alpha: Float,
    angleDeg: Float,
) {
    // Soft halo behind the four-point glint.
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color.White.copy(alpha = 0.65f * alpha), tint.copy(alpha = 0.22f * alpha), Color.Transparent),
            center = center,
            radius = arm * 0.9f,
        ),
        radius = arm * 0.9f,
        center = center,
        blendMode = BlendMode.Plus,
    )
    rotate(angleDeg, center) {
        val vLen = arm
        val hLen = arm * 0.68f
        val coreW = (arm * 0.085f).coerceAtLeast(1.2f)
        drawRect(
            brush = Brush.verticalGradient(
                listOf(Color.Transparent, Color.White.copy(alpha = 0.95f * alpha), Color.Transparent),
                center.y - vLen,
                center.y + vLen,
            ),
            topLeft = Offset(center.x - coreW * 0.5f, center.y - vLen),
            size = Size(coreW, vLen * 2f),
            blendMode = BlendMode.Plus,
        )
        drawRect(
            brush = Brush.horizontalGradient(
                listOf(Color.Transparent, Color.White.copy(alpha = 0.9f * alpha), Color.Transparent),
                center.x - hLen,
                center.x + hLen,
            ),
            topLeft = Offset(center.x - hLen, center.y - coreW * 0.5f),
            size = Size(hLen * 2f, coreW),
            blendMode = BlendMode.Plus,
        )
    }
    drawCircle(
        color = Color.White.copy(alpha = alpha),
        radius = (arm * 0.11f).coerceAtLeast(1.5f),
        center = center,
        blendMode = BlendMode.Plus,
    )
}

internal fun buildSparkleField(): List<SparkleParticle> {
    val stars = 36
    val dots = 78
    val list = ArrayList<SparkleParticle>(stars + dots)
    val phi = 0.61803399f
    for (i in 0 until stars + dots) {
        val isStar = i < stars
        val fi = i.toFloat()
        val u = ((fi * phi) % 1f)
        val v = (((fi * 0.381966f) + 0.13f) % 1f)
        val dx = (((fi * 0.754877f) % 1f) - 0.5f) * 0.14f
        val dy = -0.04f - (((fi * 0.56984f) % 1f) * 0.10f)
        list += SparkleParticle(
            xFrac = 0.06f + u * 0.88f,
            yFrac = 0.08f + v * 0.84f,
            dxFrac = dx,
            dyFrac = dy,
            sizeDp = if (isStar) 6.5f + ((i * 7) % 10) * 1.15f else 1.4f + ((i * 5) % 8) * 0.32f,
            phase = fi * 2.39996f,
            freq = 16f + (i % 7) * 3.5f,
            delay = (i % 9) * 0.075f,
            isStar = isStar,
            paletteIdx = i,
        )
    }
    return list
}

private fun sampleSparklePalette(bitmap: Bitmap): List<Color> {
    val cols = 4
    val rows = 4
    val w = bitmap.width
    val h = bitmap.height
    if (w <= 0 || h <= 0) return MONOCHROME_SPARKLES
    val out = ArrayList<Color>(cols * rows + 2)
    out += Color.White
    for (r in 0 until rows) {
        val y = ((r + 0.5f) / rows * h).toInt().coerceIn(0, h - 1)
        for (c in 0 until cols) {
            val x = ((c + 0.5f) / cols * w).toInt().coerceIn(0, w - 1)
            val argb = bitmap.getPixel(x, y)
            val red = ((argb shr 16) and 0xFF) / 255f
            val green = ((argb shr 8) and 0xFF) / 255f
            val blue = (argb and 0xFF) / 255f
            // Gently brighten toward white so dark album colors still glitter cleanly on OLED black.
            out += Color(
                red = (red * 0.65f + 0.35f).coerceIn(0f, 1f),
                green = (green * 0.65f + 0.35f).coerceIn(0f, 1f),
                blue = (blue * 0.65f + 0.35f).coerceIn(0f, 1f),
                alpha = 1f,
            )
        }
    }
    return out
}

private val MONOCHROME_SPARKLES = listOf(
    Color.White,
    Color(0xFFEAEAEA),
    Color(0xFFCFCFCF),
    Color(0xFFF5F5F5),
)

private class Made(val from: String, val to: String, val colour: Boolean, val box: IntSize, val morph: DotMorph)

private const val ResyncAt = 0.05f
private const val FollowSeconds = 0.35f
private const val SparkleDurationMs = 1550
private const val CoverDotDp = 3.1f
private const val CoverAngle = 0.6f
private const val CoverContrast = 1.15f
