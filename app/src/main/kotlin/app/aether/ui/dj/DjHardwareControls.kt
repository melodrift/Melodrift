package app.aether.ui.dj

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aether.core.designsystem.art.ArtTreatment
import app.aether.core.designsystem.art.TreatedArtwork
import app.aether.core.designsystem.component.LocalHaptics
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.theme.Corners
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Mono
import app.aether.core.designsystem.theme.Sans
import app.aether.core.model.Track
import app.aether.player.dj.DeckState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToLong
import kotlin.math.sin

private val KnobLabelStyle = TextStyle(
    fontFamily = Sans,
    fontSize = 8.5.sp,
    lineHeight = 10.sp,
    letterSpacing = 0.08.sp,
)

private val KnobReadoutStyle = TextStyle(
    fontFamily = Mono,
    fontSize = 8.5.sp,
    lineHeight = 10.sp,
)

/**
 * Hardware rotary knob with sweep arc, center-detent haptic feedback, vertical drag adjustment,
 * and double-tap instant reset.
 */
@Composable
fun RotaryDjKnob(
    label: String,
    value: Float,
    minValue: Float,
    maxValue: Float,
    defaultValue: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    bipolar: Boolean = false,
    accent: Color = Ink.White,
    knobSize: Dp = 42.dp,
    killed: Boolean = false,
    readoutText: String? = null,
) {
    val haptics = LocalHaptics.current
    val curValue by rememberUpdatedState(value)
    val curOnChange by rememberUpdatedState(onValueChange)
    var draggingValue by remember { mutableFloatStateOf(value) }
    var wasDetented by remember { mutableStateOf(abs(value - defaultValue) < 0.03f) }

    val fraction = ((value - minValue) / max(1e-4f, maxValue - minValue)).coerceIn(0f, 1f)
    val defaultFrac = ((defaultValue - minValue) / max(1e-4f, maxValue - minValue)).coerceIn(0f, 1f)

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(knobSize)
                .pointerInput(minValue, maxValue, defaultValue) {
                    detectTapGestures(
                        onDoubleTap = {
                            haptics.select()
                            curOnChange(defaultValue)
                        },
                    )
                }
                .pointerInput(minValue, maxValue, defaultValue) {
                    detectVerticalDragGestures(
                        onDragStart = {
                            draggingValue = curValue
                            wasDetented = abs(curValue - defaultValue) < 0.03f
                        },
                    ) { change, dragAmount ->
                        change.consume()
                        val range = maxValue - minValue
                        val delta = (-dragAmount / 120.dp.toPx()) * range
                        val nextRaw = (draggingValue + delta).coerceIn(minValue, maxValue)
                        draggingValue = nextRaw
                        val snapped = if (abs(nextRaw - defaultValue) < range * 0.025f) {
                            if (!wasDetented) {
                                haptics.tick()
                                wasDetented = true
                            }
                            defaultValue
                        } else {
                            wasDetented = false
                            nextRaw
                        }
                        curOnChange(snapped)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension * 0.42f
                val cx = size.width * 0.5f
                val cy = size.height * 0.5f
                val trackStroke = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)

                // Outer background track (-225 deg to +45 deg, 270 deg sweep)
                drawArc(
                    color = Ink.Hairline,
                    startAngle = 135f,
                    sweepAngle = 270f,
                    useCenter = false,
                    topLeft = Offset(cx - r, cy - r),
                    size = Size(r * 2f, r * 2f),
                    style = trackStroke,
                )

                val angleDeg = 135f + fraction * 270f
                val startDeg = if (bipolar) 135f + defaultFrac * 270f else 135f
                val sweep = angleDeg - startDeg
                val activeColor = if (killed) Ink.Dim else accent

                drawArc(
                    color = activeColor,
                    startAngle = startDeg,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = Offset(cx - r, cy - r),
                    size = Size(r * 2f, r * 2f),
                    style = trackStroke,
                )

                // Inner aluminum/obsidian knob body
                val bodyR = r * 0.72f
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color(0xFF1F1F22), Color(0xFF0B0B0C)),
                        center = Offset(cx, cy - bodyR * 0.25f),
                        radius = bodyR * 1.4f,
                    ),
                    radius = bodyR,
                    center = Offset(cx, cy),
                )
                drawCircle(Ink.Edge, radius = bodyR, center = Offset(cx, cy), style = Stroke(0.8.dp.toPx()))

                // White / colored indicator notch
                val rad = (angleDeg * PI / 180.0).toFloat()
                val p1 = Offset(cx + cos(rad) * (bodyR * 0.35f), cy + sin(rad) * (bodyR * 0.35f))
                val p2 = Offset(cx + cos(rad) * (bodyR * 0.92f), cy + sin(rad) * (bodyR * 0.92f))
                drawLine(if (killed) Ink.Dim else Ink.White, p1, p2, 2.dp.toPx(), StrokeCap.Round)
            }
        }
        Spacer(Modifier.height(2.dp))
        Txt(readoutText ?: label, if (readoutText != null) KnobReadoutStyle else KnobLabelStyle, color = if (killed) Ink.Dim else Ink.Grey, maxLines = 1)
    }
}

