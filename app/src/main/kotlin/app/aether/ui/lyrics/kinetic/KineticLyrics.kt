package app.aether.ui.lyrics.kinetic

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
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
import app.aether.core.designsystem.theme.Sans
import app.aether.core.designsystem.theme.Serif
import app.aether.core.lyrics.LyricsLine
import app.aether.core.model.Artwork
import app.aether.ui.lyrics.line.LyricClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.intellij.lang.annotations.Language
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

private const val DISC_COVER_PX = 640
private const val DISC_DEG_PER_SEC = 18f
private const val PAUSED_POLL_MS = 180L
private const val PERIMETER_ORBIT_RAD_PER_SEC = 0.85f
private const val PERIMETER_SWEEP_STOPS = 28

/**
 * Computes normalized traveling border-glow brightness `[0.04, 1.0]` at aspect-normalized perimeter
 * angle [aspectAngleRad] as a dual-lobe organic light beam orbits smoothly over [motionSec].
 */
internal fun perimeterSweepIntensity(
    aspectAngleRad: Float,
    motionSec: Float,
    beatPulse: Float = 0f,
): Float {
    val primaryOrbit = motionSec * PERIMETER_ORBIT_RAD_PER_SEC
    val counterOrbit = -motionSec * 0.45f + 1.1f
    val mainLobe = ((cos(aspectAngleRad - primaryOrbit) + 1f) * 0.5f).pow(3.6f)
    val oppLobe = 0.68f * ((cos(aspectAngleRad - primaryOrbit - (PI * 0.96).toFloat()) + 1f) * 0.5f).pow(4.0f)
    val ripple = 0.16f * ((cos(2f * aspectAngleRad - counterOrbit) + 1f) * 0.5f).pow(3.0f)
    val beatGain = 1f + 0.28f * beatPulse.coerceIn(0f, 1f)
    return ((0.03f + (mainLobe + oppLobe + ripple) * 0.90f) * beatGain).coerceIn(0.03f, 1.0f)
}

/** Projects [aspectAngleRad] onto the edge of the viewport `[0..width] x [0..height]`. */
internal fun perimeterBoundaryPoint(
    width: Float,
    height: Float,
    aspectAngleRad: Float,
): Offset {
    val w = width.coerceAtLeast(1f)
    val h = height.coerceAtLeast(1f)
    val cx = w * 0.5f
    val cy = h * 0.5f
    val ux = cos(aspectAngleRad)
    val uy = sin(aspectAngleRad)
    val normScale = maxOf(abs(ux), abs(uy)).coerceAtLeast(1e-4f)
    return Offset(
        x = (cx + (ux / normScale) * cx).coerceIn(0f, w),
        y = (cy + (uy / normScale) * cy).coerceIn(0f, h),
    )
}

/**
 * Smooth vertical escalator word scale peaking at Center Hero (`rel = 0`), compacting to Eyebrow
 * (`rel = -1`) and Sub teaser (`rel = +1`), and shrinking cleanly off-stage as words scroll out.
 */
internal fun escalatorWordScale(rel: Float, beatPulse: Float = 0f): Float {
    val absRel = abs(rel)
    return when {
        absRel <= 1f -> {
            val t = 1f - absRel
            val smooth = t * t * (3f - 2f * t)
            val outer = if (rel >= 0f) 0.49f else 0.46f
            val peak = 1.0f + 0.04f * beatPulse.coerceIn(0f, 1f)
            outer + (peak - outer) * smooth
        }
        rel < -1f -> {
            val exitT = (-1f - rel).coerceIn(0f, 1f)
            0.46f - 0.12f * exitT
        }
        else -> {
            val enterT = (rel - 1f).coerceIn(0f, 1f)
            0.49f - 0.08f * enterT
        }
    }
}

/**
 * Smooth vertical row scale on the 2D phrase canvas: active center row (`rel = 0`) punches at
 * full scale with subtle music-kick gain, previous context row (`rel = -1`) tucks neatly above
 * at `0.58f`, and older rows taper cleanly off the upper lens edge.
 */
internal fun kineticRowScale(rel: Float, beatPulse: Float = 0f): Float {
    val peak = 1.0f + 0.036f * beatPulse.coerceIn(0f, 1f)
    return when {
        rel < -1f -> {
            val exitT = (-1f - rel).coerceIn(0f, 1f)
            (0.58f - 0.22f * exitT).coerceAtLeast(0.32f)
        }
        rel <= 0f -> {
            val t = (1f + rel).coerceIn(0f, 1f)
            val smooth = t * t * (3f - 2f * t)
            0.58f + (peak - 0.58f) * smooth
        }
        else -> {
            val enterT = rel.coerceIn(0f, 1f)
            peak - 0.16f * enterT
        }
    }
}

private class KineticStageBlurState {
    var phraseWhip by mutableFloatStateOf(0f)
    var phraseDirSign by mutableFloatStateOf(1f)
    var stageVxDp by mutableFloatStateOf(0f)
    var stageVyDp by mutableFloatStateOf(0f)
    var stageRadial by mutableFloatStateOf(0f)

    fun decayPhrase(dt: Float) {
        if (phraseWhip > 0.005f) {
            phraseWhip *= exp(-dt * 13.5f)
            if (phraseWhip <= 0.005f) phraseWhip = 0f
        } else {
            phraseWhip = 0f
        }
    }

    fun decayStage(dt: Float) {
        if (abs(stageVxDp) > 0.25f || abs(stageVyDp) > 0.25f || stageRadial > 0.001f) {
            val damp = exp(-dt * 15f)
            stageVxDp *= damp
            stageVyDp *= damp
            stageRadial *= damp
            if (abs(stageVxDp) <= 0.25f) stageVxDp = 0f
            if (abs(stageVyDp) <= 0.25f) stageVyDp = 0f
            if (stageRadial <= 0.001f) stageRadial = 0f
        } else {
            stageVxDp = 0f
            stageVyDp = 0f
            stageRadial = 0f
        }
    }

    fun clearStage() {
        stageVxDp = 0f
        stageVyDp = 0f
        stageRadial = 0f
    }
}

@Composable
private fun rememberAnimatedKineticPalette(target: KineticPalette): KineticPalette {
    val ink by animateColorAsState(target.ink, tween(420), label = "kInk")
    val accent by animateColorAsState(target.accent, tween(420), label = "kAccent")
    val deep by animateColorAsState(target.deepAccent, tween(420), label = "kDeep")
    val frameGlow by animateColorAsState(target.frameGlow, tween(420), label = "kFrame")
    val onAccent = if (accent.luminance() > 0.36f) Color(0xFF120E0A) else Color(0xFFFAF5EE)
    return KineticPalette(
        ink = ink,
        accent = accent,
        deepAccent = deep,
        onAccent = onAccent,
        frameGlow = frameGlow,
    )
}

