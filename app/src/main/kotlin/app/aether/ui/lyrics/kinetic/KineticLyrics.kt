package app.aether.ui.lyrics.kinetic

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.aether.core.designsystem.art.rememberPicture
import app.aether.core.designsystem.glass.LocalReduceMotion
import app.aether.core.designsystem.theme.ClassicSerif
import app.aether.core.designsystem.theme.DisplaySerif
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Sans
import app.aether.core.designsystem.theme.Serif
import app.aether.core.lyrics.LyricsLine
import app.aether.core.model.Artwork
import app.aether.ui.lyrics.line.LyricClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

private const val DISC_COVER_PX = 640
private const val DISC_DEG_PER_SEC = 18f
private const val GLOW_CYCLES_PER_SEC = 0.055f
private const val PAUSED_POLL_MS = 180L

@Composable
private fun rememberAnimatedKineticPalette(target: KineticPalette): KineticPalette {
    val ink by animateColorAsState(target.ink, tween(420), label = "kInk")
    val accent by animateColorAsState(target.accent, tween(420), label = "kAccent")
    val deep by animateColorAsState(target.deepAccent, tween(420), label = "kDeep")
    val frameGlow by animateColorAsState(target.frameGlow, tween(420), label = "kFrame")
    val count = target.glowColors.size.coerceIn(1, 4)
    val c0 by animateColorAsState(target.glowColors[0], tween(420), label = "kGlow0")
    val c1 by animateColorAsState(target.glowColors.getOrElse(1) { target.glowColors[0] }, tween(420), label = "kGlow1")
    val c2 by animateColorAsState(target.glowColors.getOrElse(2) { target.glowColors[0] }, tween(420), label = "kGlow2")
    val c3 by animateColorAsState(target.glowColors.getOrElse(3) { target.glowColors.getOrElse(1) { target.glowColors[0] } }, tween(420), label = "kGlow3")
    val animGlows = remember(c0, c1, c2, c3, count) { listOf(c0, c1, c2, c3).take(count) }
    val onAccent = if (accent.luminance() > 0.36f) Color(0xFF120E0A) else Color(0xFFFAF5EE)
    return KineticPalette(
        ink = ink,
        accent = accent,
        deepAccent = deep,
        onAccent = onAccent,
        frameGlow = frameGlow,
        glowColors = animGlows,
        isMultiColor = target.isMultiColor && animGlows.size >= 2,
    )
}

/**
 * Generates seamless `[0f..1f]` sweep gradient stops for [colors] shifted by [phase01],
 * interpolating the exact wrap-around colour at `0f` and `1f` so bezel glow stays continuous.
 */
internal fun cyclicSweepStops(colors: List<Color>, phase01: Float): List<Pair<Float, Color>> {
    if (colors.isEmpty()) return listOf(0f to Color.Transparent, 1f to Color.Transparent)
    if (colors.size == 1) return listOf(0f to colors[0], 1f to colors[0])
    val n = colors.size
    val shift = ((phase01 % 1f) + 1f) % 1f
    val wrappedU = (((1f - shift) % 1f) + 1f) % 1f * n
    val idx0 = wrappedU.toInt().coerceIn(0, n - 1)
    val idx1 = (idx0 + 1) % n
    val seamColor = lerp(colors[idx0], colors[idx1], (wrappedU - idx0).coerceIn(0f, 1f))

    val interior = ArrayList<Pair<Float, Color>>(n)
    for (i in 0 until n) {
        val pos = (i.toFloat() / n + shift) % 1f
        if (pos in 0.0005f..0.9995f) interior += pos to colors[i]
    }
    interior.sortBy { it.first }
    return buildList(interior.size + 2) {
        add(0f to seamColor)
        addAll(interior)
        add(1f to seamColor)
    }
}

/**
 * Kinetic typography lyrics stage: groups lines into balanced 1–4 word beats with mixed
 * sans/serif/italic faces, tilted highlight cards, shutter-blur word echoes, and inline
 * vector symbols over either a warm glowing dark frame or a spinning cover disc backdrop.
 */
