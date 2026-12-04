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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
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
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Automix halftone particle dispersion state on Now Playing:
 * - While Automix transitions between songs (timed to Crossfade length), lifts halftone particles
 *   from the bottom of the playing cover/Canvas up, morphs color & trajectory into the incoming
 *   track's artwork, and settles cleanly top-down to complete the next album image.
 * - Uses GPU [DotMorph] programmable meshes on Android 14+ and [DispersionField] Canvas fallback
 *   across Android 10–13 (or shaderless drivers).
 */
@Stable
internal class CoverMorphState {
    /** How much of the print/film shows: 1 except while particles stand in for it. */
    val veil = mutableFloatStateOf(1f)

    /** True while particle dispersion carries the visual transition across the cover/Canvas. */
    var carrying by mutableStateOf(false)
        internal set
}

private fun smoothDissolve(u: Float): Float {
    val s = u.coerceIn(0f, 1f)
    return s * s * (3f - 2f * s)
}

internal fun printShown(t: Float): Float = when {
    t < 0.08f -> 1f - smoothDissolve(t / 0.08f)
    t < 0.92f -> 0f
    else -> smoothDissolve((t - 0.92f) / 0.08f)
}

internal fun dotsShown(t: Float): Float =
    smoothDissolve(t / 0.08f) * (1f - smoothDissolve((t - 0.92f) / 0.08f))

internal data class DispersionDot(
    val ox: Float,
    val oy: Float,
    val gx: Float,
    val gy: Float,
    val rFrom: Float,
    val rTo: Float,
    val delay: Float,
    val seed: Float,
    val fromColor: Color,
    val toColor: Color,
)

internal class DispersionField(val dots: List<DispersionDot>, val unit: Float)

private class MorphPayload(
    val from: String,
    val to: String,
    val colour: Boolean,
    val box: IntSize,
    val gpuMorph: DotMorph?,
    val fallbackField: DispersionField?,
)

