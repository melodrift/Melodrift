package app.aether.ui.dj

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aether.core.designsystem.component.LocalHaptics
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.component.quietClick
import app.aether.core.designsystem.glass.GlassWeight
import app.aether.core.designsystem.glass.liquidGlass
import app.aether.core.designsystem.theme.Corners
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Mono
import app.aether.player.dj.DeckId
import app.aether.player.dj.DeckState
import app.aether.player.dj.DjMath
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val BassColor = Ink.Signal
private val MidColor = Color(0xFFEBEBEB)
private val HighColor = Color(0xFF7FD4FF)
private val CueGold = Color(0xFFFFB340)
private val LoopFill = Color(0x28FFFFFF)
private val HotCueColors = listOf(
    Color(0xFFFF3B30),
    Color(0xFFFFFFFF),
    Color(0xFF7FD4FF),
    Color(0xFFFFB340),
)

private val TelemetryMono = TextStyle(
    fontFamily = Mono,
    fontSize = 10.sp,
    lineHeight = 12.sp,
    letterSpacing = 0.04.sp,
)

/**
 * Stacked dual-deck 60-120 fps parallel scrolling 3-band waveforms with beat-grid overlays,
 * hot cues, active loops, full-track overview scrub bars, and live sub-beat phase meter.
 */
@Composable
fun ParallelWaveforms(
    deckA: DeckState,
    deckB: DeckState,
    masterDeck: DeckId,
    harmonicRelation: String,
    beatDeltaBpm: Double,
    onScrubStart: (DeckId) -> Unit,
    onScrubDelta: (DeckId, Long) -> Unit,
    onScrubEnd: (DeckId) -> Unit,
    onSeek: (DeckId, Long) -> Unit,
    onAlignPhase: (DeckId) -> Unit,
    modifier: Modifier = Modifier,
) {
    var frameNanos by remember { mutableLongStateOf(System.nanoTime()) }
    val anyPlaying = deckA.isPlaying || deckB.isPlaying
    LaunchedEffect(anyPlaying, deckA.clock, deckB.clock) {
        if (!anyPlaying) {
            frameNanos = System.nanoTime()
            return@LaunchedEffect
        }
        while (true) {
            withFrameNanos { frameNanos = it }
        }
    }

    val posAMs = deckA.clock.positionAt(frameNanos, deckA.durationMs)
    val posBMs = deckB.clock.positionAt(frameNanos, deckB.durationMs)

    val master = if (masterDeck == DeckId.A) deckA else deckB
    val slave = if (masterDeck == DeckId.A) deckB else deckA
    val masterPos = if (masterDeck == DeckId.A) posAMs else posBMs
    val slavePos = if (masterDeck == DeckId.A) posBMs else posAMs
    val phaseError = if (master.analyzedBpm > 0.0 && slave.analyzedBpm > 0.0) {
        DjMath.phaseOffsetBeats(
            masterBpm = master.analyzedBpm,
            masterFirstBeatSec = master.firstBeatSec,
            masterPosSec = masterPos / 1000.0,
            slaveBpm = slave.analyzedBpm,
            slaveFirstBeatSec = slave.firstBeatSec,
            slavePosSec = slavePos / 1000.0,
        )
    } else 0.0

    Column(
        modifier
            .fillMaxWidth()
            .liquidGlass(Corners.Medium, GlassWeight.Pane)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        OverviewWaveformStrip(
            deck = deckA,
            posMs = posAMs,
            accent = Ink.White,
            onSeek = { onSeek(DeckId.A, it) },
        )

        ScrollingWaveformLane(
            deck = deckA,
            posMs = posAMs,
            accent = Ink.White,
            tag = "A",
            isMaster = masterDeck == DeckId.A,
            onScrubStart = { onScrubStart(DeckId.A) },
            onScrubDelta = { onScrubDelta(DeckId.A, it) },
            onScrubEnd = { onScrubEnd(DeckId.A) },
        )

        BeatPhaseAlignmentBar(
            phaseError = phaseError,
            bothReady = deckA.analyzedBpm > 0.0 && deckB.analyzedBpm > 0.0,
            harmonicRelation = harmonicRelation,
            beatDeltaBpm = beatDeltaBpm,
            onSnapPhase = { onAlignPhase(if (masterDeck == DeckId.A) DeckId.B else DeckId.A) },
        )

        ScrollingWaveformLane(
            deck = deckB,
            posMs = posBMs,
            accent = Ink.Signal,
            tag = "B",
            isMaster = masterDeck == DeckId.B,
            onScrubStart = { onScrubStart(DeckId.B) },
            onScrubDelta = { onScrubDelta(DeckId.B, it) },
            onScrubEnd = { onScrubEnd(DeckId.B) },
        )

        OverviewWaveformStrip(
            deck = deckB,
            posMs = posBMs,
            accent = Ink.Signal,
            onSeek = { onSeek(DeckId.B, it) },
        )
    }
}

