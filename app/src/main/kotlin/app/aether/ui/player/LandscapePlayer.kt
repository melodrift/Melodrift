// Two-column landscape layout adapted from BitChord (sharedUi/.../ui/player/LandscapePlayer.kt,
// github.com/kushagrasinghx/BitChord, GPL-3.0): safe-drawing insets, landscape/compact height
// thresholds, 1100 dp max measure, constant left artwork + action row, and crossfading right-column
// panes (Main / Lyrics / Up next), rendered in AETHER's editorial pure-black & liquid-glass voice.
package app.aether.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aether.core.designsystem.component.GlassCircle
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.LocalHaptics
import app.aether.core.designsystem.component.ThinSlider
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.component.clock
import app.aether.core.designsystem.component.rememberPlayhead
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.PlaybackState
import app.aether.core.model.PlaybackStatus
import app.aether.core.model.RepeatMode

internal val LandscapePlayerMinWidth = 560.dp
internal val LandscapePlayerMaxWidth = 1100.dp
internal val LandscapeCompactHeight = 440.dp
internal val LandscapeGutterCompact = 20.dp
internal val LandscapeGutterNormal = 28.dp

internal const val LandscapePaneFadeInMs = 220
internal const val LandscapePaneFadeInDelayMs = 90
internal const val LandscapePaneFadeOutMs = 140

/** Which pane occupies the right column in [LandscapeStage]. */
internal enum class LandscapePane { Main, Lyrics, Queue }

/** Two-column layout activates whenever width exceeds height and reaches BitChord's 560 dp threshold. */
internal fun landscapePlayerAvailable(windowWidth: Dp, windowHeight: Dp): Boolean =
    windowWidth > windowHeight && windowWidth >= LandscapePlayerMinWidth

/** Compact vertical rhythm for phones held sideways below BitChord's 440 dp threshold. */
internal fun landscapeCompactHeight(safeHeight: Dp): Boolean = safeHeight < LandscapeCompactHeight

/** A placed rectangle on Now Playing: its top-left corner and size. */
internal class Spot(val x: Dp, val y: Dp, val w: Dp, val h: Dp) {
    fun relativeTo(origin: Spot): Spot = Spot(x - origin.x, y - origin.y, w, h)
}

internal fun Modifier.at(spot: Spot): Modifier = this.offset(spot.x, spot.y).size(spot.w, spot.h)

/**
 * Coordinates every element of Now Playing in landscape inside [safeLeft]/[safeTop]/[safeRight]/[safeBottom]
 * while full-bleed ambient light continues edge-to-edge behind cutouts and bars.
 */
internal class LandscapeStage(
    w: Dp,
    h: Dp,
    safeLeft: Dp,
    safeTop: Dp,
    safeRight: Dp,
    safeBottom: Dp,
) {
    private val safeW = (w - safeLeft - safeRight).coerceAtLeast(0.dp)
    private val safeH = (h - safeTop - safeBottom).coerceAtLeast(0.dp)
    val compact: Boolean = landscapeCompactHeight(safeH)
    private val gutter = if (compact) LandscapeGutterCompact else LandscapeGutterNormal
    private val contentW = minOf(safeW, LandscapePlayerMaxWidth)
    private val contentX = safeLeft + (safeW - contentW) / 2
    private val topKey = if (compact) 38.dp else 44.dp
    private val topGap = if (compact) 8.dp else 10.dp
    private val topPad = if (compact) 4.dp else 10.dp

    val close = Spot(contentX + gutter, safeTop + topPad, topKey, topKey)
    val fullscreen = Spot(contentX + contentW - gutter - topKey, safeTop + topPad, topKey, topKey)
    val film = Spot(fullscreen.x - topGap - topKey, safeTop + topPad, topKey, topKey)
    val cast = Spot(film.x - topGap - topKey, safeTop + topPad, topKey, topKey)
    val topBar = Spot(
        contentX + gutter,
        safeTop + 2.dp,
        (contentW - gutter * 2).coerceAtLeast(120.dp),
        (topPad - 2.dp) + topKey,
    )
    val grabber = Spot(contentX + contentW / 2 - 36.dp, safeTop + 2.dp, 72.dp, 16.dp)
    private val headingInset = topKey * 3 + topGap * 2 + 14.dp
    val heading = Spot(
        contentX + gutter + headingInset,
        safeTop + if (compact) 14.dp else 16.dp,
        (contentW - (gutter + headingInset) * 2).coerceAtLeast(72.dp),
        32.dp,
    )

    private val bottomPad = if (compact) 8.dp else 20.dp
    private val topStrip = topPad + topKey + if (compact) 6.dp else 12.dp
    private val bodyTop = safeTop + topStrip
    private val bodyH = (safeTop + safeH - bottomPad - bodyTop).coerceAtLeast(160.dp)
    private val colW = contentW / 2

    private val actionH = if (compact) 40.dp else 46.dp
    private val actionGap = if (compact) 10.dp else 20.dp

    val actions = Spot(
        contentX + gutter,
        bodyTop + bodyH - actionH,
        (colW - gutter * 2).coerceAtLeast(120.dp),
        actionH,
    )
    val rightActions = Spot(
        contentX + colW + gutter,
        bodyTop + bodyH - actionH,
        (colW - gutter * 2).coerceAtLeast(120.dp),
        actionH,
    )

    val artSlot: Spot
    val cover: Spot
    val print: Spot
    val screen: Spot
    val rightPane = Spot(
        contentX + colW + gutter,
        bodyTop,
        (colW - gutter * 2).coerceAtLeast(120.dp),
        bodyH,
    )

    init {
        val availW = (colW - gutter * 2).coerceAtLeast(100.dp)
        val availH = (bodyH - actionH - actionGap).coerceAtLeast(100.dp)
        artSlot = Spot(contentX + gutter, bodyTop, availW, availH)
        val side = minOf(availW, availH)
        cover = Spot(contentX + gutter + (availW - side) / 2, bodyTop + (availH - side) / 2, side, side)
        val pw = minOf(availW, availH * 0.8f)
        val ph = pw * 1.25f
        print = Spot(contentX + gutter + (availW - pw) / 2, bodyTop + (availH - ph) / 2, pw, ph)
        screen = cover
    }
}