@Composable
internal fun CoverMorph(
    blends: StateFlow<Blend?>,
    planned: StateFlow<Pair<String, String>?>,
    queue: List<Track>,
    currentId: String,
    treatment: ArtTreatment,
    state: CoverMorphState,
    modifier: Modifier = Modifier,
) {
    if (LocalReduceMotion.current) return

    val context = LocalContext.current
    val density = LocalDensity.current.density
    val colour = treatment == ArtTreatment.Original
    val songs by rememberUpdatedState(queue)
    val current by rememberUpdatedState(currentId)

    var box by remember { mutableStateOf(IntSize.Zero) }
    var pair by remember { mutableStateOf<Pair<String, String>?>(null) }
    var activePayload by remember { mutableStateOf<MorphPayload?>(null) }
    val t = remember { mutableFloatStateOf(0f) }
    val presence = remember { Animatable(1f) }
    val cached = remember { mutableStateOf<MorphPayload?>(null) }
    val artChoices = remember { HashMap<String, List<Pair<String, Int>>>() }
    val making = remember { Mutex() }
    var lastToId by remember { mutableStateOf<String?>(null) }
    var lastDurationSec by remember { mutableFloatStateOf(6f) }

    LaunchedEffect(songs) {
        for (song in songs) {
            val urls = buildList {
                song.artwork.url(PrintPx)?.let { add(it to PrintPx) }
                song.artwork.url(360)?.let { if (none { entry -> entry.first == it }) add(it to 360) }
            }
            if (urls.isNotEmpty()) artChoices[song.id.value] = urls
        }
        if (artChoices.size > 160) {
            val keep = songs.map { it.id.value }.toSet()
            artChoices.keys.retainAll { it in keep }
        }
    }

    suspend fun bitmapFor(id: String): Bitmap? {
        val candidates = songs.firstOrNull { it.id.value == id }?.let { song ->
            buildList {
                song.artwork.url(PrintPx)?.let { add(it to PrintPx) }
                song.artwork.url(360)?.let { if (none { entry -> entry.first == it }) add(it to 360) }
            }
        } ?: artChoices[id].orEmpty()
        for ((url, px) in candidates) {
            Pictures.bitmap(context, url, px)?.let { return it }
        }
        return null
    }

    suspend fun make(from: String, to: String): MorphPayload? = making.withLock {
        cached.value?.takeIf { it.from == from && it.to == to && it.colour == colour && it.box == box }
            ?.let { return@withLock it }
        val size = box
        if (size.width <= 0 || size.height <= 0) return@withLock null
        runCatching {
            val bmpA = bitmapFor(from) ?: return@runCatching null
            val bmpB = bitmapFor(to) ?: return@runCatching null
            withContext(Dispatchers.Default) {
                val gpu = if (Build.VERSION.SDK_INT >= 34) {
                    runCatching {
                        buildGpuMorph(bmpA, bmpB, size.width, size.height, density, colour)
                    }.getOrNull()
                } else {
                    null
                }
                val fallback = if (gpu == null) {
                    buildBitmapDispersionField(bmpA, bmpB, size.width, size.height, density, colour)
                } else {
                    null
                }
                if (gpu == null && fallback == null) return@withContext null
                MorphPayload(from, to, colour, size, gpu, fallback)
            }
        }.onFailure { Log.w("Melodrift", "cover particle morph unavailable", it) }.getOrNull()
            ?.also { cached.value = it }
    }

    LaunchedEffect(blends) {
        blends.map { b -> b?.let { it.fromId to it.toId } }.distinctUntilChanged().collect { pair = it }
    }

    DisposableEffect(state) {
        onDispose {
            state.carrying = false
            state.veil.floatValue = 1f
        }
    }

    // Proactively pre-build the particle lattice for the next track so transitions start on frame 0.
    LaunchedEffect(planned, currentId, songs, colour) {
        planned.collect { next ->
            if (pair != null) return@collect
            val nextFrom = next?.first ?: currentId
            val nextTo = next?.second ?: run {
                val idx = songs.indexOfFirst { it.id.value == currentId }
                if (idx >= 0) songs.getOrNull(idx + 1)?.id?.value else null
            } ?: return@collect
            if (nextFrom != currentId || nextTo == nextFrom) return@collect
            snapshotFlow { box }.first { it.width > 0 && it.height > 0 }
            make(nextFrom, nextTo)
        }
    }

    LaunchedEffect(currentId, songs, colour, box) {
        if (pair != null || box.width <= 0 || box.height <= 0) return@LaunchedEffect
        val idx = songs.indexOfFirst { it.id.value == currentId }
        val nextId = if (idx >= 0) songs.getOrNull(idx + 1)?.id?.value else null
        if (!nextId.isNullOrBlank() && nextId != currentId) {
            songs.firstOrNull { it.id.value == nextId }?.artwork?.url(PrintPx)?.let { Pictures.prefetch(context, it, PrintPx) }
            make(currentId, nextId)
        }
    }

    LaunchedEffect(pair) {
        val activePair = pair
        if (activePair == null) {
            if (activePayload != null && t.floatValue < 0.995f) {
                if (current == lastToId && t.floatValue > 0.01f) {
                    // Audio fade finished before configured visual crossfade: finish settling top-down cleanly.
                    val remainMs = ((1f - t.floatValue) * lastDurationSec.coerceIn(1.5f, 12f) * 1000f)
                        .toInt()
                        .coerceIn(220, 12_000)
                    val settle = Animatable(t.floatValue)
                    settle.animateTo(1f, tween(remainMs, easing = LinearEasing)) {
                        t.floatValue = value
                        state.veil.floatValue = printShown(value)
                    }
                } else {
                    val hidden = 1f - printShown(t.floatValue)
                    presence.animateTo(0f, Motion.fluid(0.30f, 1f)) { state.veil.floatValue = 1f - hidden * value }
                }
            }
            activePayload = null
            cached.value = null
            state.carrying = false
            state.veil.floatValue = 1f
            presence.snapTo(1f)
            return@LaunchedEffect
        }

        val (from, to) = activePair
        lastToId = to
        val immediate = cached.value?.takeIf { it.from == from && it.to == to && it.colour == colour && it.box == box && box.width > 0 && box.height > 0 }
        val payload = if (immediate != null) {
            immediate
        } else {
            snapshotFlow { box }.first { it.width > 0 && it.height > 0 }
            songs.firstOrNull { it.id.value == to }?.artwork?.url(PrintPx)?.let { Pictures.prefetch(context, it, PrintPx) }
            make(from, to)
        }
        val ready = payload != null && (current == from || current == to)
        if (ready) {
            activePayload = payload
            state.carrying = true
            presence.snapTo(1f)
        }
        var shown = -1f
        var lastNanos = 0L
        while (true) {
            withFrameNanos { now ->
                val blend = blends.value
                if (blend != null && blend.fromId == from && blend.toId == to) {
                    if (blend.durationSec > 0.2f) lastDurationSec = blend.durationSec
                    val truth = blend.progressAt(now)
                    val dt = if (lastNanos == 0L) 0f else ((now - lastNanos) / 1e9f).coerceIn(0f, 0.1f)
                    val ahead = shown + blend.perSecond * dt
                    shown = when {
                        shown < 0f || abs(truth - ahead) > ResyncAt -> truth
                        else -> ahead + (truth - ahead) * (dt / FollowSeconds).coerceAtMost(1f)
                    }.coerceIn(0f, 1f)
                    t.floatValue = shown
                }
                lastNanos = now
                if (ready) {
                    state.veil.floatValue = printShown(t.floatValue)
                }
            }
        }
    }

    Box(modifier.onSizeChanged { box = it }) {
        val payload = activePayload
        if (payload != null) {
            val layerMod = Modifier.fillMaxSize().graphicsLayer { alpha = dotsShown(t.floatValue) * presence.value }
            when {
                Build.VERSION.SDK_INT >= 34 && payload.gpuMorph != null -> {
                    GpuDotMorphLayer(payload.gpuMorph, { t.floatValue }, layerMod)
                }
                payload.fallbackField != null -> {
                    DispersionFieldLayer(payload.fallbackField, { t.floatValue }, layerMod)
                }
            }
        }
    }
}