@Composable
fun KineticLyrics(
    lines: List<LyricsLine>,
    glosses: List<String?>,
    positionNow: () -> Long,
    playing: Boolean,
    artwork: Artwork,
    visualBackdrop: Boolean,
    fisheye: Boolean,
    embedded: Boolean,
    hideControls: Boolean,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduce = LocalReduceMotion.current
    val palette = rememberAnimatedKineticPalette(rememberKineticPalette(artwork))
    val coverBitmap = if (visualBackdrop) rememberPicture(artwork.url(DISC_COVER_PX), DISC_COVER_PX) else null
    val beats = remember(lines, glosses) { KineticChoreographer.buildBeats(lines, glosses) }

    val clock = remember(beats) { LyricClock() }
    var timeMs by remember(beats) { mutableLongStateOf(positionNow()) }
    var discAngle by remember { mutableFloatStateOf(0f) }
    var glowPhase by remember { mutableFloatStateOf(0f) }
    var beatPulse by remember { mutableFloatStateOf(0f) }
    var lastBeatIdx by remember(beats) { mutableIntStateOf(-1) }

    val isPlaying by rememberUpdatedState(playing)
    val isReduced by rememberUpdatedState(reduce)
    val posFn by rememberUpdatedState(positionNow)
    val isVisual by rememberUpdatedState(visualBackdrop)
    val multiColorGlow by rememberUpdatedState(palette.isMultiColor)

    LaunchedEffect(beats) {
        var prevNanos = 0L
        while (isActive) {
            val nanos = withFrameNanos { it }
            val dt = if (prevNanos == 0L) 0f else ((nanos - prevNanos) / 1_000_000_000f).coerceIn(0f, 0.08f)
            prevNanos = nanos

            val t = clock.update(nanos, posFn(), isPlaying).toLong()
            timeMs = t
            val idx = KineticChoreographer.beatAt(beats, t)
            if (idx != lastBeatIdx) {
                lastBeatIdx = idx
                if (idx >= 0 && !isReduced) beatPulse = 1f
            } else if (beatPulse > 0.004f) {
                beatPulse *= exp(-dt * 4.5f)
            } else {
                beatPulse = 0f
            }

            if (isPlaying && !isReduced) {
                if (isVisual) discAngle = (discAngle + dt * DISC_DEG_PER_SEC) % 360f
                if (multiColorGlow) glowPhase = (glowPhase + dt * GLOW_CYCLES_PER_SEC) % 1f
            }
            if (!isPlaying && beatPulse == 0f) {
                delay(PAUSED_POLL_MS)
                prevNanos = 0L
            }
        }
    }

    val activeIdx = remember(beats, timeMs) { KineticChoreographer.beatAt(beats, timeMs) }
    val activeBeat = beats.getOrNull(activeIdx)
    val targetPrimaryGlow = if (activeBeat != null && palette.isMultiColor) {
        palette.glowColors[activeBeat.lineIndex % palette.glowColors.size]
    } else {
        palette.frameGlow
    }
    val targetSecondaryGlow = if (activeBeat != null && palette.isMultiColor) {
        palette.glowColors[(activeBeat.lineIndex + 1) % palette.glowColors.size]
    } else {
        lerp(palette.deepAccent, palette.ink, 0.35f)
    }
    val animatedBeatGlow by animateColorAsState(targetPrimaryGlow, tween(320), label = "beatGlow")
    val animatedSecondaryGlow by animateColorAsState(targetSecondaryGlow, tween(320), label = "beatSecGlow")

    // Smooth beat transition envelope so outgoing beat yields gracefully rather than hard-cutting.
    val beatReveal = remember { Animatable(1f) }
    LaunchedEffect(activeIdx) {
        if (reduce) {
            beatReveal.snapTo(1f)
        } else {
            beatReveal.snapTo(0.28f)
            beatReveal.animateTo(1f, tween(durationMillis = 220))
        }
    }

    val fisheyeStrength = if (fisheye && !reduce) (0.28f + 0.08f * beatPulse) else 0f

    BoxWithConstraints(modifier.fillMaxSize()) {
        val isWideLandscape = maxWidth > maxHeight
        KineticBackdrop(
            palette = palette,
            coverBitmap = coverBitmap,
            visualBackdrop = visualBackdrop,
            discAngle = discAngle,
            glowPhase = glowPhase,
            beatPulse = beatPulse,
            embedded = embedded,
            modifier = Modifier.fillMaxSize(),
        )

        val heroSp = if (isWideLandscape) {
            (minOf(maxWidth.value * 0.088f, maxHeight.value * 0.115f)).coerceIn(28f, 54f).sp
        } else {
            (minOf(maxWidth.value * 0.104f, maxHeight.value * 0.092f)).coerceIn(28f, 50f).sp
        }
        val horizPad = if (isWideLandscape) 40.dp else if (embedded) 18.dp else 28.dp
        val vertPadTop by animateDpAsState(
            when {
                isWideLandscape -> if (hideControls) 24.dp else 64.dp
                embedded -> if (hideControls) 16.dp else 44.dp
                else -> if (hideControls) 28.dp else 88.dp
            },
            label = "kineticTop",
        )
        val vertPadBottom by animateDpAsState(
            when {
                isWideLandscape -> if (hideControls) 24.dp else 68.dp
                embedded -> if (hideControls) 16.dp else 32.dp
                else -> if (hideControls) 28.dp else 72.dp
            },
            label = "kineticBottom",
        )

        // Apply fisheye warp strictly to the transparent text + glow layer so perimeter glow and disc stay crisp.
        Box(
            Modifier
                .fillMaxSize()
                .kineticFisheye(enabled = fisheye, strength = fisheyeStrength)
                .padding(start = horizPad, end = horizPad, top = vertPadTop, bottom = vertPadBottom),
            contentAlignment = Alignment.Center,
        ) {
            if (activeBeat != null) {
                KineticBeatStage(
                    beat = activeBeat,
                    timeMs = timeMs,
                    heroSp = heroSp,
                    palette = palette,
                    beatGlow = animatedBeatGlow,
                    secondaryGlow = animatedSecondaryGlow,
                    glowOn = true,
                    beatPulse = beatPulse,
                    reduceMotion = reduce,
                    beatAlpha = beatReveal.value,
                    onSeek = if (hideControls) null else { { onSeek(activeBeat.startMs) } },
                )
            } else if (beats.isNotEmpty() && timeMs < beats.first().startMs) {
                IntroBeatCue(
                    nextStartMs = beats.first().startMs,
                    timeMs = timeMs,
                    glowColor = animatedBeatGlow,
                    heroSp = heroSp,
                )
            } else if (beats.isNotEmpty()) {
                // Instrumental breather between distant beats.
                InstrumentalPulseDots(timeMs = timeMs, glowColor = animatedBeatGlow)
            }
        }
    }
}