/** Control strip anchored directly beneath the landscape artwork: toggles shuffle, heart, Lyrics/Queue panes, repeat, and track menu. */
@Composable
internal fun LandscapeActionRow(
    pane: LandscapePane,
    state: PlaybackState,
    liked: Boolean,
    hasLyrics: Boolean,
    compact: Boolean,
    onToggleShuffle: () -> Unit,
    onLike: () -> Unit,
    onToggleLyrics: () -> Unit,
    onToggleQueue: () -> Unit,
    onCycleRepeat: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val tight = maxWidth < 276.dp
        val buttonSize = when {
            tight -> 36.dp
            compact -> 40.dp
            else -> 44.dp
        }
        val iconSize = if (tight) 16.dp else 17.dp
        val spacing = when {
            tight -> 6.dp
            compact -> 8.dp
            else -> 12.dp
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassCircle(
                Glyph.Shuffle,
                if (state.shuffle) "Shuffle on" else "Shuffle off",
                { haptics.tick(); onToggleShuffle() },
                size = buttonSize,
                iconSize = iconSize,
                lit = state.shuffle,
                backdrop = null,
            )
            GlassCircle(
                if (liked) Glyph.HeartFilled else Glyph.Heart,
                if (liked) "Liked" else "Like",
                { haptics.light(); onLike() },
                size = buttonSize,
                iconSize = iconSize,
                lit = liked,
                backdrop = null,
            )
            GlassCircle(
                Glyph.Lyrics,
                if (pane == LandscapePane.Lyrics) "Close lyrics" else "Lyrics",
                onToggleLyrics,
                modifier = Modifier.alpha(if (hasLyrics || pane == LandscapePane.Lyrics) 1f else 0.42f),
                size = buttonSize,
                iconSize = iconSize,
                lit = pane == LandscapePane.Lyrics,
                backdrop = null,
            )
            GlassCircle(
                Glyph.Queue,
                if (pane == LandscapePane.Queue) "Close queue" else "Up next",
                onToggleQueue,
                size = buttonSize,
                iconSize = iconSize,
                lit = pane == LandscapePane.Queue,
                backdrop = null,
            )
            GlassCircle(
                if (state.repeat == RepeatMode.ONE) Glyph.RepeatOne else Glyph.Repeat,
                when (state.repeat) {
                    RepeatMode.OFF -> "Repeat off"
                    RepeatMode.ALL -> "Repeat all"
                    RepeatMode.ONE -> "Repeat one"
                },
                { haptics.tick(); onCycleRepeat() },
                size = buttonSize,
                iconSize = iconSize,
                lit = state.repeat != RepeatMode.OFF,
                backdrop = null,
            )
            GlassCircle(
                Glyph.More,
                "More",
                onMore,
                size = buttonSize,
                iconSize = iconSize,
                backdrop = null,
            )
        }
    }
}