/**
 * Interactive vinyl jog platter spinning smoothly with audio playback speed and supporting
 * circular finger scratching.
 */
@Composable
fun VinylJogPlatter(
    deck: DeckState,
    posMs: Long,
    accent: Color,
    onScrubStart: () -> Unit,
    onScrubDelta: (Long) -> Unit,
    onScrubEnd: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 84.dp,
) {
    val curStart by rememberUpdatedState(onScrubStart)
    val curDelta by rememberUpdatedState(onScrubDelta)
    val curEnd by rememberUpdatedState(onScrubEnd)

    // 33.3 RPM = 200 degrees/sec
    val spinDeg = ((posMs / 1000.0) * 200.0).toFloat() % 360f

    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .pointerInput(deck.id, deck.durationMs) {
                if (deck.track == null || deck.durationMs <= 0L) return@pointerInput
                detectDragGestures(
                    onDragStart = { curStart() },
                    onDragEnd = { curEnd() },
                    onDragCancel = { curEnd() },
                ) { change, _ ->
                    change.consume()
                    val cx = this.size.width * 0.5f
                    val cy = this.size.height * 0.5f
                    val prev = change.previousPosition - Offset(cx, cy)
                    val cur = change.position - Offset(cx, cy)
                    val a1 = atan2(prev.y, prev.x)
                    val a2 = atan2(cur.y, cur.x)
                    var dAngle = a2 - a1
                    if (dAngle > PI.toFloat()) dAngle -= (2.0 * PI).toFloat()
                    if (dAngle < -PI.toFloat()) dAngle += (2.0 * PI).toFloat()
                    // 1 full revolution = 1800 ms of vinyl motion
                    val dMs = (dAngle / (2.0 * PI) * 1800.0).roundToLong()
                    curDelta(dMs)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize().graphicsLayer { rotationZ = spinDeg }) {
            val r = this.size.minDimension * 0.5f
            val center = Offset(this.size.width * 0.5f, this.size.height * 0.5f)
            // Outer dark vinyl disc
            drawCircle(Color(0xFF0A0A0B), radius = r, center = center)
            // Outer active slip-ring halo
            drawCircle(
                color = if (deck.isPlaying) accent else Ink.Edge,
                radius = r - 1.5.dp.toPx(),
                center = center,
                style = Stroke(if (deck.isPlaying) 1.6.dp.toPx() else 0.9.dp.toPx()),
            )
            // Subtle vinyl grooves
            for (frac in listOf(0.84f, 0.72f, 0.60f)) {
                drawCircle(Ink.Hairline, radius = r * frac, center = center, style = Stroke(0.7.dp.toPx()))
            }
            // Cue/spinner reference spoke
            drawLine(
                color = accent,
                start = Offset(center.x, center.y - r * 0.50f),
                end = Offset(center.x, center.y - r * 0.92f),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }

        // Rotating artwork center label
        val track = deck.track
        Box(
            Modifier
                .size(size * 0.44f)
                .graphicsLayer { rotationZ = spinDeg }
                .clip(CircleShape)
                .background(Color(0xFF151517))
                .border(0.8.dp, accent.copy(alpha = 0.6f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (track != null) {
                TreatedArtwork(track.artwork, ArtTreatment.Cover, Modifier.fillMaxSize(), sizeHintPx = 160)
            } else {
                Txt(deck.id.name, KnobLabelStyle, color = accent)
            }
            // Center spindle hole
            Box(Modifier.size(6.dp).clip(CircleShape).background(Ink.Black).border(0.5.dp, Ink.Edge, CircleShape))
        }
    }
}

/**
 * Hardware channel volume fader (`0f..1f`) with calibrated dB scale marks and double-tap full-open.
 */
@Composable
fun VerticalChannelFader(
    label: String,
    value: Float,
    accent: Color,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    val curVal by rememberUpdatedState(value)
    val curChange by rememberUpdatedState(onValueChange)
    var dragVal by remember { mutableFloatStateOf(value) }

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .width(38.dp)
                .height(106.dp)
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { haptics.select(); curChange(1f) })
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { dragVal = curVal },
                    ) { change, dragAmount ->
                        change.consume()
                        val trackH = max(1f, size.height.toFloat() - 22.dp.toPx())
                        val next = (dragVal - dragAmount / trackH).coerceIn(0f, 1f)
                        dragVal = next
                        curChange(next)
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val cx = size.width * 0.5f
                val padY = 12.dp.toPx()
                val usableH = size.height - padY * 2f

                // Scale hash ticks either side of groove
                for (i in 0..5) {
                    val y = padY + (usableH * i / 5f)
                    val tickW = if (i == 0 || i == 5) 8.dp.toPx() else 5.dp.toPx()
                    drawLine(Ink.Edge, Offset(cx - tickW - 4f, y), Offset(cx - 4f, y), 1f)
                    drawLine(Ink.Edge, Offset(cx + 4f, y), Offset(cx + tickW + 4f, y), 1f)
                }

                // Vertical fader slot
                drawRoundRect(
                    color = Color(0xFF141416),
                    topLeft = Offset(cx - 2.dp.toPx(), padY),
                    size = Size(4.dp.toPx(), usableH),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                )

                val thumbY = padY + (1f - value.coerceIn(0f, 1f)) * usableH
                // Lit level track beneath thumb
                drawLine(
                    color = accent.copy(alpha = 0.7f),
                    start = Offset(cx, size.height - padY),
                    end = Offset(cx, thumbY),
                    strokeWidth = 3.dp.toPx(),
                    cap = StrokeCap.Round,
                )

                // Hardware fader cap
                val capW = 28.dp.toPx()
                val capH = 16.dp.toPx()
                drawRoundRect(
                    color = Color(0xFF202024),
                    topLeft = Offset(cx - capW * 0.5f, thumbY - capH * 0.5f),
                    size = Size(capW, capH),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                )
                drawRoundRect(
                    color = accent.copy(alpha = 0.75f),
                    topLeft = Offset(cx - capW * 0.5f, thumbY - capH * 0.5f),
                    size = Size(capW, capH),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                    style = Stroke(1.dp.toPx()),
                )
                drawLine(Ink.White, Offset(cx - capW * 0.36f, thumbY), Offset(cx + capW * 0.36f, thumbY), 2.dp.toPx(), StrokeCap.Round)
            }
        }
        Spacer(Modifier.height(2.dp))
        Txt(label, KnobLabelStyle, color = Ink.Grey)
    }
}