@Composable
private fun KineticBackdrop(
    palette: KineticPalette,
    coverBitmap: ImageBitmap?,
    visualBackdrop: Boolean,
    discAngle: Float,
    glowPhase: Float,
    beatPulse: Float,
    embedded: Boolean,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val baseDark = Color(0xFF060504).copy(alpha = if (embedded) 0.90f else 1f)
        drawRect(baseDark)

        if (visualBackdrop && coverBitmap != null) {
            drawSpinningDiscBackdrop(
                cover = coverBitmap,
                discAngle = discAngle,
                palette = palette,
                w = w,
                h = h,
            )
        } else if (palette.isMultiColor) {
            // Softly orbiting multi-colour glow pools sampled directly from distinct album hues.
            val glows = palette.glowColors
            val orbitR = minOf(w, h) * 0.24f
            val poolR = maxOf(w, h) * 0.56f
            val baseAngle = glowPhase * 2f * PI.toFloat()
            glows.forEachIndexed { idx, color ->
                val theta = baseAngle + idx * (2f * PI.toFloat() / glows.size)
                val cx = w * 0.5f + cos(theta) * orbitR
                val cy = h * 0.5f + sin(theta) * orbitR
                drawRect(
                    Brush.radialGradient(
                        0f to color.copy(alpha = 0.16f + 0.07f * beatPulse),
                        0.62f to color.copy(alpha = 0.04f),
                        1f to Color.Transparent,
                        center = Offset(cx, cy),
                        radius = poolR,
                    ),
                )
            }
        } else {
            // Unified album-synced center wash for single-hue or neutral sleeves.
            drawRect(
                Brush.radialGradient(
                    0f to palette.frameGlow.copy(alpha = 0.16f + 0.07f * beatPulse),
                    0.58f to palette.deepAccent.copy(alpha = 0.06f),
                    1f to Color.Transparent,
                    center = Offset(w * 0.5f, h * 0.5f),
                    radius = maxOf(w, h) * 0.65f,
                ),
            )
        }

        drawPerimeterGlowFrame(
            palette = palette,
            glowPhase = glowPhase,
            beatPulse = beatPulse,
            visualBackdrop = visualBackdrop,
        )
    }
}