@RequiresApi(34)
@Composable
private fun GpuDotMorphLayer(morph: DotMorph, progress: () -> Float, modifier: Modifier) {
    DotMorphLayer(morph, progress, modifier)
}

@RequiresApi(34)
private fun buildGpuMorph(
    from: Bitmap,
    to: Bitmap,
    width: Int,
    height: Int,
    density: Float,
    colour: Boolean,
): DotMorph = DotMorph.build(
    from, to, width, height,
    CoverDotDp * density, CoverAngle, CoverContrast, density,
    colour = colour,
)

@Composable
internal fun DispersionFieldLayer(
    field: DispersionField,
    progress: () -> Float,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val t = progress().coerceIn(0f, 1f)
        val unit = field.unit
        for (dot in field.dots) {
            val u = ((t / 0.92f - dot.delay * 0.44f) / 0.56f).coerceIn(0f, 1f)
            val e = u * u * (3f - 2f * u)
            val lift = sin(PI.toFloat() * e)
            val wx = dot.gx - dot.ox
            val wy = dot.gy - dot.oy
            var cx = dot.ox + wx * e + (-wy) * lift * (dot.seed - 0.5f) * 0.45f
            var cy = dot.oy + wy * e + wx * lift * (dot.seed - 0.5f) * 0.45f
            cx += sin(cy / (56f * unit) + dot.seed * 6.283f + t * 5.2f) * lift * 13f * unit
            cy += (cos(cx / (48f * unit) + dot.seed * 4.2f + t * 4.2f) - 1.25f) * lift * 13f * unit
            val radius = (dot.rFrom + (dot.rTo - dot.rFrom) * e) * (1f - 0.30f * lift)
            if (radius >= 0.4f) {
                val c = lerp(dot.fromColor, dot.toColor, e)
                if (lift > 0.05f) {
                    drawCircle(
                        color = c.copy(alpha = 0.20f * lift),
                        radius = radius * 1.45f,
                        center = Offset(cx, cy),
                    )
                }
                drawCircle(
                    color = c,
                    radius = radius,
                    center = Offset(cx, cy),
                )
            }
        }
    }
}