@Composable
private fun ScrollingWaveformLane(
    deck: DeckState,
    posMs: Long,
    accent: Color,
    tag: String,
    isMaster: Boolean,
    onScrubStart: () -> Unit,
    onScrubDelta: (Long) -> Unit,
    onScrubEnd: () -> Unit,
) {
    val curStart by rememberUpdatedState(onScrubStart)
    val curDelta by rememberUpdatedState(onScrubDelta)
    val curEnd by rememberUpdatedState(onScrubEnd)

    Box(
        Modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(Corners.Small)
            .background(Color(0xFF060606))
            .border(0.5.dp, if (isMaster) accent.copy(alpha = 0.45f) else Ink.Hairline, Corners.Small)
            .pointerInput(deck.id, deck.durationMs) {
                if (deck.track == null || deck.durationMs <= 0L) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { curStart() },
                    onDragEnd = { curEnd() },
                    onDragCancel = { curEnd() },
                ) { change, dragAmount ->
                    change.consume()
                    val visibleMs = WINDOW_SECONDS * 1000.0
                    val deltaMs = (-dragAmount / max(1f, size.width.toFloat()) * visibleMs).roundToLong()
                    curDelta(deltaMs)
                }
            },
    ) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val midY = h * 0.5f
            val playheadX = w * PLAYHEAD_ANCHOR
            val pxPerSec = w / WINDOW_SECONDS
            val posSec = posMs / 1000.0
            val durSec = max(1.0, deck.durationMs / 1000.0)

            // Active loop window overlay
            if (deck.loop.active && deck.loop.endMs > deck.loop.startMs) {
                val x1 = (playheadX + (deck.loop.startMs / 1000.0 - posSec) * pxPerSec).toFloat()
                val x2 = (playheadX + (deck.loop.endMs / 1000.0 - posSec) * pxPerSec).toFloat()
                val left = max(0f, x1)
                val right = min(w, x2)
                if (right > left) {
                    drawRect(LoopFill, topLeft = Offset(left, 0f), size = Size(right - left, h))
                    drawLine(Ink.White.copy(alpha = 0.7f), Offset(left, 0f), Offset(left, h), 1.5f)
                    drawLine(Ink.White.copy(alpha = 0.7f), Offset(right, 0f), Offset(right, h), 1.5f)
                }
            }

            // 3-band mirrored waveform bins across visible window
            val bands = deck.waveform
            if (bands != null && bands.low.isNotEmpty()) {
                val bins = bands.low.size
                val barWidth = max(2f, w / 160f)
                val halfMax = h * 0.44f
                var x = 0f
                while (x < w) {
                    val tSec = posSec + (x - playheadX) / pxPerSec
                    if (tSec in 0.0..durSec) {
                        val bin = ((tSec / durSec) * bins).toInt().coerceIn(0, bins - 1)
                        val lo = bands.low[bin].coerceIn(0f, 1f)
                        val mi = bands.mid[bin].coerceIn(0f, 1f)
                        val hi = bands.high[bin].coerceIn(0f, 1f)
                        val peak = max(lo, max(mi, hi)).coerceAtLeast(0.05f)
                        val dim = if (x < playheadX) 0.45f else 1f
                        // Draw dominant layered frequency bands cleanly
                        val bassH = max(1.5f, lo * halfMax * 0.92f)
                        val midH = max(1.5f, mi * halfMax * 0.96f)
                        val highH = max(1.5f, hi * halfMax)
                        if (highH >= midH * 0.65f) {
                            drawLine(HighColor.copy(alpha = 0.75f * dim), Offset(x, midY - highH), Offset(x, midY + highH), barWidth * 0.75f, StrokeCap.Butt)
                        }
                        if (midH >= bassH * 0.55f) {
                            drawLine(MidColor.copy(alpha = 0.88f * dim), Offset(x, midY - midH), Offset(x, midY + midH), barWidth * 0.82f, StrokeCap.Butt)
                        }
                        drawLine(BassColor.copy(alpha = 0.95f * dim), Offset(x, midY - bassH), Offset(x, midY + bassH), barWidth * 0.88f, StrokeCap.Butt)
                        if (peak < 0.08f) {
                            drawLine(Ink.Hairline, Offset(x, midY - 1f), Offset(x, midY + 1f), barWidth * 0.8f)
                        }
                    }
                    x += barWidth + 0.8f
                }
            } else {
                // Subtle baseline when empty or still decoding
                drawLine(Ink.Hairline, Offset(0f, midY), Offset(w, midY), 1f)
            }

            // Deterministic Beat Grid & Downbeats
            if (deck.analyzedBpm in 40.0..220.0) {
                val beatSec = 60.0 / deck.analyzedBpm
                val startVisSec = posSec - playheadX / pxPerSec
                val endVisSec = posSec + (w - playheadX) / pxPerSec
                val firstIdx = floor((startVisSec - deck.firstBeatSec) / beatSec).toInt()
                val lastIdx = floor((endVisSec - deck.firstBeatSec) / beatSec).toInt() + 1
                for (i in firstIdx..lastIdx) {
                    val bt = deck.firstBeatSec + i * beatSec
                    if (bt < 0.0 || bt > durSec) continue
                    val bx = (playheadX + (bt - posSec) * pxPerSec).toFloat()
                    if (bx !in 0f..w) continue
                    val isDownbeat = ((i % 4) + 4) % 4 == 0
                    drawLine(
                        color = if (isDownbeat) Ink.White.copy(alpha = 0.62f) else Ink.White.copy(alpha = 0.18f),
                        start = Offset(bx, if (isDownbeat) 0f else h * 0.2f),
                        end = Offset(bx, if (isDownbeat) h else h * 0.8f),
                        strokeWidth = if (isDownbeat) 1.5f else 0.8f,
                    )
                }
            }

            // CUE point marker
            if (deck.cuePointMs > 0L || deck.track != null) {
                val cx = (playheadX + (deck.cuePointMs / 1000.0 - posSec) * pxPerSec).toFloat()
                if (cx in 0f..w) {
                    drawLine(CueGold, Offset(cx, 0f), Offset(cx, h), 1.8f)
                }
            }

            // Hot Cue flags 1..4
            deck.hotCues.values.forEach { hc ->
                val hx = (playheadX + (hc.positionMs / 1000.0 - posSec) * pxPerSec).toFloat()
                if (hx in 0f..w) {
                    val col = HotCueColors[hc.slot % HotCueColors.size]
                    drawLine(col, Offset(hx, 0f), Offset(hx, h), 1.8f)
                    val flag = Path().apply {
                        moveTo(hx, 0f)
                        lineTo(hx + 7f, 0f)
                        lineTo(hx, 7f)
                        close()
                    }
                    drawPath(flag, col)
                }
            }

            // Center Playhead needle
            drawLine(accent, Offset(playheadX, 0f), Offset(playheadX, h), 2.2.dp.toPx())
        }

        Row(
            Modifier
                .align(Alignment.TopStart)
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Txt(
                text = if (isMaster) "$tag · M" else tag,
                style = TelemetryMono,
                color = accent,
            )
            if (deck.isAnalysing) {
                Spacer(Modifier.width(6.dp))
                Txt("DSP…", TelemetryMono, color = Ink.Dim)
            }
        }

        if (deck.track == null) {
            Txt(
                text = "Tap LOAD on Deck $tag",
                style = TelemetryMono,
                color = Ink.Dim,
                modifier = Modifier.align(Alignment.Center),
            )
        }
    }
}