private fun DrawScope.drawSpinningDiscBackdrop(
    cover: ImageBitmap,
    discAngle: Float,
    palette: KineticPalette,
    w: Float,
    h: Float,
) {
    val cx = w / 2f
    val cy = h / 2f
    val outerScale = maxOf(w / cover.width.toFloat(), h / cover.height.toFloat())
    val bgW = (cover.width * outerScale).roundToInt().coerceAtLeast(1)
    val bgH = (cover.height * outerScale).roundToInt().coerceAtLeast(1)

    // Dim washed full-bleed artwork plate behind the rotating optical disc.
    drawImage(
        image = cover,
        dstOffset = IntOffset(((w - bgW) / 2f).roundToInt(), ((h - bgH) / 2f).roundToInt()),
        dstSize = IntSize(bgW, bgH),
        alpha = 0.24f,
    )
    drawRect(Color(0xFF090705).copy(alpha = 0.42f))

    val discRadius = minOf(w, h) * 0.43f
    val discDiameter = (discRadius * 2f).roundToInt().coerceAtLeast(1)
    val clipOval = Path().apply {
        addOval(Rect(cx - discRadius, cy - discRadius, cx + discRadius, cy + discRadius))
    }

    clipPath(clipOval) {
        rotate(discAngle, pivot = Offset(cx, cy)) {
            drawImage(
                image = cover,
                dstOffset = IntOffset((cx - discRadius).roundToInt(), (cy - discRadius).roundToInt()),
                dstSize = IntSize(discDiameter, discDiameter),
                alpha = 0.72f,
            )
        }
        // Subtle radial lens vignette & optical sheen across the spinning disc.
        drawCircle(
            Brush.radialGradient(
                0f to Color.Transparent,
                0.72f to Color.Black.copy(alpha = 0.14f),
                1f to Color.Black.copy(alpha = 0.52f),
                center = Offset(cx, cy),
                radius = discRadius,
            ),
            radius = discRadius,
            center = Offset(cx, cy),
        )
        drawCircle(
            Brush.sweepGradient(
                0f to Color.White.copy(alpha = 0.10f),
                0.22f to Color.Transparent,
                0.5f to palette.accent.copy(alpha = 0.08f),
                0.75f to Color.Transparent,
                1f to Color.White.copy(alpha = 0.10f),
                center = Offset(cx, cy),
            ),
            radius = discRadius,
            center = Offset(cx, cy),
        )
    }

    // Center spindle collar and crisp optical rim (matches Video 1 CD lens framing).
    drawCircle(Color(0xFF0B0A08).copy(alpha = 0.85f), radius = discRadius * 0.245f, center = Offset(cx, cy), style = Stroke(width = 4.dp.toPx()))
    drawCircle(Color.White.copy(alpha = 0.22f), radius = discRadius * 0.22f, center = Offset(cx, cy), style = Stroke(width = 1.dp.toPx()))
    drawCircle(Color(0xFF0A0807).copy(alpha = 0.75f), radius = discRadius * 0.085f, center = Offset(cx, cy))
    drawCircle(Color.White.copy(alpha = 0.26f), radius = discRadius, center = Offset(cx, cy), style = Stroke(width = 1.5.dp.toPx()))

    // Center contrast veil so kinetic words remain crystal clear over bright sleeves.
    drawRect(
        Brush.radialGradient(
            0f to Color(0xFF060504).copy(alpha = 0.44f),
            0.78f to Color(0xFF060504).copy(alpha = 0.22f),
            1f to Color(0xFF060504).copy(alpha = 0.55f),
            center = Offset(cx, cy),
            radius = maxOf(w, h) * 0.6f,
        ),
    )
}