/**
 * Kinetic typography lyrics stage: builds each phrase row-by-row on a curved 2D camera canvas with
 * horizontal word-reveal re-centering, directional + radial whip motion blur, optical fisheye lens
 * curvature, and inline imagery badges over an orbiting music-reactive album poster glow perimeter.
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
    audioSpectrumAt: ((Long, FloatArray) -> Boolean)? = null,
) {
    val reduce = LocalReduceMotion.current
    val palette = rememberAnimatedKineticPalette(rememberKineticPalette(artwork))
    val coverBitmap = if (visualBackdrop) rememberPicture(artwork.url(DISC_COVER_PX), DISC_COVER_PX) else null
    val beats = remember(lines, glosses) { KineticChoreographer.buildBeats(lines, glosses) }
    val streams = remember(beats) { KineticChoreographer.buildLineStreams(beats) }

    val clock = remember(beats) { LyricClock() }
    val audioEnvelope = remember { KineticAudioEnvelope() }
    val spectrumBuf = remember { FloatArray(3) }

    var timeMs by remember(beats) { mutableLongStateOf(positionNow()) }
    var activeLineIdx by remember(beats) {
        mutableIntStateOf(KineticChoreographer.lineStreamAt(streams, beats, timeMs)?.lineIndex ?: -1)
    }
    var inIntro by remember(beats) {
        mutableIntStateOf(if (beats.isNotEmpty() && timeMs < beats.first().startMs) 1 else 0)
    }
    var discAngle by remember { mutableFloatStateOf(0f) }
    var motionSec by remember { mutableFloatStateOf(0f) }
    var beatPulse by remember { mutableFloatStateOf(0f) }
    var musicEnergy by remember { mutableFloatStateOf(0f) }
    var musicKick by remember { mutableFloatStateOf(0f) }
    var musicSparkle by remember { mutableFloatStateOf(0f) }
    var lastBeatIdx by remember(beats) { mutableIntStateOf(-1) }
    val stageBlur = remember { KineticStageBlurState() }

    val isPlaying by rememberUpdatedState(playing)
    val isReduced by rememberUpdatedState(reduce)
    val posFn by rememberUpdatedState(positionNow)
    val isVisual by rememberUpdatedState(visualBackdrop)
    val spectrumFn by rememberUpdatedState(audioSpectrumAt)

    LaunchedEffect(beats, streams) {
        var prevNanos = 0L
        while (isActive) {
            val nanos = withFrameNanos { it }
            val dt = if (prevNanos == 0L) 0f else ((nanos - prevNanos) / 1_000_000_000f).coerceIn(0f, 0.08f)
            prevNanos = nanos

            val t = clock.update(nanos, posFn(), isPlaying).toLong()
            timeMs = t
            val curLine = KineticChoreographer.lineStreamAt(streams, beats, t)?.lineIndex ?: -1
            if (curLine != activeLineIdx) {
                if (activeLineIdx >= 0 && curLine >= 0 && !isReduced) {
                    stageBlur.phraseDirSign = if (curLine % 2 == 0) 1f else -1f
                    stageBlur.phraseWhip = 1f
                }
                activeLineIdx = curLine
            } else {
                stageBlur.decayPhrase(dt)
            }
            val introFlag = if (beats.isNotEmpty() && t < beats.first().startMs) 1 else 0
            if (introFlag != inIntro) inIntro = introFlag

            val idx = KineticChoreographer.beatAt(beats, t)
            if (idx != lastBeatIdx) {
                lastBeatIdx = idx
                if (idx >= 0 && !isReduced) beatPulse = 1f
            } else if (beatPulse > 0.004f) {
                beatPulse *= exp(-dt * 4.5f)
            } else {
                beatPulse = 0f
            }

            val hasAudio = isPlaying && !isReduced && spectrumFn?.invoke(t, spectrumBuf) == true
            if (hasAudio) {
                audioEnvelope.update(spectrumBuf[0], spectrumBuf[1], spectrumBuf[2], dt)
                musicEnergy = audioEnvelope.energy
                musicKick = maxOf(audioEnvelope.kick, beatPulse * 0.25f)
                musicSparkle = audioEnvelope.sparkle
            } else {
                audioEnvelope.decay(dt)
                musicEnergy = if (isPlaying && !isReduced) maxOf(audioEnvelope.energy, beatPulse * 0.28f) else audioEnvelope.energy
                musicKick = if (isPlaying && !isReduced) maxOf(audioEnvelope.kick, beatPulse * 0.72f) else audioEnvelope.kick
                musicSparkle = audioEnvelope.sparkle
            }

            if (isPlaying && !isReduced) {
                val orbitTempo = 0.65f + 0.75f * musicEnergy + 0.90f * musicKick
                motionSec = (motionSec + dt * orbitTempo) % 3600f
                if (isVisual) {
                    val discTempo = DISC_DEG_PER_SEC * (0.92f + 0.32f * musicEnergy + 0.28f * musicKick)
                    discAngle = (discAngle + dt * discTempo) % 360f
                }
            }
            val settled = !isPlaying &&
                beatPulse == 0f &&
                audioEnvelope.energy == 0f &&
                audioEnvelope.kick == 0f &&
                stageBlur.phraseWhip == 0f
            if (settled) {
                delay(PAUSED_POLL_MS)
                prevNanos = 0L
            }
        }
    }

    val activeStream = remember(streams, activeLineIdx) {
        if (activeLineIdx >= 0) streams.firstOrNull { it.lineIndex == activeLineIdx } else null
    }

    val density = LocalDensity.current.density
    val timeReader = remember { { timeMs } }
    val motionReader = remember { { motionSec } }
    val discAngleReader = remember { { discAngle } }
    val beatReader = remember { { beatPulse } }
    val energyReader = remember { { musicEnergy } }
    val kickReader = remember { { musicKick } }
    val sparkleReader = remember { { musicSparkle } }
    val lightDriveReader = remember { { maxOf(beatPulse, musicKick * 0.92f, musicEnergy * 0.55f) } }
    val blurVelocityReader = remember(density, stageBlur) {
        {
            val pw = stageBlur.phraseWhip
            val pvx = if (pw > 0.005f) stageBlur.phraseDirSign * 36f * pw else 0f
            val pvy = if (pw > 0.005f) -12f * pw else 0f
            Offset(
                x = (pvx + stageBlur.stageVxDp) * density,
                y = (pvy + stageBlur.stageVyDp) * density,
            )
        }
    }
    val blurRadialReader = remember(stageBlur) {
        { (stageBlur.phraseWhip * 0.048f + stageBlur.stageRadial).coerceIn(0f, 0.072f) }
    }
    val fisheyeStrength = if (fisheye && !reduce) 0.29f else 0f

    BoxWithConstraints(modifier.fillMaxSize()) {
        val isWideLandscape = maxWidth > maxHeight
        KineticBackdrop(
            palette = palette,
            coverBitmap = coverBitmap,
            visualBackdrop = visualBackdrop,
            discAngleNow = discAngleReader,
            motionNow = motionReader,
            beatNow = beatReader,
            energyNow = energyReader,
            kickNow = kickReader,
            sparkleNow = sparkleReader,
            embedded = embedded,
            modifier = Modifier.fillMaxSize(),
        )

        val heroSp = if (isWideLandscape) {
            (minOf(maxWidth.value * 0.092f, maxHeight.value * 0.125f)).coerceIn(30f, 56f).sp
        } else {
            (minOf(maxWidth.value * 0.108f, maxHeight.value * 0.095f)).coerceIn(30f, 52f).sp
        }
        val horizPad = if (isWideLandscape) 40.dp else if (embedded) 18.dp else 24.dp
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
        val stageMaxWidthDp = (maxWidth.value - horizPad.value * 2f).coerceAtLeast(180f)

        // Layer AGSL directional + radial whip motion blur inside the optical fisheye dome so only
        // moving kinetic lyrics streak while the perimeter glow frame stays sharp.
        Box(
            Modifier
                .fillMaxSize()
                .kineticFisheye(enabled = fisheye, strength = fisheyeStrength)
                .kineticMotionBlur(
                    velocityPxNow = blurVelocityReader,
                    radialBlurNow = blurRadialReader,
                )
                .padding(start = horizPad, end = horizPad, top = vertPadTop, bottom = vertPadBottom),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = activeStream,
                contentKey = { s -> s?.let { "line:${it.lineIndex}:${it.startMs}" } ?: "idle" },
                transitionSpec = {
                    if (reduce) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        val dir = if (((targetState?.lineIndex ?: initialState?.lineIndex ?: 0) % 2) == 0) 1 else -1
                        (
                            fadeIn(tween(90)) +
                                slideInHorizontally(tween(155, easing = FastOutSlowInEasing)) { w ->
                                    (w * 0.24f * dir).roundToInt()
                                } +
                                scaleIn(tween(155), initialScale = 1.16f)
                            ) togetherWith (
                            fadeOut(tween(105)) +
                                slideOutHorizontally(tween(130, easing = FastOutLinearInEasing)) { w ->
                                    (-w * 0.34f * dir).roundToInt()
                                } +
                                slideOutVertically(tween(130)) { h -> -h / 7 } +
                                scaleOut(tween(130), targetScale = 0.80f)
                            ) using SizeTransform(clip = false)
                    }
                },
                contentAlignment = Alignment.Center,
                label = "kineticLineStage",
            ) { shownStream ->
                when {
                    shownStream != null -> KineticLineStage(
                        stream = shownStream,
                        isCurrentStream = shownStream.lineIndex == activeStream?.lineIndex,
                        timeNow = timeReader,
                        motionNow = motionReader,
                        playing = playing,
                        heroSp = heroSp,
                        stageMaxWidthDp = stageMaxWidthDp,
                        isWideLandscape = isWideLandscape,
                        palette = palette,
                        lightDriveNow = lightDriveReader,
                        stageBlur = stageBlur,
                        reduceMotion = reduce,
                        onSeek = if (hideControls) null else onSeek,
                    )
                    beats.isNotEmpty() && inIntro == 1 -> IntroBeatCue(
                        nextStartMs = beats.first().startMs,
                        timeNow = timeReader,
                        glowColor = palette.frameGlow,
                        heroSp = heroSp,
                        lightDriveNow = lightDriveReader,
                    )
                    beats.isNotEmpty() -> InstrumentalPulseDots(
                        timeNow = timeReader,
                        glowColor = palette.frameGlow,
                        lightDriveNow = lightDriveReader,
                    )
                }
            }
        }
    }
}

@Composable
private fun KineticBackdrop(
    palette: KineticPalette,
    coverBitmap: ImageBitmap?,
    visualBackdrop: Boolean,
    discAngleNow: () -> Float,
    motionNow: () -> Float,
    beatNow: () -> Float,
    energyNow: () -> Float,
    kickNow: () -> Float,
    sparkleNow: () -> Float,
    embedded: Boolean,
    modifier: Modifier = Modifier,
) {
    val perimeterShader = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        remember { PerimeterGlowShader() }
    } else {
        null
    }

    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val motionSec = motionNow()
        val beatPulse = beatNow()
        val musicEnergy = energyNow()
        val musicKick = kickNow()
        val musicSparkle = sparkleNow()
        val baseDark = Color(0xFF060504).copy(alpha = if (embedded) 0.92f else 1f)
        drawRect(baseDark)

        if (visualBackdrop && coverBitmap != null) {
            drawSpinningDiscBackdrop(
                cover = coverBitmap,
                discAngle = discAngleNow(),
                palette = palette,
                w = w,
                h = h,
            )
        } else {
            val orbitAngle = motionSec * PERIMETER_ORBIT_RAD_PER_SEC
            val hotspot = perimeterBoundaryPoint(w, h, orbitAngle)
            val center = Offset(w * 0.5f, h * 0.5f)
            val auraCenter = Offset(
                x = center.x + (hotspot.x - center.x) * (0.14f + 0.08f * musicKick) + sin(motionSec * 0.62f) * (w * 0.05f),
                y = center.y + (hotspot.y - center.y) * (0.14f + 0.08f * musicKick) + cos(motionSec * 0.48f) * (h * 0.05f),
            )
            val pulseScale = 0.84f + 0.14f * ((sin(motionSec * 1.5f) + 1f) * 0.5f) + 0.18f * musicKick + 0.10f * musicEnergy
            val coreAlpha = (0.10f + 0.14f * musicEnergy + 0.16f * musicKick + 0.05f * beatPulse).coerceIn(0f, 0.44f)
            drawRect(
                Brush.radialGradient(
                    0f to palette.frameGlow.copy(alpha = coreAlpha),
                    0.52f to palette.deepAccent.copy(alpha = coreAlpha * 0.48f),
                    1f to Color.Transparent,
                    center = auraCenter,
                    radius = maxOf(w, h) * 0.60f * pulseScale,
                ),
            )
        }

        drawPerimeterGlowFrame(
            palette = palette,
            motionSec = motionSec,
            beatPulse = beatPulse,
            musicEnergy = musicEnergy,
            musicKick = musicKick,
            musicSparkle = musicSparkle,
            visualBackdrop = visualBackdrop,
            perimeterShader = perimeterShader,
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

    drawCircle(Color(0xFF0B0A08).copy(alpha = 0.85f), radius = discRadius * 0.245f, center = Offset(cx, cy), style = Stroke(width = 4.dp.toPx()))
    drawCircle(Color.White.copy(alpha = 0.22f), radius = discRadius * 0.22f, center = Offset(cx, cy), style = Stroke(width = 1.dp.toPx()))
    drawCircle(Color(0xFF0A0807).copy(alpha = 0.75f), radius = discRadius * 0.085f, center = Offset(cx, cy))
    drawCircle(Color.White.copy(alpha = 0.26f), radius = discRadius, center = Offset(cx, cy), style = Stroke(width = 1.5.dp.toPx()))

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

@Language("AGSL")
private const val PERIMETER_GLOW_SHADER = """
    uniform float2 size;
    uniform float motionSec;
    uniform float beatPulse;
    uniform float musicEnergy;
    uniform float musicKick;
    uniform float musicSparkle;
    uniform float intensity;
    uniform float edgeDepthPx;
    uniform float rimPx;
    uniform float3 glowColor;
    uniform float3 deepColor;
    uniform float3 crestColor;

    float hash(float2 p) {
        float3 q = fract(float3(p.xyx) * 0.1031);
        q += dot(q, q.yzx + 33.33);
        return fract((q.x + q.y) * q.z);
    }

    half4 main(float2 coord) {
        float2 halfSize = max(size * 0.5, float2(1.0));
        float2 fromCenter = coord - halfSize;

        float ax = fromCenter.x / halfSize.x;
        float ay = fromCenter.y / halfSize.y;
        float aspectAngle = (abs(ax) + abs(ay) > 0.0001) ? atan(ay, ax) : 0.0;

        float primaryOrbit = motionSec * 0.85;
        float counterOrbit = -motionSec * 0.45 + 1.1;
        float base1 = clamp((cos(aspectAngle - primaryOrbit) + 1.0) * 0.5, 0.0001, 1.0);
        float base2 = clamp((cos(aspectAngle - primaryOrbit - 3.0159289) + 1.0) * 0.5, 0.0001, 1.0);
        float base3 = clamp((cos(2.0 * aspectAngle - counterOrbit) + 1.0) * 0.5, 0.0001, 1.0);
        float mainLobe = pow(base1, 3.6);
        float oppLobe = 0.68 * pow(base2, 4.0);
        float ripple = 0.16 * pow(base3, 3.0);
        float beatGain = 0.82 + 0.34 * clamp(musicEnergy, 0.0, 1.0) + 0.48 * clamp(musicKick, 0.0, 1.0) + 0.22 * clamp(beatPulse, 0.0, 1.0);
        float sweep = clamp((0.03 + (mainLobe + oppLobe + ripple) * 0.86) * beatGain, 0.03, 1.0);

        float dx = max(min(coord.x, size.x - coord.x), 0.0);
        float dy = max(min(coord.y, size.y - coord.y), 0.0);

        // Continuous exponential falloff inward from all 4 screen edges (no discrete step bands).
        float fx = exp(-dx / max(edgeDepthPx, 1.0) * 1.85);
        float fy = exp(-dy / max(edgeDepthPx, 1.0) * 1.85);
        float bloom = 1.0 - (1.0 - fx) * (1.0 - fy);

        float rx = exp(-dx / max(rimPx, 1.0));
        float ry = exp(-dy / max(rimPx, 1.0));
        float rim = 1.0 - (1.0 - rx) * (1.0 - ry);

        float alpha = clamp((rim * 0.68 + bloom * 0.38) * sweep * intensity, 0.0, 0.98);
        if (alpha > 0.002) {
            alpha = clamp(alpha + (hash(coord) - 0.5) / 255.0, 0.0, 0.98);
        }

        float transientFlare = clamp(musicKick + musicSparkle * 0.65, 0.0, 1.2);
        float crest = clamp((sweep - 0.56) / 0.44, 0.0, 1.0) * rim * (0.28 + 0.42 * transientFlare);
        float3 baseRgb = mix(deepColor, glowColor, clamp(sweep * 1.15, 0.0, 1.0));
        float3 rgb = clamp(mix(baseRgb, crestColor, crest), 0.0, 1.0) * alpha;
        return half4(rgb.r, rgb.g, rgb.b, alpha);
    }
"""

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class PerimeterGlowShader {
    private val shader = RuntimeShader(PERIMETER_GLOW_SHADER)
    private val brush = ShaderBrush(shader)

    fun update(
        w: Float,
        h: Float,
        motionSec: Float,
        beatPulse: Float,
        musicEnergy: Float,
        musicKick: Float,
        musicSparkle: Float,
        intensity: Float,
        edgeDepthPx: Float,
        rimPx: Float,
        palette: KineticPalette,
    ): Brush {
        shader.setFloatUniform("size", w, h)
        shader.setFloatUniform("motionSec", motionSec)
        shader.setFloatUniform("beatPulse", beatPulse)
        shader.setFloatUniform("musicEnergy", musicEnergy)
        shader.setFloatUniform("musicKick", musicKick)
        shader.setFloatUniform("musicSparkle", musicSparkle)
        shader.setFloatUniform("intensity", intensity)
        shader.setFloatUniform("edgeDepthPx", edgeDepthPx)
        shader.setFloatUniform("rimPx", rimPx)
        shader.setFloatUniform("glowColor", palette.frameGlow.red, palette.frameGlow.green, palette.frameGlow.blue)
        shader.setFloatUniform("deepColor", palette.deepAccent.red, palette.deepAccent.green, palette.deepAccent.blue)
        shader.setFloatUniform("crestColor", palette.ink.red, palette.ink.green, palette.ink.blue)
        return brush
    }
}

private fun DrawScope.drawPerimeterGlowFrame(
    palette: KineticPalette,
    motionSec: Float,
    beatPulse: Float,
    musicEnergy: Float,
    musicKick: Float,
    musicSparkle: Float,
    visualBackdrop: Boolean,
    perimeterShader: PerimeterGlowShader?,
) {
    val w = size.width
    val h = size.height
    if (w <= 2f || h <= 2f) return
    val halfW = w * 0.5f
    val halfH = h * 0.5f
    val discScale = if (visualBackdrop) 0.72f else 1f
    val dynIntensity = (discScale * (0.58f + 0.34f * musicEnergy + 0.38f * musicKick)).coerceIn(0.42f, 1.18f)
    val baseEdgeDepth = (if (visualBackdrop) 22f else 36f).dp.toPx()
    val dynEdgeDepth = baseEdgeDepth * (0.86f + 0.36f * musicEnergy + 0.62f * musicKick)
    val dynRimPx = 2.2f.dp.toPx() * (0.88f + 0.30f * musicEnergy + 0.52f * musicKick + 0.28f * musicSparkle)

    clipRect(0f, 0f, w, h) {
        // Traveling inward border fog clouds anchored directly to the dual orbiting perimeter lobes.
        val primaryOrbit = motionSec * PERIMETER_ORBIT_RAD_PER_SEC
        val secondaryOrbit = primaryOrbit + (PI * 0.96).toFloat()
        val cloudRadius = minOf(w, h) * (0.40f + 0.16f * musicKick + 0.08f * musicEnergy)
        listOf(
            primaryOrbit to (0.10f + 0.14f * musicEnergy + 0.18f * musicKick + 0.05f * beatPulse) * discScale,
            secondaryOrbit to (0.06f + 0.09f * musicEnergy + 0.12f * musicKick + 0.03f * beatPulse) * discScale,
        ).forEach { (angle, peakAlpha) ->
            val pt = perimeterBoundaryPoint(w, h, angle)
            drawCircle(
                brush = Brush.radialGradient(
                    0f to palette.frameGlow.copy(alpha = peakAlpha.coerceAtMost(0.45f)),
                    0.50f to palette.deepAccent.copy(alpha = (peakAlpha * 0.42f).coerceAtMost(0.24f)),
                    1f to Color.Transparent,
                    center = pt,
                    radius = cloudRadius,
                ),
                radius = cloudRadius,
                center = pt,
            )
        }

        if (perimeterShader != null) {
            drawRect(
                brush = perimeterShader.update(
                    w = w,
                    h = h,
                    motionSec = motionSec,
                    beatPulse = beatPulse,
                    musicEnergy = musicEnergy,
                    musicKick = musicKick,
                    musicSparkle = musicSparkle,
                    intensity = dynIntensity,
                    edgeDepthPx = dynEdgeDepth,
                    rimPx = dynRimPx,
                    palette = palette,
                ),
            )
        } else {
            val reactBeat = maxOf(beatPulse, musicKick, musicEnergy * 0.6f)
            val rightAlpha = perimeterSweepIntensity(0f, motionSec, reactBeat) * 0.40f * dynIntensity
            val bottomAlpha = perimeterSweepIntensity((PI * 0.5).toFloat(), motionSec, reactBeat) * 0.40f * dynIntensity
            val leftAlpha = perimeterSweepIntensity(PI.toFloat(), motionSec, reactBeat) * 0.40f * dynIntensity
            val topAlpha = perimeterSweepIntensity((-PI * 0.5).toFloat(), motionSec, reactBeat) * 0.40f * dynIntensity

            drawRect(Brush.verticalGradient(0f to palette.frameGlow.copy(alpha = topAlpha), 1f to Color.Transparent, startY = 0f, endY = dynEdgeDepth), size = Size(w, dynEdgeDepth))
            drawRect(Brush.verticalGradient(0f to Color.Transparent, 1f to palette.frameGlow.copy(alpha = bottomAlpha), startY = h - dynEdgeDepth, endY = h), topLeft = Offset(0f, h - dynEdgeDepth), size = Size(w, dynEdgeDepth))
            drawRect(Brush.horizontalGradient(0f to palette.frameGlow.copy(alpha = leftAlpha), 1f to Color.Transparent, startX = 0f, endX = dynEdgeDepth), size = Size(dynEdgeDepth, h))
            drawRect(Brush.horizontalGradient(0f to Color.Transparent, 1f to palette.frameGlow.copy(alpha = rightAlpha), startX = w - dynEdgeDepth, endX = w), topLeft = Offset(w - dynEdgeDepth, 0f), size = Size(dynEdgeDepth, h))

            val twoPi = (2.0 * PI).toFloat()
            val stops = Array(PERIMETER_SWEEP_STOPS + 1) { i ->
                val frac = i.toFloat() / PERIMETER_SWEEP_STOPS.toFloat()
                val phi = frac * twoPi
                val aspectAngle = atan2(sin(phi) / halfH, cos(phi) / halfW)
                val level = perimeterSweepIntensity(aspectAngle, motionSec, reactBeat)
                frac to palette.frameGlow.copy(alpha = (level * dynIntensity).coerceIn(0.02f, 0.94f))
            }
            val sweepBrush = Brush.sweepGradient(*stops, center = Offset(halfW, halfH))
            val inset = 0.8.dp.toPx()
            drawRoundRect(
                brush = sweepBrush,
                topLeft = Offset(inset, inset),
                size = Size((w - inset * 2f).coerceAtLeast(1f), (h - inset * 2f).coerceAtLeast(1f)),
                cornerRadius = CornerRadius(12.dp.toPx()),
                style = Stroke(width = (1.4f + 1.1f * musicKick).dp.toPx()),
            )
        }
    }
}

@Composable
private fun KineticLineStage(
    stream: KineticLineStream,
    isCurrentStream: Boolean,
    timeNow: () -> Long,
    motionNow: () -> Float,
    playing: Boolean,
    heroSp: TextUnit,
    stageMaxWidthDp: Float,
    isWideLandscape: Boolean,
    palette: KineticPalette,
    lightDriveNow: () -> Float,
    stageBlur: KineticStageBlurState,
    reduceMotion: Boolean,
    onSeek: ((Long) -> Unit)?,
) {
    val words = stream.words
    if (words.isEmpty()) return
    val rows = remember(stream) {
        stream.rows.ifEmpty { KineticChoreographer.splitWordsIntoRows(words, stream.lineIndex) }
    }
    if (rows.isEmpty()) return

    var activeWordIdx by remember(stream.lineIndex) {
        mutableIntStateOf(KineticChoreographer.activeWordIndexAt(words, timeNow()))
    }
    var activeRowIdx by remember(stream.lineIndex) {
        mutableIntStateOf(KineticChoreographer.activeRowIndexAt(rows, timeNow()))
    }
    var focusRowPos by remember(stream.lineIndex) { mutableFloatStateOf(activeRowIdx.toFloat()) }
    var rowSurge by remember(stream.lineIndex) { mutableFloatStateOf(if (reduceMotion) 0f else 0.7f) }
    val wordReveals = remember(stream.lineIndex) {
        val t0 = timeNow()
        Array(words.size) { idx ->
            val r0 = rows.getOrNull(activeRowIdx)
            val isRowStart = r0 != null && idx == r0.wordStartIndex
            mutableFloatStateOf(if (words[idx].startMs <= t0 || isRowStart) 1f else 0f)
        }
    }

    val isPlaying by rememberUpdatedState(playing)
    val isReduced by rememberUpdatedState(reduceMotion)
    val isCurrent by rememberUpdatedState(isCurrentStream)

    LaunchedEffect(stream.lineIndex) {
        var prevNanos = 0L
        while (isActive) {
            val nanos = withFrameNanos { it }
            val dt = if (prevNanos == 0L) 0f else ((nanos - prevNanos) / 1_000_000_000f).coerceIn(0f, 0.08f)
            prevNanos = nanos

            val now = timeNow()
            val targetWord = KineticChoreographer.activeWordIndexAt(words, now)
            val targetRow = KineticChoreographer.activeRowIndexAt(rows, now)

            if (targetRow != activeRowIdx) {
                val jumping = abs(targetRow - activeRowIdx) > 1
                activeRowIdx = targetRow
                if (!isReduced && !jumping && isCurrent) {
                    val sign = if (targetRow % 2 == 0) -1f else 1f
                    stageBlur.stageVxDp = sign * 14f
                    stageBlur.stageVyDp = -28f
                    stageBlur.stageRadial = 0.028f
                    rowSurge = 1f
                }
            }
            if (targetWord != activeWordIdx) {
                val sameRowPop = targetWord > activeWordIdx &&
                    targetWord - activeWordIdx == 1 &&
                    rows.getOrNull(targetRow)?.let { targetWord > it.wordStartIndex } == true
                activeWordIdx = targetWord
                if (!isReduced && sameRowPop && isCurrent) {
                    stageBlur.stageVxDp = -26f
                    stageBlur.stageVyDp = 2f
                    stageBlur.stageRadial = maxOf(stageBlur.stageRadial, 0.016f)
                    rowSurge = maxOf(rowSurge, 0.85f)
                }
            }

            val targetRowF = targetRow.toFloat()
            val rowGap = targetRowF - focusRowPos
            if (isReduced || abs(rowGap) > 1.85f) {
                focusRowPos = targetRowF
                if (isCurrent) stageBlur.clearStage()
            } else if (abs(rowGap) > 0.002f) {
                val stepDt = dt.coerceAtLeast(1f / 120f)
                focusRowPos += rowGap * (1f - exp(-stepDt * 16f))
                if (abs(targetRowF - focusRowPos) <= 0.003f) focusRowPos = targetRowF
            } else {
                focusRowPos = targetRowF
            }

            var revealsMoving = false
            val leadCutoff = now + 18L
            for (i in words.indices) {
                val curRow = rows.getOrNull(targetRow)
                val revealTarget = when {
                    i <= targetWord -> 1f
                    curRow != null && i in curRow.wordStartIndex until (curRow.wordStartIndex + curRow.words.size) &&
                        words[i].startMs <= leadCutoff -> 1f
                    else -> 0f
                }
                val curVal = wordReveals[i].floatValue
                if (isReduced || abs(targetRowF - focusRowPos) > 1.85f || (revealTarget == 0f && curVal > 0f && i > targetWord + 1)) {
                    wordReveals[i].floatValue = revealTarget
                } else if (abs(revealTarget - curVal) > 0.003f) {
                    val stepDt = dt.coerceAtLeast(1f / 120f)
                    val nextVal = curVal + (revealTarget - curVal) * (1f - exp(-stepDt * 23f))
                    wordReveals[i].floatValue = if (abs(revealTarget - nextVal) <= 0.004f) revealTarget else nextVal
                    revealsMoving = true
                } else {
                    wordReveals[i].floatValue = revealTarget
                }
            }

            if (rowSurge > 0.004f) {
                rowSurge *= exp(-dt * 7.5f)
                if (rowSurge <= 0.004f) rowSurge = 0f
            } else {
                rowSurge = 0f
            }
            if (isCurrent) stageBlur.decayStage(dt)

            val settled = focusRowPos == targetRowF && rowSurge == 0f && !revealsMoving
            if (!isPlaying && settled) {
                delay(PAUSED_POLL_MS)
                prevNanos = 0L
            }
        }
    }

    val focusRowReader = remember(stream.lineIndex) { { focusRowPos } }
    val rowSurgeReader = remember(stream.lineIndex) { { rowSurge } }
    val activeWordReader = remember(stream.lineIndex) { { activeWordIdx } }
    val activeRowReader = remember(stream.lineIndex) { { activeRowIdx } }

    val rowStepDp = if (isWideLandscape) {
        (heroSp.value * 1.18f).coerceIn(38f, 54f).dp
    } else {
        (heroSp.value * 1.48f).coerceIn(52f, 76f).dp
    }
    val winStart = (activeRowIdx - 2).coerceAtLeast(0)
    val winEnd = activeRowIdx.coerceIn(0, rows.lastIndex)

    val tapMod = if (onSeek != null) {
        Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
        ) {
            onSeek(words.getOrElse(activeWordIdx) { words.first() }.startMs)
        }
    } else {
        Modifier
    }

    Box(
        modifier = tapMod.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        for (r in winStart..winEnd) {
            key(r) {
                KineticPhraseRow(
                    row = rows[r],
                    wordReveals = wordReveals,
                    activeWordIdxNow = activeWordReader,
                    activeRowIdxNow = activeRowReader,
                    focusRowPosNow = focusRowReader,
                    rowSurgeNow = rowSurgeReader,
                    motionNow = motionNow,
                    rowStepDp = rowStepDp,
                    heroSp = heroSp,
                    stageMaxWidthDp = stageMaxWidthDp,
                    palette = palette,
                    lightDriveNow = lightDriveNow,
                    stageBlur = stageBlur,
                    reduceMotion = reduceMotion,
                )
            }
        }

        if (!stream.backgroundLine.isNullOrBlank() || !stream.gloss.isNullOrBlank()) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                if (!stream.backgroundLine.isNullOrBlank()) {
                    BasicText(
                        text = stream.backgroundLine,
                        style = TextStyle(
                            fontFamily = Serif,
                            fontStyle = FontStyle.Italic,
                            fontWeight = FontWeight.W500,
                            fontSize = (heroSp.value * 0.34f).coerceAtLeast(13f).sp,
                            color = palette.accent.copy(alpha = 0.72f),
                            textAlign = TextAlign.Center,
                        ),
                    )
                }
                if (!stream.gloss.isNullOrBlank()) {
                    BasicText(
                        text = stream.gloss,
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
    }
}

@Composable
private fun KineticPhraseRow(
    row: KineticRow,
    wordReveals: Array<androidx.compose.runtime.MutableFloatState>,
    activeWordIdxNow: () -> Int,
    activeRowIdxNow: () -> Int,
    focusRowPosNow: () -> Float,
    rowSurgeNow: () -> Float,
    motionNow: () -> Float,
    rowStepDp: Dp,
    heroSp: TextUnit,
    stageMaxWidthDp: Float,
    palette: KineticPalette,
    lightDriveNow: () -> Float,
    stageBlur: KineticStageBlurState,
    reduceMotion: Boolean,
) {
    val rowFocalLocal = remember(row) { pickRowFocalIndex(row.words) }
    val labels = remember(row) {
        row.words.map { w -> if (w.uppercase) w.text.uppercase() else w.text }
    }
    val rawMultipliers = remember(row, rowFocalLocal) {
        row.words.mapIndexed { j, w -> rowWordMultiplier(w, j, rowFocalLocal, row.words.size) }
    }
    val gapDp = remember(heroSp, row.words.size) {
        if (row.words.size >= 3) (heroSp.value * 0.24f).coerceIn(8f, 13f).dp
        else (heroSp.value * 0.30f).coerceIn(10f, 16f).dp
    }
    val estTotalWidthDp = remember(row, labels, rawMultipliers, heroSp, gapDp) {
        var sum = 0f
        labels.forEachIndexed { j, label ->
            val sp = heroSp.value * rawMultipliers[j]
            val iconRatio = 0.72f
            val iconW = if (row.words[j].symbol != null) sp * iconRatio + 7f else 0f
            val charWidthFactor = if (label.count(Char::isUpperCase) * 2 >= label.length) 0.72f else 0.62f
            sum += label.length * sp * charWidthFactor + iconW + 8f
        }
        sum + gapDp.value * (row.words.size - 1).coerceAtLeast(0)
    }
    val widthFit = (stageMaxWidthDp * 0.90f / estTotalWidthDp.coerceAtLeast(1f)).coerceIn(0.42f, 1f)
    val liftedAccent = remember(palette.frameGlow, palette.ink) {
        val lum = palette.frameGlow.luminance()
        when {
            lum < 0.24f -> lerp(palette.frameGlow, palette.ink, 0.42f)
            lum < 0.36f -> lerp(palette.frameGlow, palette.ink, 0.20f)
            else -> lerp(palette.frameGlow, Color.White, 0.14f)
        }
    }

    val haloModifier = if (!reduceMotion) {
        Modifier.drawBehind {
            val drive = lightDriveNow()
            val rel = row.rowIndex - focusRowPosNow()
            val focusWeight = (1f - abs(rel)).coerceIn(0f, 1f)
            if (drive > 0.02f && focusWeight > 0.05f) {
                val radius = maxOf(size.width * 0.42f, size.height * 1.4f) * (0.72f + 0.22f * drive)
                val alpha = ((0.09f + 0.16f * drive) * focusWeight).coerceAtMost(0.28f)
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to palette.frameGlow.copy(alpha = alpha),
                        1f to Color.Transparent,
                        center = Offset(size.width * 0.5f, size.height * 0.5f),
                        radius = radius,
                    ),
                    radius = radius,
                    center = Offset(size.width * 0.5f, size.height * 0.5f),
                )
            }
        }
    } else {
        Modifier
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                val focus = focusRowPosNow()
                val activeRow = activeRowIdxNow()
                val rel = row.rowIndex - focus
                val m = motionNow()

                val baseAlpha = when {
                    row.rowIndex > activeRow -> 0f
                    rel < -1f -> {
                        val outT = (-1f - rel).coerceIn(0f, 1f)
                        (1f - easeOutCubic(outT)) * 0.80f
                    }
                    rel < 0f -> 1f - 0.20f * (-rel).coerceIn(0f, 1f)
                    else -> (1f - rel * 0.45f).coerceIn(0f, 1f)
                }
                alpha = baseAlpha
                if (baseAlpha <= 0.004f) return@graphicsLayer

                val stepPx = rowStepDp.toPx()
                val baseY = if (rel >= -1f) {
                    rel * stepPx
                } else {
                    -stepPx + (rel + 1f) * (stepPx * 0.72f)
                }
                val heroFocus = (1f - abs(rel).coerceIn(0f, 1f))
                val enterUpPx = if (rel > 0.01f) rel * 18f.dp.toPx() else 0f
                val floatY = if (!reduceMotion) {
                    (sin(m * 2.1f + row.rowIndex * 1.15f) * 1.8f * heroFocus - 2.4f * rowSurgeNow() * heroFocus).dp.toPx()
                } else {
                    0f
                }
                translationY = baseY + enterUpPx + floatY

                val rowScale = if (reduceMotion) {
                    kineticRowScale(rel, 0f)
                } else {
                    kineticRowScale(rel, lightDriveNow()) + 0.045f * rowSurgeNow() * heroFocus
                }
                scaleX = rowScale
                scaleY = rowScale

                val tiltFactor = if (rel < -0.45f) 1.22f else 1f
                val sway = if (!reduceMotion) sin(m * 1.5f + row.rowIndex * 0.9f) * 0.55f * heroFocus else 0f
                rotationZ = row.tiltDeg * tiltFactor + sway
            }
            .then(haloModifier),
        contentAlignment = Alignment.Center,
    ) {
        val gapPx = with(LocalDensity.current) { gapDp.roundToPx() }
        val whipSlidePx = with(LocalDensity.current) { 26.dp.toPx() }
        val useLegacyGhost = !reduceMotion && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU

        Layout(
            content = {
                row.words.forEachIndexed { localIdx, word ->
                    val globalIdx = row.wordStartIndex + localIdx
                    val fontSize = (heroSp.value * rawMultipliers[localIdx] * widthFit).coerceAtLeast(16f).sp
                    val isFocal = localIdx == rowFocalLocal
                    val style = collageWordStyle(
                        word = word,
                        isFocal = isFocal,
                        rowSize = row.words.size,
                        fontSize = fontSize,
                        palette = palette,
                        liftedAccent = liftedAccent,
                    )
                    KineticCollageWord(
                        word = word,
                        labelText = labels[localIdx],
                        globalWordIdx = globalIdx,
                        rowWordCount = row.words.size,
                        isFocal = isFocal,
                        fontSize = fontSize,
                        style = style,
                        palette = palette,
                        wordRevealNow = { wordReveals.getOrNull(globalIdx)?.floatValue ?: 1f },
                        activeWordIdxNow = activeWordIdxNow,
                        lightDriveNow = lightDriveNow,
                        stageBlur = stageBlur,
                        useLegacyGhost = useLegacyGhost,
                        reduceMotion = reduceMotion,
                    )
                }
            },
        ) { measurables, constraints ->
            val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
            val placeables = measurables.map { it.measure(childConstraints) }
            val maxH = (placeables.maxOfOrNull { it.height } ?: 0).coerceAtLeast(1)

            layout(constraints.maxWidth, maxH) {
                var visW = 0f
                placeables.forEachIndexed { j, p ->
                    val rev = wordReveals.getOrNull(row.wordStartIndex + j)?.floatValue ?: 1f
                    visW += if (j == 0) p.width.toFloat() else (gapPx + p.width) * easeOutCubic(rev)
                }
                var xCursor = (constraints.maxWidth - visW) * 0.5f
                placeables.forEachIndexed { j, p ->
                    val rev = wordReveals.getOrNull(row.wordStartIndex + j)?.floatValue ?: 1f
                    if (rev > 0.004f) {
                        val whipOffset = if (j > 0 && !reduceMotion) (1f - easeOutCubic(rev)) * whipSlidePx else 0f
                        val yPos = (maxH - p.height) / 2
                        p.placeRelative((xCursor + whipOffset).roundToInt(), yPos)
                    }
                    xCursor += p.width + gapPx
                }
            }
        }
    }
}

@Composable
private fun KineticCollageWord(
    word: KineticWord,
    labelText: String,
    globalWordIdx: Int,
    rowWordCount: Int,
    isFocal: Boolean,
    fontSize: TextUnit,
    style: TextStyle,
    palette: KineticPalette,
    wordRevealNow: () -> Float,
    activeWordIdxNow: () -> Int,
    lightDriveNow: () -> Float,
    stageBlur: KineticStageBlurState,
    useLegacyGhost: Boolean,
    reduceMotion: Boolean,
) {
    val iconRatio = 0.72f
    val iconDp = (fontSize.value * iconRatio).coerceIn(15f, 38f).dp
    val secondaryTrail = lerp(palette.deepAccent, palette.frameGlow, 0.45f)
    val badgeSecondary = when (word.symbol) {
        KineticSymbol.Hundred -> Color(0xFFD93829)
        else -> palette.frameGlow
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = Modifier.graphicsLayer {
            val rev = wordRevealNow()
            if (rev <= 0.004f) {
                alpha = 0f
                return@graphicsLayer
            }
            val eased = easeOutCubic(rev)
            alpha = eased
            val isActive = globalWordIdx == activeWordIdxNow()
            val kickBump = if (isActive && !reduceMotion) 0.042f * lightDriveNow() else 0f
            val popScale = if (rowWordCount == 1 && !reduceMotion) {
                lerpFloat(1.16f, 1.0f, eased)
            } else {
                lerpFloat(0.84f, 1.0f, eased)
            }
            val s = popScale + kickBump
            scaleX = s
            scaleY = s
            val subtleMicroTilt = when {
                isFocal && rowWordCount > 1 -> if (globalWordIdx % 2 == 0) 0.9f else -0.7f
                word.role == KineticRole.SubItalic -> -1.4f
                else -> 0f
            }
            rotationZ = subtleMicroTilt
        },
    ) {
        if (word.symbol != null && !word.symbolAfter) {
            KineticSymbolBadge(
                symbol = word.symbol,
                tint = style.color,
                secondaryTint = badgeSecondary,
                modifier = Modifier.size(iconDp),
            )
            Spacer(Modifier.width(6.dp))
        }

        Box(contentAlignment = Alignment.Center) {
            if (useLegacyGhost) {
                LegacyMotionGhostText(
                    text = labelText,
                    style = style,
                    accent = palette.frameGlow,
                    mid = secondaryTrail,
                    deep = palette.deepAccent,
                    stageBlur = stageBlur,
                    isFocal = isFocal,
                )
            }

            BasicText(
                text = labelText,
                style = style,
                maxLines = 1,
                softWrap = false,
                modifier = if (word.underline && rowWordCount == 1) {
                    Modifier.drawBehind {
                        val y = size.height - 1.dp.toPx()
                        drawLine(
                            color = palette.frameGlow.copy(alpha = 0.88f),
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
            Spacer(Modifier.width(6.dp))
            KineticSymbolBadge(
                symbol = word.symbol,
                tint = style.color,
                secondaryTint = badgeSecondary,
                modifier = Modifier.size(iconDp),
            )
        }
    }
}

@Composable
private fun LegacyMotionGhostText(
    text: String,
    style: TextStyle,
    accent: Color,
    mid: Color,
    deep: Color,
    stageBlur: KineticStageBlurState,
    isFocal: Boolean,
) {
    BasicText(
        text = text,
        style = style.copy(color = accent, shadow = null),
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.graphicsLayer {
            val mag = motionBlurMagnitude(stageBlur.stageVxDp, stageBlur.stageVyDp, stageBlur.stageRadial) +
                stageBlur.phraseWhip * 24f
            if (mag < 2f || !isFocal) {
                alpha = 0f
                return@graphicsLayer
            }
            val drive = (mag / 32f).coerceIn(0f, 1f)
            alpha = 0.36f * drive
            translationX = (stageBlur.stageVxDp * 0.32f).dp.toPx()
            translationY = (stageBlur.stageVyDp * 0.32f).dp.toPx()
        },
    )
    BasicText(
        text = text,
        style = style.copy(color = lerp(mid, deep, 0.5f), shadow = null),
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.graphicsLayer {
            val mag = motionBlurMagnitude(stageBlur.stageVxDp, stageBlur.stageVyDp, stageBlur.stageRadial) +
                stageBlur.phraseWhip * 24f
            if (mag < 4f || !isFocal) {
                alpha = 0f
                return@graphicsLayer
            }
            val drive = (mag / 32f).coerceIn(0f, 1f)
            alpha = 0.20f * drive
            translationX = (stageBlur.stageVxDp * 0.62f).dp.toPx()
            translationY = (stageBlur.stageVyDp * 0.62f).dp.toPx()
        },
    )
}

private fun pickRowFocalIndex(words: List<KineticWord>): Int {
    if (words.size <= 1) return 0
    var bestIdx = words.lastIndex
    var bestScore = Int.MIN_VALUE
    words.forEachIndexed { idx, w ->
        val norm = KineticChoreographer.normalizeToken(w.text)
        val hasPunct = w.text.lastOrNull()?.let { it == '!' || it == '?' || it == ',' } == true
        val roleBonus = when (w.role) {
            KineticRole.Hero, KineticRole.AccentBox -> 14
            KineticRole.SubItalic -> 2
            KineticRole.Eyebrow -> 0
        }
        val punctBonus = if (hasPunct) 8 else 0
        val caseBonus = if (w.uppercase) 10 else 0
        val lenBonus = norm.length.coerceAtMost(8) * 2
        val laterBias = idx * 3
        val score = roleBonus + punctBonus + caseBonus + lenBonus + laterBias
        if (score > bestScore) {
            bestScore = score
            bestIdx = idx
        }
    }
    return bestIdx
}

private fun rowWordMultiplier(
    word: KineticWord,
    localIdx: Int,
    focalIdx: Int,
    rowSize: Int,
): Float {
    val len = word.text.length
    if (rowSize == 1) {
        return when {
            len <= 4 -> 1.18f
            len >= 10 -> 0.82f
            else -> 1.02f
        }
    }
    return when {
        localIdx == focalIdx -> when {
            len <= 4 -> 1.10f
            len >= 9 -> 0.84f
            else -> 0.98f
        }
        word.role == KineticRole.Eyebrow || len <= 2 -> 0.60f
        word.role == KineticRole.SubItalic -> 0.70f
        else -> 0.82f
    }
}

private fun collageWordStyle(
    word: KineticWord,
    isFocal: Boolean,
    rowSize: Int,
    fontSize: TextUnit,
    palette: KineticPalette,
    liftedAccent: Color,
): TextStyle {
    val shadow = Shadow(
        color = palette.frameGlow.copy(alpha = if (isFocal) 0.88f else 0.72f),
        offset = Offset.Zero,
        blurRadius = if (isFocal) 28f else 22f,
    )

    val (family, weight, style) = when {
        isFocal && word.face == KineticFace.SerifDisplay -> Triple(DisplaySerif, FontWeight.W700, FontStyle.Normal)
        isFocal -> Triple(Sans, FontWeight.W800, FontStyle.Normal)
        word.face == KineticFace.SerifItalic -> Triple(Serif, FontWeight.W600, FontStyle.Italic)
        word.face == KineticFace.ClassicSerif -> Triple(ClassicSerif, FontWeight.W500, FontStyle.Italic)
        else -> Triple(Sans, FontWeight.W700, FontStyle.Normal)
    }

    val textColor = when {
        rowSize == 1 || isFocal -> liftedAccent
        word.role == KineticRole.Eyebrow -> palette.ink.copy(alpha = 0.86f)
        word.role == KineticRole.SubItalic -> lerp(palette.ink, liftedAccent, 0.34f)
        else -> palette.ink.copy(alpha = 0.94f)
    }

    val letterSpacing = if (family == Sans) (-0.028).em else 0.01.em

    return TextStyle(
        color = textColor,
        fontFamily = family,
        fontWeight = weight,
        fontStyle = style,
        fontSize = fontSize,
        lineHeight = fontSize * 1.04f,
        letterSpacing = letterSpacing,
        textAlign = TextAlign.Center,
        shadow = shadow,
    )
}

private fun lerpFloat(a: Float, b: Float, t: Float): Float = a + (b - a) * t

@Composable
private fun IntroBeatCue(
    nextStartMs: Long,
    timeNow: () -> Long,
    glowColor: Color,
    heroSp: TextUnit,
    lightDriveNow: () -> Float,
) {
    val countdownAlpha: () -> Float = remember(nextStartMs) {
        {
            val remaining = (nextStartMs - timeNow()).coerceAtLeast(0L)
            if (remaining < 1500L) 0.45f + 0.45f * (1f - remaining / 1500f) else 0.45f
        }
    }
    InstrumentalPulseDots(
        timeNow = timeNow,
        glowColor = glowColor,
        alphaScaleNow = countdownAlpha,
        dotSize = (heroSp.value * 0.22f).coerceIn(7f, 11f).dp,
        lightDriveNow = lightDriveNow,
    )
}

@Composable
private fun InstrumentalPulseDots(
    timeNow: () -> Long,
    glowColor: Color,
    alphaScaleNow: () -> Float = { 0.65f },
    dotSize: Dp = 9.dp,
    lightDriveNow: () -> Float = { 0f },
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 0..2) {
            Canvas(Modifier.size(dotSize)) {
                val t = timeNow()
                val phase = (t % 1500L) / 1500f * (2f * PI).toFloat()
                val wave = 0.45f + 0.55f * ((sin(phase - i * 0.9f) + 1f) * 0.5f)
                val drive = lightDriveNow().coerceIn(0f, 1f)
                val alpha = (alphaScaleNow() * wave * (0.85f + 0.35f * drive)).coerceAtMost(0.98f)
                drawCircle(
                    color = glowColor.copy(alpha = alpha),
                    radius = (size.minDimension * 0.5f) * (1f + 0.42f * drive),
                )
            }
        }
    }
}

private fun easeOutCubic(t: Float): Float {
    val inv = 1f - t
    return 1f - inv * inv * inv
}