/**
 * 12-segment vertical stereo Peak/RMS VU meter fed by real [DjIsolatorProcessor] audio output.
 */
@Composable
fun StereoVuMeter(
    peak: Float,
    rms: Float,
    modifier: Modifier = Modifier,
) {
    // Convert linear amplitude to logarithmic meter fill (range -36 dB..0 dB)
    val dbPeak = if (peak > 1e-4f) 20f * log10(peak) else -60f
    val dbRms = if (rms > 1e-4f) 20f * log10(rms) else -60f
    val peakNorm = ((dbPeak + 36f) / 36f).coerceIn(0f, 1f)
    val rmsNorm = ((dbRms + 36f) / 36f).coerceIn(0f, 1f)

    Canvas(modifier.width(8.dp).height(106.dp)) {
        val segCount = 12
        val gap = 2.dp.toPx()
        val segH = (size.height - gap * (segCount - 1)) / segCount
        val activePeakSeg = (peakNorm * segCount).toInt()
        val activeRmsSeg = (rmsNorm * segCount).toInt()
        for (i in 0 until segCount) {
            val fromBottom = i
            val y = size.height - (fromBottom + 1) * segH - fromBottom * gap
            val isClip = fromBottom >= segCount - 3
            val litPeak = fromBottom < activePeakSeg
            val litRms = fromBottom < activeRmsSeg
            val color = when {
                litRms && isClip -> Ink.Signal
                litPeak && isClip -> Ink.Signal.copy(alpha = 0.72f)
                litRms -> Ink.White
                litPeak -> Ink.White.copy(alpha = 0.55f)
                else -> Color(0xFF161618)
            }
            drawRoundRect(color, Offset(0f, y), Size(size.width, segH), CornerRadius(1.5.dp.toPx()))
        }
    }
}