private fun DrawScope.drawPerimeterGlowFrame(
    palette: KineticPalette,
    glowPhase: Float,
    beatPulse: Float,
    visualBackdrop: Boolean,
) {
    val intensity = if (visualBackdrop) 0.68f else 1f
    if (palette.isMultiColor) {
        val stops = cyclicSweepStops(palette.glowColors, glowPhase).toTypedArray()
        val sweep = Brush.sweepGradient(*stops, center = Offset(size.width * 0.5f, size.height * 0.5f))
        val bands = arrayOf(
            34.dp.toPx() to (0.09f + 0.05f * beatPulse) * intensity,
            20.dp.toPx() to (0.14f + 0.06f * beatPulse) * intensity,
            9.dp.toPx() to (0.24f + 0.08f * beatPulse) * intensity,
            1.8.dp.toPx() to (0.68f + 0.18f * beatPulse) * intensity,
        )
        for ((bandW, a) in bands) {
            val inset = bandW * 0.5f
            if (size.width > bandW && size.height > bandW) {
                drawRect(
                    brush = sweep,
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - bandW, size.height - bandW),
                    alpha = a.coerceIn(0f, 0.9f),
                    style = Stroke(width = bandW),
                )
            }
        }
        return
    }

    val edgeDepth = if (visualBackdrop) 18.dp.toPx() else 30.dp.toPx()
    val edgeAlpha = (0.46f + 0.16f * beatPulse) * intensity
    val glowColor = palette.frameGlow.copy(alpha = edgeAlpha)

    drawRect(Brush.verticalGradient(0f to glowColor, 1f to Color.Transparent, startY = 0f, endY = edgeDepth), size = Size(size.width, edgeDepth))
    drawRect(Brush.verticalGradient(0f to Color.Transparent, 1f to glowColor, startY = size.height - edgeDepth, endY = size.height), topLeft = Offset(0f, size.height - edgeDepth), size = Size(size.width, edgeDepth))
    drawRect(Brush.horizontalGradient(0f to glowColor, 1f to Color.Transparent, startX = 0f, endX = edgeDepth), size = Size(edgeDepth, size.height))
    drawRect(Brush.horizontalGradient(0f to Color.Transparent, 1f to glowColor, startX = size.width - edgeDepth, endX = size.width), topLeft = Offset(size.width - edgeDepth, 0f), size = Size(edgeDepth, size.height))

    val inset = 1.dp.toPx()
    drawRect(
        color = palette.frameGlow.copy(alpha = (edgeAlpha * 1.15f).coerceAtMost(0.75f)),
        topLeft = Offset(inset, inset),
        size = Size(size.width - inset * 2f, size.height - inset * 2f),
        style = Stroke(width = 1.5.dp.toPx()),
    )
}

@Composable
private fun KineticBeatStage(
    beat: KineticBeat,
    timeMs: Long,
    heroSp: TextUnit,
    palette: KineticPalette,
    beatGlow: Color,
    secondaryGlow: Color,
    glowOn: Boolean,
    beatPulse: Float,
    reduceMotion: Boolean,
    beatAlpha: Float,
    onSeek: (() -> Unit)?,
) {
    val rows = remember(beat) { partitionIntoRows(beat.words) }
    val tapMod = if (onSeek != null) {
        Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onSeek)
    } else {
        Modifier
    }

    Column(
        modifier = tapMod
            .fillMaxWidth()
            .graphicsLayer { alpha = beatAlpha },
        horizontalAlignment = if (beat.opposite) Alignment.End else Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        rows.forEach { rowWords ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                rowWords.forEach { word ->
                    KineticWordNode(
                        word = word,
                        timeMs = timeMs,
                        heroSp = heroSp,
                        palette = palette,
                        beatGlow = beatGlow,
                        secondaryGlow = secondaryGlow,
                        glowOn = glowOn,
                        beatPulse = beatPulse,
                        reduceMotion = reduceMotion,
                    )
                }
            }
        }

        if (!beat.backgroundLine.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            BasicText(
                text = beat.backgroundLine,
                style = TextStyle(
                    fontFamily = Serif,
                    fontStyle = FontStyle.Italic,
                    fontWeight = FontWeight.W500,
                    fontSize = (heroSp.value * 0.36f).coerceAtLeast(13f).sp,
                    color = palette.accent.copy(alpha = 0.72f),
                    textAlign = TextAlign.Center,
                ),
            )
        }

        if (!beat.gloss.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            BasicText(
                text = beat.gloss,
                style = TextStyle(
                    fontFamily = Sans,
                    fontWeight = FontWeight.W500,
                    fontSize = 12.sp,
                    color = palette.ink.copy(alpha = 0.68f),
                    letterSpacing = 0.04.em,
                    textAlign = TextAlign.Center,
                ),
            )
        }
    }
}

