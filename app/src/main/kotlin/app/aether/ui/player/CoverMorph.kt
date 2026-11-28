package app.aether.ui.player

import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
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
import kotlin.math.abs

/**
 * Automix cover-morph visual state on Now Playing:
 * drives the hardware-accelerated halftone [DotMorph] particle transition on Android 14+ when
 * [blends] is running (`state.carrying = true`), without distracting sparkles or flashes.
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
) {
    if (LocalReduceMotion.current || Build.VERSION.SDK_INT < 34) return

    CoverMorph34(
        blends = blends,
        planned = planned,
        queue = queue,
        currentId = currentId,
        colour = treatment == ArtTreatment.Original,
        state = state,
        modifier = modifier,
    )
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
                    colour = colour,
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

private class Made(val from: String, val to: String, val colour: Boolean, val box: IntSize, val morph: DotMorph)

private const val ResyncAt = 0.05f
private const val FollowSeconds = 0.35f
private const val CoverDotDp = 3.1f
private const val CoverAngle = 0.6f
private const val CoverContrast = 1.15f
