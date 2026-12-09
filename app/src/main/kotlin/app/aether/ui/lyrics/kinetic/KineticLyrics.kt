package app.aether.ui.lyrics.kinetic

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
 * Kinetic typography lyrics stage: streams each lyric line through a continuous vertical
 * bottom → center-hero → top-eyebrow escalator with trailing vertical shutter-blur echoes,
 * tilted highlight cards, and inline imagery icons over an orbiting album-matched glow perimeter.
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
            if (curLine != activeLineIdx) activeLineIdx = curLine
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
            val settled = !isPlaying && beatPulse == 0f && audioEnvelope.energy == 0f && audioEnvelope.kick == 0f
            if (settled) {
                delay(PAUSED_POLL_MS)
                prevNanos = 0L
            }
        }
    }

    val activeStream = remember(streams, activeLineIdx) {
        if (activeLineIdx >= 0) streams.firstOrNull { it.lineIndex == activeLineIdx } else null
    }

    val timeReader = remember { { timeMs } }
    val motionReader = remember { { motionSec } }
    val discAngleReader = remember { { discAngle } }
    val beatReader = remember { { beatPulse } }
    val energyReader = remember { { musicEnergy } }
    val kickReader = remember { { musicKick } }
    val sparkleReader = remember { { musicSparkle } }
    val lightDriveReader = remember { { maxOf(beatPulse, musicKick * 0.92f, musicEnergy * 0.55f) } }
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

        // Apply fisheye strictly to the transparent text + glow layer so the orbiting perimeter glow stays sharp.
        Box(
            Modifier
                .fillMaxSize()
                .kineticFisheye(enabled = fisheye, strength = fisheyeStrength)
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
                        (
                            fadeIn(tween(130)) +
                                scaleIn(tween(170), initialScale = 0.86f)
                            ) togetherWith (
                            fadeOut(tween(150)) +
                                slideOutVertically(tween(160)) { -it / 5 } +
                                scaleOut(tween(160), targetScale = 0.92f)
                            ) using SizeTransform(clip = false)
                    }
                },
                contentAlignment = Alignment.Center,
                label = "kineticLineStage",
            ) { shownStream ->
                when {
                    shownStream != null -> KineticLineStage(
                        stream = shownStream,
                        timeNow = timeReader,
                        motionNow = motionReader,
                        playing = playing,
                        heroSp = heroSp,
                        stageMaxWidthDp = stageMaxWidthDp,
                        palette = palette,
                        lightDriveNow = lightDriveReader,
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
    timeNow: () -> Long,
    motionNow: () -> Float,
    playing: Boolean,
    heroSp: TextUnit,
    stageMaxWidthDp: Float,
    palette: KineticPalette,
    lightDriveNow: () -> Float,
    reduceMotion: Boolean,
    onSeek: ((Long) -> Unit)?,
) {
    val words = stream.words
    if (words.isEmpty()) return

    var activeIdx by remember(stream.lineIndex) {
        mutableIntStateOf(KineticChoreographer.activeWordIndexAt(words, timeNow()))
    }
    var focusPos by remember(stream.lineIndex) { mutableFloatStateOf(activeIdx.toFloat()) }
    var wordSurge by remember(stream.lineIndex) { mutableFloatStateOf(if (reduceMotion) 0f else 1f) }

    val isPlaying by rememberUpdatedState(playing)
    val isReduced by rememberUpdatedState(reduceMotion)

    LaunchedEffect(stream.lineIndex) {
        var prevNanos = 0L
        while (isActive) {
            val nanos = withFrameNanos { it }
            val dt = if (prevNanos == 0L) 0f else ((nanos - prevNanos) / 1_000_000_000f).coerceIn(0f, 0.08f)
            prevNanos = nanos

            val targetIdx = KineticChoreographer.activeWordIndexAt(words, timeNow())
            if (targetIdx != activeIdx) {
                activeIdx = targetIdx
                if (!isReduced) wordSurge = 1f
            }

            val targetF = targetIdx.toFloat()
            val gap = targetF - focusPos
            if (isReduced || abs(gap) > 1.85f) {
                focusPos = targetF
            } else if (abs(gap) > 0.002f) {
                val stepDt = dt.coerceAtLeast(1f / 120f)
                focusPos += gap * (1f - exp(-stepDt * 17f))
                if (abs(targetF - focusPos) <= 0.003f) focusPos = targetF
            } else {
                focusPos = targetF
            }

            if (wordSurge > 0.004f) {
                wordSurge *= exp(-dt * 6.0f)
            } else {
                wordSurge = 0f
            }

            val settled = focusPos == targetF && wordSurge == 0f
            if (!isPlaying && settled) {
                delay(PAUSED_POLL_MS)
                prevNanos = 0L
            }
        }
    }

    val focusReader = remember(stream.lineIndex) { { focusPos } }
    val surgeReader = remember(stream.lineIndex) { { wordSurge } }
    val activeIdxReader = remember(stream.lineIndex) { { activeIdx } }

    val slotStepDp = (heroSp.value * 1.48f).coerceIn(48f, 76f).dp
    val winStart = (activeIdx - 2).coerceAtLeast(0)
    val winEnd = (activeIdx + 2).coerceAtMost(words.lastIndex)

    val tapMod = if (onSeek != null) {
        Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
        ) {
            onSeek(words.getOrElse(activeIdx) { words.first() }.startMs)
        }
    } else {
        Modifier
    }

    Box(
        modifier = tapMod.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        for (i in winStart..winEnd) {
            key(i) {
                KineticEscalatorWord(
                    word = words[i],
                    wordIndex = i,
                    totalWords = words.size,
                    prevWordStartMs = if (i > 0) words[i - 1].startMs else stream.startMs,
                    activeIdxNow = activeIdxReader,
                    focusPosNow = focusReader,
                    surgeNow = surgeReader,
                    timeNow = timeNow,
                    motionNow = motionNow,
                    slotStepDp = slotStepDp,
                    heroSp = heroSp,
                    stageMaxWidthDp = stageMaxWidthDp,
                    palette = palette,
                    lightDriveNow = lightDriveNow,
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
private fun KineticEscalatorWord(
    word: KineticWord,
    wordIndex: Int,
    totalWords: Int,
    prevWordStartMs: Long,
    activeIdxNow: () -> Int,
    focusPosNow: () -> Float,
    surgeNow: () -> Float,
    timeNow: () -> Long,
    motionNow: () -> Float,
    slotStepDp: Dp,
    heroSp: TextUnit,
    stageMaxWidthDp: Float,
    palette: KineticPalette,
    lightDriveNow: () -> Float,
    reduceMotion: Boolean,
) {
    val labelText = if (word.uppercase) word.text.uppercase() else word.text
    val naturalHeroScale = when {
        word.text.length <= 4 -> 1.12f
        word.text.length >= 10 -> 0.80f
        else -> 0.96f
    }
    val hasSymbol = word.symbol != null
    val rawHeroSp = heroSp.value * naturalHeroScale
    val iconRatio = 0.78f
    val estWidthDp = (labelText.length * rawHeroSp * 0.68f) +
        (if (hasSymbol) rawHeroSp * iconRatio + 10f else 0f) + 28f
    val widthFit = (stageMaxWidthDp * 0.92f / estWidthDp.coerceAtLeast(1f)).coerceIn(0.42f, 1f)
    val fontSize = (rawHeroSp * widthFit).coerceAtLeast(18f).sp
    val iconDp = (fontSize.value * iconRatio).coerceIn(18f, 44f).dp

    val baseStyle = heroTextStyleFor(
        word = word,
        fontSize = fontSize,
        palette = palette,
    )

    val safeCardColor = if (palette.deepAccent.luminance() > 0.36f) {
        lerp(palette.deepAccent, Color.Black, 0.35f)
    } else {
        palette.deepAccent
    }
    val isCardEligible = word.role == KineticRole.AccentBox || (wordIndex == 0 && totalWords > 1 && word.text.length <= 9)

    val cardAlpha: () -> Float = remember(word, isCardEligible) {
        {
            if (!isCardEligible) {
                0f
            } else {
                val rel = wordIndex - focusPosNow()
                when {
                    wordIndex == 0 && totalWords > 1 -> (1f - ((-rel - 0.15f) / 0.55f).coerceIn(0f, 1f)) * 0.92f
                    wordIndex == totalWords - 1 -> (1f - ((-rel - 0.25f) / 0.5f).coerceIn(0f, 1f)) * 0.92f
                    rel >= 0.20f -> (((rel - 0.20f) / 0.45f).coerceIn(0f, 1f)) * 0.94f
                    else -> 0f
                }
            }
        }
    }

    val echoStrength: () -> Float = remember(word, reduceMotion) {
        {
            if (reduceMotion) {
                0f
            } else {
                val focus = focusPosNow()
                val rel = wordIndex - focus
                val absRel = abs(rel)
                if (absRel >= 0.95f || wordIndex > activeIdxNow()) {
                    0f
                } else {
                    val heroProximity = 1f - easeOutCubic((absRel / 0.95f).coerceIn(0f, 1f))
                    val surgeDrive = maxOf(surgeNow(), (absRel * 1.35f).coerceIn(0f, 0.90f))
                    val holdShimmer = if (word.hasEcho && absRel < 0.2f) {
                        0.18f + 0.08f * sin(motionNow() * 3.8f)
                    } else {
                        0f
                    }
                    (maxOf(surgeDrive, holdShimmer) * heroProximity).coerceIn(0f, 1f)
                }
            }
        }
    }

    val secondaryTrail = lerp(palette.deepAccent, palette.frameGlow, 0.45f)
    val badgeSecondary = when (word.symbol) {
        KineticSymbol.Hundred -> Color(0xFFD93829)
        else -> palette.frameGlow
    }

    Box(
        modifier = Modifier
            .graphicsLayer {
                val focus = focusPosNow()
                val rel = wordIndex - focus
                val active = activeIdxNow()
                val t = timeNow()
                val m = motionNow()

                val isNextTeaser = wordIndex == active + 1
                val preview = if (isNextTeaser) {
                    teaserProgress(word.startMs, prevWordStartMs, t)
                } else {
                    0f
                }

                val baseAlpha = when {
                    wordIndex > active + 1 -> 0f
                    isNextTeaser -> preview * 0.92f
                    rel < -1f -> {
                        val outT = (-1f - rel).coerceIn(0f, 1f)
                        (1f - easeOutCubic(outT)) * 0.78f
                    }
                    rel < 0f -> 1f - 0.22f * (-rel).coerceIn(0f, 1f)
                    else -> 1f
                }

                alpha = baseAlpha
                if (baseAlpha <= 0.004f) return@graphicsLayer

                val stepPx = slotStepDp.toPx()
                val baseY = if (rel >= -1f) {
                    rel * stepPx
                } else {
                    -stepPx + (rel + 1f) * (stepPx * 0.68f)
                }
                val enterSlideY = if (isNextTeaser) (1f - preview) * 16f.dp.toPx() else 0f
                val heroWeight = (1f - abs(rel).coerceIn(0f, 1f))
                val floatY = if (!reduceMotion) {
                    (sin(m * 2.2f + wordIndex * 0.95f) * 2.0f * heroWeight - 3.0f * surgeNow() * heroWeight).dp.toPx()
                } else {
                    0f
                }
                translationY = baseY + enterSlideY + floatY

                val s = if (reduceMotion) {
                    escalatorWordScale(rel, 0f)
                } else {
                    val kick = 0.055f * surgeNow() * heroWeight
                    escalatorWordScale(rel, lightDriveNow()) + kick
                }
                scaleX = s
                scaleY = s

                val pillWeight = cardAlpha()
                val tilt = if (word.tiltDeg != 0f) {
                    word.tiltDeg * pillWeight.coerceAtLeast(if (word.role == KineticRole.SubItalic) 0.5f else 0f)
                } else {
                    0f
                }
                val sway = if (!reduceMotion) sin(m * 1.6f + wordIndex * 0.8f) * 0.6f * heroWeight else 0f
                rotationZ = tilt + sway
            }
            .drawBehind {
                val cAlpha = cardAlpha()
                val drive = if (reduceMotion) 0f else lightDriveNow()
                if (cAlpha > 0.01f) {
                    val glowPadX = 4.dp.toPx()
                    val glowPadY = 3.dp.toPx()
                    drawRoundRect(
                        color = palette.frameGlow.copy(alpha = cAlpha * (0.20f + 0.16f * drive)),
                        topLeft = Offset(-glowPadX, -glowPadY),
                        size = Size(size.width + glowPadX * 2f, size.height + glowPadY * 2f),
                        cornerRadius = CornerRadius(10.dp.toPx()),
                    )
                    drawRoundRect(
                        color = safeCardColor.copy(alpha = cAlpha),
                        cornerRadius = CornerRadius(7.dp.toPx()),
                    )
                } else if (drive > 0.02f) {
                    val heroProx = (1f - abs(wordIndex - focusPosNow())).coerceIn(0f, 1f)
                    if (heroProx > 0.05f) {
                        val haloRadius = maxOf(size.width, size.height) * (0.56f + 0.16f * drive)
                        val haloAlpha = ((0.10f + 0.18f * drive) * heroProx).coerceAtMost(0.30f)
                        drawCircle(
                            brush = Brush.radialGradient(
                                0f to palette.frameGlow.copy(alpha = haloAlpha),
                                1f to Color.Transparent,
                                center = Offset(size.width * 0.5f, size.height * 0.5f),
                                radius = haloRadius,
                            ),
                            radius = haloRadius,
                            center = Offset(size.width * 0.5f, size.height * 0.5f),
                        )
                    }
                }
            }
            .padding(horizontal = 12.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (word.symbol != null && !word.symbolAfter) {
                KineticSymbolBadge(
                    symbol = word.symbol,
                    tint = palette.ink,
                    secondaryTint = badgeSecondary,
                    modifier = Modifier.size(iconDp),
                )
                Spacer(Modifier.width(8.dp))
            }

            Box(contentAlignment = Alignment.Center) {
                if (!reduceMotion) {
                    EchoGhostText(
                        text = labelText,
                        style = baseStyle,
                        accent = palette.frameGlow,
                        mid = secondaryTrail,
                        deep = palette.deepAccent,
                        strength = echoStrength,
                        motionNow = motionNow,
                    )
                }

                BasicText(
                    text = labelText,
                    style = baseStyle,
                    maxLines = 1,
                    softWrap = false,
                    modifier = if (word.underline) {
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
                Spacer(Modifier.width(8.dp))
                KineticSymbolBadge(
                    symbol = word.symbol,
                    tint = palette.ink,
                    secondaryTint = badgeSecondary,
                    modifier = Modifier.size(iconDp),
                )
            }
        }
    }
}

@Composable
private fun EchoGhostText(
    text: String,
    style: TextStyle,
    accent: Color,
    mid: Color,
    deep: Color,
    strength: () -> Float,
    motionNow: () -> Float,
) {
    // Three directional shutter-blur exposure copies trailing behind the upward Hero surge.
    BasicText(
        text = text,
        style = style.copy(color = accent, shadow = null),
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.graphicsLayer {
            val s = strength()
            if (s <= 0.02f) {
                alpha = 0f
                return@graphicsLayer
            }
            val shimmer = sin(motionNow() * 4.4f)
            alpha = 0.44f * s
            translationY = (9f * s).dp.toPx()
            translationX = (-2.6f * s + 1.2f * shimmer).dp.toPx()
            val sc = 1f - 0.04f * s
            scaleX = sc
            scaleY = sc
        },
    )
    BasicText(
        text = text,
        style = style.copy(color = mid, shadow = null),
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.graphicsLayer {
            val s = strength()
            if (s <= 0.02f) {
                alpha = 0f
                return@graphicsLayer
            }
            val shimmer = cos(motionNow() * 3.9f)
            alpha = 0.28f * s
            translationY = (19f * s).dp.toPx()
            translationX = (3.4f * s + 1.4f * shimmer).dp.toPx()
            val sc = 1f - 0.10f * s
            scaleX = sc
            scaleY = sc
        },
    )
    BasicText(
        text = text,
        style = style.copy(color = deep, shadow = null),
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.graphicsLayer {
            val s = strength()
            if (s <= 0.02f) {
                alpha = 0f
                return@graphicsLayer
            }
            alpha = 0.16f * s
            translationY = (29f * s).dp.toPx()
            translationX = (-2.0f * s).dp.toPx()
            val sc = 1f - 0.16f * s
            scaleX = sc
            scaleY = sc
        },
    )
}

private fun heroTextStyleFor(
    word: KineticWord,
    fontSize: TextUnit,
    palette: KineticPalette,
): TextStyle {
    val shadow = Shadow(
        color = palette.frameGlow.copy(alpha = 0.86f),
        offset = Offset.Zero,
        blurRadius = 30f,
    )

    val (family, weight, style) = when (word.face) {
        KineticFace.SansBlack -> Triple(Sans, FontWeight.W800, FontStyle.Normal)
        KineticFace.SansBold -> Triple(Sans, FontWeight.W700, FontStyle.Normal)
        KineticFace.SerifItalic -> Triple(Serif, FontWeight.W600, FontStyle.Italic)
        KineticFace.SerifDisplay -> Triple(DisplaySerif, FontWeight.W700, FontStyle.Normal)
        KineticFace.ClassicSerif -> Triple(ClassicSerif, FontWeight.W400, FontStyle.Italic)
    }

    val tintMix = if (palette.frameGlow.luminance() > 0.34f) 0.42f else 0.18f
    val textColor = when (word.role) {
        KineticRole.Hero -> lerp(palette.ink, palette.frameGlow, tintMix * 0.7f)
        KineticRole.Eyebrow -> lerp(palette.ink, palette.frameGlow, tintMix)
        KineticRole.SubItalic -> palette.ink.copy(alpha = 0.94f)
        KineticRole.AccentBox -> palette.ink
    }

    val letterSpacing = if (word.face == KineticFace.SansBlack || word.face == KineticFace.SansBold) (-0.025).em else 0.01.em

    return TextStyle(
        color = textColor,
        fontFamily = family,
        fontWeight = weight,
        fontStyle = style,
        fontSize = fontSize,
        lineHeight = fontSize * 1.05f,
        letterSpacing = letterSpacing,
        textAlign = TextAlign.Center,
        shadow = shadow,
    )
}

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

private fun teaserProgress(wordStartMs: Long, prevWordStartMs: Long, nowMs: Long): Float {
    val gapMs = (wordStartMs - prevWordStartMs).coerceAtLeast(0L)
    val leadMs = if (gapMs <= 500L) (gapMs * 0.85f).toLong().coerceAtLeast(120L) else 340L
    val remaining = (wordStartMs - nowMs).coerceAtLeast(0L)
    val linear = (1f - remaining.toFloat() / leadMs.toFloat()).coerceIn(0f, 1f)
    return easeOutCubic(linear)
}

private fun easeOutCubic(t: Float): Float {
    val inv = 1f - t
    return 1f - inv * inv * inv
}