private fun partitionIntoRows(words: List<KineticWord>): List<List<KineticWord>> {
    if (words.size <= 1) return listOf(words)
    val rows = ArrayList<MutableList<KineticWord>>()
    var current = ArrayList<KineticWord>()

    words.forEach { word ->
        val canPairWithCurrent = current.size == 1 &&
            (current[0].role == KineticRole.Eyebrow || current[0].role == KineticRole.SubItalic) &&
            (word.role == KineticRole.Eyebrow || word.role == KineticRole.SubItalic) &&
            current[0].symbol == null && word.symbol == null &&
            (current[0].text.length + word.text.length) <= 11

        if (current.isEmpty() || canPairWithCurrent) {
            current += word
        } else {
            rows += current
            current = ArrayList<KineticWord>().apply { add(word) }
        }
    }
    if (current.isNotEmpty()) rows += current
    return rows
}

@Composable
private fun KineticWordNode(
    word: KineticWord,
    timeMs: Long,
    heroSp: TextUnit,
    palette: KineticPalette,
    beatGlow: Color,
    secondaryGlow: Color,
    glowOn: Boolean,
    beatPulse: Float,
    reduceMotion: Boolean,
) {
    val elapsedMs = (timeMs - word.startMs).coerceAtLeast(-1L)
    if (elapsedMs < 0L) {
        // Reserve layout slot at zero ink before word triggers to keep neighbors rock-steady.
        KineticWordContent(
            word = word,
            heroSp = heroSp,
            palette = palette,
            beatGlow = beatGlow,
            secondaryGlow = secondaryGlow,
            glowOn = glowOn,
            beatPulse = beatPulse,
            echoStrength = 0f,
            modifier = Modifier.graphicsLayer { alpha = 0f },
        )
        return
    }

    val enterProgress = if (reduceMotion) 1f else (elapsedMs / 150f).coerceIn(0f, 1f)
    // Back-out curve peaks briefly near ~1.09x before settling cleanly at 1.0x.
    val scale = if (reduceMotion) 1f else springOvershoot(enterProgress)
    val slideY = if (reduceMotion) 0f else (1f - easeOutCubic(enterProgress)) * 18f
    val echoStrength = when {
        reduceMotion || !word.hasEcho -> 0f
        elapsedMs < 320L -> 1f - 0.55f * (elapsedMs / 320f)
        timeMs <= word.endMs -> 0.42f + 0.14f * sin((elapsedMs / 140f) * PI).toFloat()
        else -> 0.24f
    }.coerceIn(0f, 1f)

    KineticWordContent(
        word = word,
        heroSp = heroSp,
        palette = palette,
        beatGlow = beatGlow,
        secondaryGlow = secondaryGlow,
        glowOn = glowOn,
        beatPulse = beatPulse,
        echoStrength = echoStrength,
        modifier = Modifier.graphicsLayer {
            alpha = enterProgress
            scaleX = scale
            scaleY = scale
            translationY = slideY
            rotationZ = word.tiltDeg
        },
    )
}