/** Right-hand landscape column crossfading in place between Main controls, Lyrics, and Up next. */
@Composable
internal fun LandscapeRightColumn(
    pane: LandscapePane,
    compact: Boolean,
    mainPane: @Composable () -> Unit,
    lyricsPane: @Composable () -> Unit,
    queuePane: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        targetState = pane,
        transitionSpec = {
            fadeIn(
                tween(
                    durationMillis = LandscapePaneFadeInMs,
                    delayMillis = LandscapePaneFadeInDelayMs,
                ),
            ) togetherWith fadeOut(tween(durationMillis = LandscapePaneFadeOutMs))
        },
        contentAlignment = Alignment.Center,
        modifier = modifier,
        label = "landscapePane",
    ) { shown ->
        when (shown) {
            LandscapePane.Main -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Box(Modifier.widthIn(max = 460.dp).fillMaxWidth()) {
                    mainPane()
                }
            }
            LandscapePane.Lyrics -> Box(Modifier.fillMaxSize()) {
                lyricsPane()
            }
            LandscapePane.Queue -> Box(Modifier.fillMaxSize()) {
                queuePane()
            }
        }
    }
}

/** Main right-hand pane: editorial track credits, smooth scrubbing progress bar, and transport. */
@Composable
internal fun LandscapeMainPane(
    compact: Boolean,
    buttonsHidden: Boolean = false,
    state: PlaybackState,
    position: State<Long>,
    running: Boolean,
    automixWindow: () -> Pair<Float, Float>?,
    onSeek: (Long) -> Unit,
    onScrubbing: (Boolean) -> Unit,
    onPrevious: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    credits: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.Center,
    ) {
        credits()
        Spacer(Modifier.height(if (compact) 8.dp else 18.dp))
        LandscapeScrubber(
            position = position,
            durationMs = state.durationMs,
            playing = state.isPlaying,
            running = running,
            window = automixWindow,
            onSeek = onSeek,
            onScrubbing = onScrubbing,
        )
        Spacer(Modifier.height(if (compact) 6.dp else 16.dp))
        HalftoneDissolve(hidden = buttonsHidden, modifier = Modifier.fillMaxWidth()) {
            LandscapeTransport(
                playing = state.isPlaying || state.status == PlaybackStatus.BUFFERING || state.status == PlaybackStatus.LOADING,
                compact = compact,
                onPrevious = onPrevious,
                onTogglePlay = onTogglePlay,
                onNext = onNext,
            )
        }
    }
}

@Composable
private fun LandscapeScrubber(
    position: State<Long>,
    durationMs: Long,
    playing: Boolean,
    running: Boolean,
    window: () -> Pair<Float, Float>?,
    onSeek: (Long) -> Unit,
    onScrubbing: (Boolean) -> Unit,
) {
    val haptics = LocalHaptics.current
    val head = rememberPlayhead(position.value, durationMs, playing && running)
    var scrub by remember { mutableStateOf<Float?>(null) }
    val scrubbing = scrub != null
    LaunchedEffect(scrubbing) { onScrubbing(scrubbing) }

    val shownFraction by remember { derivedStateOf { scrub ?: head.shown.floatValue } }
    val shownSecond by remember(durationMs) { derivedStateOf { ((scrub ?: head.time.floatValue) * durationMs).toLong() / 1000 } }
    val shownMs = shownSecond * 1000

    Column(Modifier.fillMaxWidth()) {
        ThinSlider(
            value = shownFraction,
            onValueChange = { f ->
                scrub = f
            },
            onValueChangeFinished = {
                val target = scrub
                scrub = null
                if (target != null && durationMs > 0) {
                    head.landing(target, target)
                    haptics.light()
                    onSeek((target * durationMs).toLong())
                }
            },
            window = window,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Txt(
                clock(shownMs),
                Type.Meta.copy(fontSize = 12.sp, lineHeight = 16.sp, fontFeatureSettings = "tnum"),
                color = if (scrubbing) Ink.White else Ink.Grey,
                maxLines = 1,
            )
            Txt(
                if (durationMs > 0) "−" + clock((durationMs - shownMs).coerceAtLeast(0)) else "",
                Type.Meta.copy(fontSize = 12.sp, lineHeight = 16.sp, fontFeatureSettings = "tnum"),
                color = Ink.Grey,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun LandscapeTransport(
    playing: Boolean,
    compact: Boolean,
    onPrevious: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
) {
    val haptics = LocalHaptics.current
    val sideKey = if (compact) 48.dp else 54.dp
    val mainKey = if (compact) 60.dp else 68.dp
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 22.dp else 28.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassCircle(
            Glyph.Previous,
            "Previous",
            { haptics.strong(); onPrevious() },
            size = sideKey,
            iconSize = 19.dp,
            backdrop = null,
        )
        GlassCircle(
            if (playing) Glyph.Pause else Glyph.Play,
            if (playing) "Pause" else "Play",
            { haptics.strong(); onTogglePlay() },
            size = mainKey,
            iconSize = if (compact) 24.dp else 26.dp,
            lit = true,
            backdrop = null,
        )
        GlassCircle(
            Glyph.Next,
            "Next",
            { haptics.strong(); onNext() },
            size = sideKey,
            iconSize = 19.dp,
            backdrop = null,
        )
    }
}