@Composable
private fun OverviewWaveformStrip(
    deck: DeckState,
    posMs: Long,
    accent: Color,
    onSeek: (Long) -> Unit,
) {
    val curSeek by rememberUpdatedState(onSeek)
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(Corners.Small)
            .background(Color(0xFF0A0A0A))
            .pointerInput(deck.id, deck.durationMs) {
                if (deck.track == null || deck.durationMs <= 0L) return@pointerInput
                detectTapGestures { offset ->
                    val frac = (offset.x / max(1f, size.width.toFloat())).coerceIn(0f, 1f)
                    curSeek((frac * deck.durationMs).roundToLong())
                }
            },
    ) {
        val w = size.width
        val h = size.height
        val bands = deck.waveform
        val dur = max(1L, deck.durationMs)
        val fracPos = (posMs.toFloat() / dur).coerceIn(0f, 1f)

        if (bands != null && bands.low.isNotEmpty()) {
            val step = max(1, bands.low.size / max(1, (w / 2.2f).roundToInt()))
            val count = bands.low.size
            var idx = 0
            while (idx < count) {
                val x = (idx.toFloat() / count) * w
                val amp = max(bands.low[idx], max(bands.mid[idx], bands.high[idx])).coerceIn(0.08f, 1f)
                val barH = amp * h
                val col = when {
                    bands.low[idx] >= bands.mid[idx] && bands.low[idx] >= bands.high[idx] -> BassColor
                    bands.high[idx] > bands.mid[idx] * 0.9f -> HighColor
                    else -> MidColor
                }
                val alpha = if (idx.toFloat() / count <= fracPos) 0.42f else 0.85f
                drawLine(col.copy(alpha = alpha), Offset(x, h - barH), Offset(x, h), 1.8f)
                idx += step
            }
        }

        if (deck.loop.active && deck.durationMs > 0L) {
            val lx1 = (deck.loop.startMs.toFloat() / dur) * w
            val lx2 = (deck.loop.endMs.toFloat() / dur) * w
            drawRect(Ink.White.copy(alpha = 0.25f), Offset(lx1, 0f), Size((lx2 - lx1).coerceAtLeast(2f), h))
        }

        deck.hotCues.values.forEach { hc ->
            val hx = (hc.positionMs.toFloat() / dur) * w
            drawLine(HotCueColors[hc.slot % HotCueColors.size], Offset(hx, 0f), Offset(hx, h), 1.5f)
        }

        val px = fracPos * w
        drawLine(accent, Offset(px, 0f), Offset(px, h), 2f)
    }
}