@Composable
private fun KineticWordContent(
    word: KineticWord,
    heroSp: TextUnit,
    palette: KineticPalette,
    beatGlow: Color,
    secondaryGlow: Color,
    glowOn: Boolean,
    beatPulse: Float,
    echoStrength: Float,
    modifier: Modifier = Modifier,
) {
    val fontSize = (heroSp.value * word.sizeScale).coerceAtLeast(15f).sp
    val labelText = if (word.uppercase) word.text.uppercase() else word.text
    val baseStyle = textStyleFor(
        word = word,
        fontSize = fontSize,
        palette = palette,
        beatGlow = beatGlow,
        glowOn = glowOn,
        beatPulse = beatPulse,
    )
    val iconDp: Dp = (fontSize.value * 0.78f).coerceIn(16f, 44f).dp

    val isAccentBox = word.role == KineticRole.AccentBox
    val isDarkCard = isAccentBox && (word.sizeScale < 0.85f)
    val cardColor = when {
        isDarkCard -> palette.deepAccent
        palette.isMultiColor -> beatGlow
        else -> palette.accent
    }
    val cardTextColor = if (cardColor.luminance() > 0.36f) Color(0xFF120E0A) else Color(0xFFFAF5EE)
    val badgePrimary = if (isAccentBox) cardTextColor else palette.ink
    val badgeSecondary = when {
        word.symbol == KineticSymbol.Hundred && !isAccentBox -> Color(0xFFD93829)
        isAccentBox && !isDarkCard -> cardTextColor.copy(alpha = 0.88f)
        else -> beatGlow
    }

    val content: @Composable () -> Unit = {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (word.symbol != null && !word.symbolAfter) {
                KineticSymbolBadge(
                    symbol = word.symbol,
                    tint = badgePrimary,
                    secondaryTint = badgeSecondary,
                    modifier = Modifier.size(iconDp),
                )
                Spacer(Modifier.width(8.dp))
            }

            Box(contentAlignment = Alignment.Center) {
                if (echoStrength > 0.02f) {
                    EchoGhostText(
                        text = labelText,
                        style = baseStyle,
                        accent = beatGlow,
                        deep = secondaryGlow,
                        strength = echoStrength,
                    )
                }

                BasicText(
                    text = labelText,
                    style = baseStyle.copy(
                        color = if (word.role == KineticRole.AccentBox) cardTextColor else baseStyle.color,
                    ),
                    modifier = if (word.underline) {
                        Modifier.drawBehind {
                            val y = size.height - 1.dp.toPx()
                            drawLine(
                                color = beatGlow.copy(alpha = 0.90f),
                                start = Offset(0f, y),
                                end = Offset(size.width, y),
                                strokeWidth = 2.5.dp.toPx(),
                                cap = StrokeCap.Round,
                            )
                        }
                    } else {
                        Modifier
                    },
                )
            }

            if (word.symbol != null && word.symbolAfter) {
                Spacer(Modifier.width(8.dp))
                KineticSymbolBadge(
                    symbol = word.symbol,
                    tint = badgePrimary,
                    secondaryTint = badgeSecondary,
                    modifier = Modifier.size(iconDp),
                )
            }
        }
    }

    if (word.role == KineticRole.AccentBox) {
        Box(
            modifier
                .drawBehind {
                    if (glowOn) {
                        val bleedX = 4.dp.toPx()
                        val bleedY = 3.dp.toPx()
                        drawRoundRect(
                            color = (if (palette.isMultiColor) secondaryGlow else cardColor).copy(alpha = 0.30f + 0.12f * beatPulse),
                            topLeft = Offset(-bleedX, -bleedY),
                            size = Size(size.width + bleedX * 2f, size.height + bleedY * 2f),
                            cornerRadius = CornerRadius(9.dp.toPx()),
                        )
                    }
                }
                .background(cardColor, RoundedCornerShape(6.dp))
                .padding(horizontal = 12.dp, vertical = 3.dp),
            contentAlignment = Alignment.Center,
        ) { content() }
    } else {
        Box(modifier, contentAlignment = Alignment.Center) { content() }
    }
}