internal fun buildBitmapDispersionField(
    from: Bitmap,
    to: Bitmap,
    width: Int,
    height: Int,
    density: Float,
    colour: Boolean,
): DispersionField? {
    if (width <= 0 || height <= 0 || from.width <= 0 || from.height <= 0 || to.width <= 0 || to.height <= 0) {
        return null
    }
    val step = max(FallbackDotDp * density, max(width, height) / FallbackMaxSideCells.toFloat())
    val cols = (width / step).toInt().coerceIn(12, FallbackMaxSideCells)
    val rows = (height / step).toInt().coerceIn(12, FallbackMaxSideCells)

    val fw = from.width
    val fh = from.height
    val fromPx = IntArray(fw * fh).also { from.getPixels(it, 0, fw, 0, 0, fw, fh) }
    val fromScale = max(width.toFloat() / fw, height.toFloat() / fh)
    val fromLeft = (width - fw * fromScale) / 2f
    val fromTop = (height - fh * fromScale) / 2f

    val tw = to.width
    val th = to.height
    val toPx = IntArray(tw * th).also { to.getPixels(it, 0, tw, 0, 0, tw, th) }
    val toScale = max(width.toFloat() / tw, height.toFloat() / th)
    val toLeft = (width - tw * toScale) / 2f
    val toTop = (height - th * toScale) / 2f

    val xs = FloatArray(cols * rows)
    val ys = FloatArray(cols * rows)
    val tonesA = FloatArray(cols * rows)
    val tonesB = FloatArray(cols * rows)
    val colorsA = IntArray(cols * rows)
    val colorsB = IntArray(cols * rows)
    val seeds = FloatArray(cols * rows)

    var n = 0
    for (r in 0 until rows) {
        val y = (r + 0.5f) / rows * height
        for (c in 0 until cols) {
            val x = (c + 0.5f) / cols * width
            val ax = ((x - fromLeft) / fromScale).toInt().coerceIn(0, fw - 1)
            val ay = ((y - fromTop) / fromScale).toInt().coerceIn(0, fh - 1)
            val bx = ((x - toLeft) / toScale).toInt().coerceIn(0, tw - 1)
            val by = ((y - toTop) / toScale).toInt().coerceIn(0, th - 1)
            val ca = fromPx[ay * fw + ax]
            val cb = toPx[by * tw + bx]
            xs[n] = x
            ys[n] = y
            colorsA[n] = ca
            colorsB[n] = cb
            tonesA[n] = lumaContrast(ca, CoverContrast)
            tonesB[n] = lumaContrast(cb, CoverContrast)
            val h = ((c * 73856093) xor (r * 19349663))
            seeds[n] = ((h xor (h ushr 13)) and 255) / 255f
            n++
        }
    }

    val dots = buildDispersionDotsFromSamples(
        n = n,
        xs = xs,
        ys = ys,
        tonesA = tonesA,
        tonesB = tonesB,
        colorsA = colorsA,
        colorsB = colorsB,
        seeds = seeds,
        height = height.toFloat(),
        reach = step * 0.64f,
        colour = colour,
    )
    return DispersionField(dots, density)
}

internal fun buildDispersionDotsFromSamples(
    n: Int,
    xs: FloatArray,
    ys: FloatArray,
    tonesA: FloatArray,
    tonesB: FloatArray,
    colorsA: IntArray,
    colorsB: IntArray,
    seeds: FloatArray,
    height: Float,
    reach: Float,
    colour: Boolean,
): List<DispersionDot> {
    if (n <= 0) return emptyList()
    val orderA = rankByToneBucket(tonesA, xs, ys, n)
    val orderB = rankByToneBucket(tonesB, xs, ys, n)
    val dots = ArrayList<DispersionDot>(n)
    val safeH = max(1f, height)
    for (q in 0 until n) {
        val c = orderA[q]
        val g = orderB[q]
        val ra = sqrt(tonesA[c].coerceIn(0f, 1f)) * reach
        val rb = sqrt(tonesB[g].coerceIn(0f, 1f)) * reach
        if (max(ra, rb) < 0.35f) continue
        // Bottom-up peel delay: bottom particles break free first and drift upward toward Cover B.
        val delay = (0.72f * (1f - ys[c] / safeH) + 0.28f * seeds[c]).coerceIn(0f, 1f)
        dots += DispersionDot(
            ox = xs[c],
            oy = ys[c],
            gx = xs[g],
            gy = ys[g],
            rFrom = ra,
            rTo = rb,
            delay = delay,
            seed = seeds[c],
            fromColor = if (colour) Color(colorsA[c] or 0xFF000000.toInt()) else Color.White,
            toColor = if (colour) Color(colorsB[g] or 0xFF000000.toInt()) else Color.White,
        )
    }
    return dots
}

private fun rankByToneBucket(tones: FloatArray, xs: FloatArray, ys: FloatArray, n: Int): IntArray {
    val indices = Array(n) { it }
    indices.sortWith(compareBy<Int> { tones[it] }.thenBy { ys[it] }.thenBy { xs[it] })
    val shares = 16
    val out = IntArray(n)
    var start = 0
    for (s in 1..shares) {
        val end = s * n / shares
        val slice = indices.copyOfRange(start, end)
        slice.sortWith(compareBy<Int> { (ys[it] / 24f).toInt() }.thenBy { xs[it] })
        slice.forEachIndexed { k, v -> out[start + k] = v }
        start = end
    }
    return out
}

private fun lumaContrast(argb: Int, contrast: Float): Float {
    val l = (0.2126f * ((argb shr 16) and 255) + 0.7152f * ((argb shr 8) and 255) + 0.0722f * (argb and 255)) / 255f
    return ((l - 0.5f) * contrast + 0.5f).coerceIn(0f, 1f)
}

private const val ResyncAt = 0.05f
private const val FollowSeconds = 0.35f
private const val CoverDotDp = 3.1f
private const val FallbackDotDp = 4.0f
private const val FallbackMaxSideCells = 46
private const val CoverAngle = 0.6f
private const val CoverContrast = 1.15f