@Composable
private fun BeatPhaseAlignmentBar(
    phaseError: Double,
    bothReady: Boolean,
    harmonicRelation: String,
    beatDeltaBpm: Double,
    onSnapPhase: () -> Unit,
) {
    val haptics = LocalHaptics.current
    val locked = bothReady && abs(phaseError) <= 0.045
    Row(
        Modifier
            .fillMaxWidth()
            .height(20.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        val compatText = when {
            harmonicRelation.isNotBlank() && abs(beatDeltaBpm) > 0.05 ->
                "$harmonicRelation · ${if (beatDeltaBpm >= 0) "+" else ""}${"%.1f".format(beatDeltaBpm)} BPM"
            harmonicRelation.isNotBlank() -> harmonicRelation
            bothReady -> if (locked) "Phase Lock" else "Manual Beatmatch"
            else -> "Dual Deck Phase"
        }
        Txt(
            text = compatText,
            style = TelemetryMono,
            color = if (locked) Ink.White else Ink.Grey,
            maxLines = 1,
        )

        // Interactive phase meter pill (tap to snap slave beat grid into phase lock!)
        Row(
            Modifier
                .clip(Corners.Pill)
                .quietClick { haptics.tick(); onSnapPhase() }
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Canvas(Modifier.width(74.dp).height(10.dp)) {
                val w = size.width
                val h = size.height
                val cx = w * 0.5f
                drawLine(Ink.Edge, Offset(2f, h * 0.5f), Offset(w - 2f, h * 0.5f), 1.2f)
                drawLine(Ink.White.copy(alpha = 0.65f), Offset(cx, 1f), Offset(cx, h - 1f), 1.5f)
                if (bothReady) {
                    val needleX = cx + (phaseError.coerceIn(-0.5, 0.5) * 2.0 * (w * 0.44)).toFloat()
                    val dotCol = if (locked) Ink.White else Ink.Signal
                    drawCircle(dotCol, radius = if (locked) 4.dp.toPx() else 3.2.dp.toPx(), center = Offset(needleX, h * 0.5f))
                }
            }
            Spacer(Modifier.width(6.dp))
            Txt(
                text = if (locked) "LOCK" else "ALIGN",
                style = TelemetryMono,
                color = if (locked) Ink.White else Ink.Dim,
            )
        }
    }
}

private const val WINDOW_SECONDS = 8.5f
private const val PLAYHEAD_ANCHOR = 0.28f