@Composable
private fun EchoGhostText(
    text: String,
    style: TextStyle,
    accent: Color,
    deep: Color,
    strength: Float,
) {
    BasicText(
        text = text,
        style = style.copy(color = accent.copy(alpha = 0.34f * strength), shadow = null),
        modifier = Modifier.graphicsLayer {
            translationX = (-14f * strength).dp.toPx()
            translationY = (-3f * strength).dp.toPx()
        },
    )
    BasicText(
        text = text,
        style = style.copy(color = deep.copy(alpha = 0.24f * strength), shadow = null),
        modifier = Modifier.graphicsLayer {
            translationX = (11f * strength).dp.toPx()
            translationY = (3f * strength).dp.toPx()
        },
    )
}

private fun textStyleFor(
    word: KineticWord,
    fontSize: TextUnit,
    palette: KineticPalette,
    beatGlow: Color,
    glowOn: Boolean,
    beatPulse: Float,
): TextStyle {
    val shadow = when {
        word.role == KineticRole.AccentBox -> null
        glowOn && word.role == KineticRole.Hero -> Shadow(
            color = beatGlow.copy(alpha = (0.74f + 0.18f * beatPulse).coerceAtMost(0.96f)),
            offset = Offset.Zero,
            blurRadius = 34f,
        )
        glowOn -> Shadow(
            color = beatGlow.copy(alpha = (0.54f + 0.14f * beatPulse).coerceAtMost(0.82f)),
            offset = Offset.Zero,
            blurRadius = 22f,
        )
        else -> Shadow(color = Color.Black.copy(alpha = 0.45f), offset = Offset(0f, 2f), blurRadius = 8f)
    }

    val (family, weight, style) = when (word.face) {
        KineticFace.SansBlack -> Triple(Sans, FontWeight.W800, FontStyle.Normal)
        KineticFace.SansBold -> Triple(Sans, FontWeight.W700, FontStyle.Normal)
        KineticFace.SerifItalic -> Triple(Serif, FontWeight.W600, FontStyle.Italic)
        KineticFace.SerifDisplay -> Triple(DisplaySerif, FontWeight.W700, FontStyle.Normal)
        KineticFace.ClassicSerif -> Triple(ClassicSerif, FontWeight.W400, FontStyle.Italic)
    }

    val textColor = when (word.role) {
        KineticRole.Hero -> palette.ink
        KineticRole.Eyebrow -> beatGlow.copy(alpha = 0.94f)
        KineticRole.SubItalic -> palette.ink.copy(alpha = 0.90f)
        KineticRole.AccentBox -> palette.onAccent
    }

    return TextStyle(
        fontFamily = family,
        fontWeight = weight,
        fontStyle = style,
        fontSize = fontSize,
        lineHeight = fontSize * 1.05f,
        letterSpacing = if (word.face == KineticFace.SansBlack || word.face == KineticFace.SansBold) (-0.025).em else 0.01.em,
        color = textColor,
        textAlign = TextAlign.Center,
        shadow = shadow,
    )
}

@Composable
private fun IntroBeatCue(
    nextStartMs: Long,
    timeMs: Long,
    glowColor: Color,
    heroSp: TextUnit,
) {
    val remaining = (nextStartMs - timeMs).coerceAtLeast(0L)
    val countdownAlpha = if (remaining < 1500L) 0.45f + 0.45f * (1f - remaining / 1500f) else 0.45f
    InstrumentalPulseDots(timeMs = timeMs, glowColor = glowColor, alphaScale = countdownAlpha, dotSize = (heroSp.value * 0.22f).coerceIn(7f, 11f).dp)
}

@Composable
private fun InstrumentalPulseDots(
    timeMs: Long,
    glowColor: Color,
    alphaScale: Float = 0.65f,
    dotSize: Dp = 9.dp,
) {
    val phase = (timeMs % 1500L) / 1500f * (2f * PI).toFloat()
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 0..2) {
            val wave = 0.45f + 0.55f * ((sin(phase - i * 0.9f) + 1f) * 0.5f)
            Canvas(Modifier.size(dotSize)) {
                drawCircle(glowColor.copy(alpha = alphaScale * wave))
            }
        }
    }
}

private fun springOvershoot(t: Float): Float {
    val c1 = 1.55f
    val c3 = c1 + 1f
    val x = t - 1f
    return 1f + c3 * x * x * x + c1 * x * x
}

private fun easeOutCubic(t: Float): Float {
    val inv = 1f - t
    return 1f - inv * inv * inv
}