/**
 * Heavy horizontal hardware Crossfader Rail (`-1f` = Deck A, `0f` = Center, `+1f` = Deck B).
 * Double-tap snaps to exact center `0f`.
 */
@Composable
fun CrossfaderRail(
    position: Float,
    accentA: Color,
    accentB: Color,
    autoBlendActive: Boolean,
    autoBlendProgress: Float,
    onPositionChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    val curPos by rememberUpdatedState(position)
    val curChange by rememberUpdatedState(onPositionChange)
    var dragPos by remember { mutableFloatStateOf(position) }
    var centered by remember { mutableStateOf(abs(position) < 0.03f) }

    Column(modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(36.dp)
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { haptics.select(); curChange(0f) })
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = {
                            dragPos = curPos
                            centered = abs(curPos) < 0.03f
                        },
                    ) { change, dragAmount ->
                        change.consume()
                        val usableW = max(1f, size.width.toFloat() - 44.dp.toPx())
                        val nextRaw = (dragPos + (dragAmount / usableW) * 2f).coerceIn(-1f, 1f)
                        dragPos = nextRaw
                        val snapped = if (abs(nextRaw) < 0.035f) {
                            if (!centered) {
                                haptics.tick()
                                centered = true
                            }
                            0f
                        } else {
                            centered = false
                            nextRaw
                        }
                        curChange(snapped)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val padX = 22.dp.toPx()
                val usableW = size.width - padX * 2f
                val cy = size.height * 0.5f

                // Scale ticks
                for (i in 0..8) {
                    val tx = padX + usableW * (i / 8f)
                    val center = i == 4
                    drawLine(
                        color = if (center) Ink.White.copy(alpha = 0.65f) else Ink.Hairline,
                        start = Offset(tx, cy - (if (center) 11.dp.toPx() else 6.dp.toPx())),
                        end = Offset(tx, cy + (if (center) 11.dp.toPx() else 6.dp.toPx())),
                        strokeWidth = if (center) 1.5f else 1f,
                    )
                }

                // Crossfader slot rail
                drawRoundRect(
                    color = Color(0xFF151518),
                    topLeft = Offset(padX, cy - 2.5.dp.toPx()),
                    size = Size(usableW, 5.dp.toPx()),
                    cornerRadius = CornerRadius(2.5.dp.toPx()),
                )

                val norm = ((position.coerceIn(-1f, 1f) + 1f) * 0.5f)
                val thumbX = padX + norm * usableW
                // Active energy bridge between active deck and fader handle
                val sideAccent = if (position <= 0f) accentA else accentB
                if (autoBlendActive) {
                    drawRoundRect(
                        color = Ink.White.copy(alpha = 0.45f),
                        topLeft = Offset(padX, cy - 2.5.dp.toPx()),
                        size = Size(usableW * autoBlendProgress.coerceIn(0f, 1f), 5.dp.toPx()),
                        cornerRadius = CornerRadius(2.5.dp.toPx()),
                    )
                }

                val capW = 34.dp.toPx()
                val capH = 26.dp.toPx()
                drawRoundRect(
                    color = Color(0xFF1D1D20),
                    topLeft = Offset(thumbX - capW * 0.5f, cy - capH * 0.5f),
                    size = Size(capW, capH),
                    cornerRadius = CornerRadius(6.dp.toPx()),
                )
                drawRoundRect(
                    color = sideAccent.copy(alpha = 0.8f),
                    topLeft = Offset(thumbX - capW * 0.5f, cy - capH * 0.5f),
                    size = Size(capW, capH),
                    cornerRadius = CornerRadius(6.dp.toPx()),
                    style = Stroke(1.2.dp.toPx()),
                )
                drawLine(Ink.White, Offset(thumbX, cy - capH * 0.34f), Offset(thumbX, cy + capH * 0.34f), 2.2.dp.toPx(), StrokeCap.Round)
            }
        }
    }
}
