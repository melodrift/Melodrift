package app.aether.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.automix.AiApiCheckState
import app.aether.automix.DjRemixStyle
import app.aether.automix.DjTelemetry
import app.aether.automix.MixDeck
import app.aether.automix.MixTransitionView
import app.aether.player.AutomixState
import app.aether.ui.common.AiApiConfigDialogs
import app.aether.ui.common.AiApiConfigSection
import app.aether.ui.common.LocalContainer
import app.aether.ui.common.rememberAiApiEditorState
import app.aether.core.designsystem.component.GlassButton
import app.aether.core.designsystem.component.GlassPill
import app.aether.core.designsystem.component.GlassSegments
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.Strapline
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.glass.GlassWeight
import app.aether.core.designsystem.glass.liquidGlass
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Space
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.PlaybackState
import app.aether.core.model.Track
import app.aether.ui.LocalActions
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Interactive AI DJ console sheet opened from Now Playing: shows dual-deck BPM/Camelot/vocal
 * telemetry, live 3-band blend waveforms, mixing style switcher, immediate Mix Now trigger,
 * and similar-song BPM/key queue builders. Pure #000000 AMOLED surface with Designsystem glass.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AiDjRemixSheet(
    state: PlaybackState,
    open: Boolean,
    onDismiss: () -> Unit,
) {
    val actions = LocalActions.current
    val container = LocalContainer.current
    val scope = rememberCoroutineScope()

    DisposableEffect(open) {
        actions.playback.setMixViewOpen(open)
        onDispose { if (open) actions.playback.setMixViewOpen(false) }
    }

    val automix by actions.automix.collectAsStateWithLifecycle()
    val styleKey by actions.djRemixStyle.collectAsStateWithLifecycle()
    val lCutRemix by actions.lCutRemix.collectAsStateWithLifecycle()
    val activeStyle = remember(styleKey) { DjRemixStyle.fromKey(styleKey) }
    val telemetry by actions.playback.djTelemetry.collectAsStateWithLifecycle()
    val liveMix by actions.playback.smartMixView.collectAsStateWithLifecycle()
    val previewMix by actions.playback.smartMixPreview.collectAsStateWithLifecycle()
    val mixProgress by actions.playback.smartMixProgress.collectAsStateWithLifecycle()
    val aiApiConnected by AutomixState.aiApiConnected.collectAsStateWithLifecycle()
    val aiApiProvider by AutomixState.aiApiProvider.collectAsStateWithLifecycle()
    val aiApiCheck by AutomixState.aiApiCheck.collectAsStateWithLifecycle()
    val aiMergePlanning by AutomixState.aiMergePlanning.collectAsStateWithLifecycle()
    val aiCueHint by AutomixState.aiCueHint.collectAsStateWithLifecycle()
    val aiDjNote by AutomixState.aiDjNote.collectAsStateWithLifecycle()

    val visualMix = liveMix ?: previewMix
    val currentTrack = state.current
    val nextTrack = state.upcoming.firstOrNull()
    val activeCueHint = aiCueHint?.takeIf {
        currentTrack != null && nextTrack != null &&
            it.outTrackId == currentTrack.id.value && it.inTrackId == nextTrack.id.value
    }
    var buildingMix by remember { mutableStateOf(false) }
    var showApiSetup by remember { mutableStateOf(false) }
    val aiApiEditor = rememberAiApiEditorState()

    val subtitle = when {
        state.bitPerfect -> "Bit-perfect USB DAC bypass active"
        !automix -> "Enable Automix to beatmatch and blend songs"
        telemetry.mixing -> "MIXING LIVE · ${telemetry.strategyLabel}"
        !aiDjNote.isNullOrBlank() -> "${aiDjNote} · ${telemetry.strategyLabel}"
        telemetry.strategyLabel.isNotBlank() -> telemetry.strategyLabel
        else -> "BeatThis Neural + UMX · Instant L-Cut"
    }

    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Space.edge)
            .padding(top = 6.dp, bottom = 28.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt("AI DJ Remix", Type.Display)
                Spacer(Modifier.height(4.dp))
                Strapline(subtitle)
            }
            GlassPill(
                text = if (automix) "On" else "Off",
                lit = automix,
                small = true,
                onClick = { actions.setAutomix(!automix) },
            )
        }

        Spacer(Modifier.height(16.dp))

        // Dual-Deck cards: Deck A (playing) vs Deck B (incoming next track).
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            DeckTelemetryCard(
                label = "DECK A · OUT",
                track = currentTrack,
                bpm = telemetry.deckABpm,
                camelot = telemetry.deckACamelot,
                vocalPct = telemetry.deckAVocalPct,
                stretchPct = null,
                highlightDot = telemetry.mixing,
                modifier = Modifier.weight(1f),
            )
            DeckTelemetryCard(
                label = if (telemetry.mixing) "DECK B · MIXING" else "DECK B · NEXT",
                track = nextTrack,
                bpm = telemetry.deckBBpm,
                camelot = telemetry.deckBCamelot,
                vocalPct = telemetry.deckBVocalPct,
                stretchPct = telemetry.stretchPercent.takeIf { abs(it) >= 0.1 && telemetry.deckABpm > 0.0 && telemetry.deckBBpm > 0.0 },
                highlightDot = telemetry.mixing || telemetry.beatGridLocked,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(12.dp))

        // Live Dual-Deck 3-Band Waveform + Crossfade / Bass Swap Monitor.
        DjWaveformMonitor(
            view = visualMix,
            telemetry = telemetry,
            progress = if (liveMix != null) mixProgress else 0f,
            live = liveMix != null,
        )

        Spacer(Modifier.height(10.dp))

        // Harmonic & Engine capability badges.
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (telemetry.harmonicRelation.isNotBlank()) {
                MetaChip(
                    "${telemetry.harmonicRelation} · ${(telemetry.harmonicScore * 100).roundToInt()}%",
                    lit = telemetry.harmonicScore >= 0.85,
                )
            }
            if (telemetry.barCount > 0) MetaChip("${telemetry.barCount} bars")
            if (telemetry.lCutActive) MetaChip("L-Cut Anywhere", lit = true)
            if (telemetry.plannedOutSec > 0.0 || telemetry.plannedInSec > 0.0) {
                MetaChip("Cue ${fmtCue(telemetry.plannedOutSec)} -> ${fmtCue(telemetry.plannedInSec)}", lit = telemetry.mixing)
            }
            if (telemetry.beatGridLocked) MetaChip("Beat Lock", lit = true)
            if (telemetry.bassSwapActive) MetaChip("Bass Swap")
            if (telemetry.loopMixActive) MetaChip("Loop Mix", lit = true)
            if (telemetry.vocalProtectionActive) MetaChip("Vocal Shield")
            val apiChipLabel = when (aiApiCheck.state) {
                AiApiCheckState.WORKING -> "${aiApiCheck.providerLabel} · ${aiApiCheck.latencyMs ?: 0}ms"
                AiApiCheckState.FAILED -> "API Failed"
                AiApiCheckState.CHECKING -> "Testing API…"
                AiApiCheckState.IDLE -> if (aiApiConnected) "${aiApiProvider.label} + ONNX" else "BeatThis + UMX AI"
            }
            MetaChip(
                apiChipLabel,
                lit = aiApiCheck.state == AiApiCheckState.WORKING || (aiApiCheck.state == AiApiCheckState.IDLE && aiApiConnected),
            )
            if (activeCueHint?.outFrac != null && activeCueHint.inFrac != null && currentTrack != null && nextTrack != null) {
                val outSec = ((currentTrack.durationMs ?: 0L) / 1000.0) * activeCueHint.outFrac!!
                val inSec = ((nextTrack.durationMs ?: 0L) / 1000.0) * activeCueHint.inFrac!!
                val barsPart = activeCueHint.overlapBars?.let { " · ${it}B" }.orEmpty()
                MetaChip(
                    "${activeCueHint.sourceLabel.ifBlank { "AI" }} Merge ${fmtCue(outSec)} -> ${fmtCue(inSec)}$barsPart",
                    lit = true,
                )
            }
            aiDjNote?.takeIf { it.isNotBlank() }?.let { MetaChip(it, lit = true) }
        }

        Spacer(Modifier.height(16.dp))
        Txt("Mixing Profile", Type.Label, upper = true, color = Ink.Dim)
        Spacer(Modifier.height(8.dp))

        val styleOptions = remember { DjRemixStyle.entries.map { it.label } }
        GlassSegments(
            options = styleOptions,
            selected = DjRemixStyle.entries.indexOf(activeStyle).coerceAtLeast(0),
            onSelect = { idx ->
                val chosen = DjRemixStyle.entries[idx]
                actions.setDjRemixStyle(chosen)
                if (!automix) actions.setAutomix(true)
            },
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(10.dp))

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Txt("Best-Match L-Cut", Type.Label, color = Ink.Grey, modifier = Modifier.weight(1f))
            GlassPill(
                text = if (aiApiConnected) "OpenAI On" else "OpenAI API",
                lit = showApiSetup || aiApiConnected,
                small = true,
                onClick = { showApiSetup = !showApiSetup },
            )
            GlassPill(
                text = if (lCutRemix) "L-Cut On" else "L-Cut Off",
                lit = lCutRemix,
                small = true,
                onClick = {
                    val next = !lCutRemix
                    actions.setLCutRemix(next)
                    if (next && !automix) actions.setAutomix(true)
                },
            )
        }

        Spacer(Modifier.height(14.dp))

        // Immediate downbeat-locked L-cut transition CTA.
        GlassButton(
            text = when {
                telemetry.mixing -> "L-Cut Blending Live"
                nextTrack == null -> "Queue Next Track to Mix"
                else -> "L-Cut Blend Now"
            },
            lit = !telemetry.mixing && nextTrack != null && !state.bitPerfect,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                if (state.bitPerfect) {
                    actions.keep.note("USB DAC bit-perfect bypass is active")
                } else if (nextTrack == null) {
                    actions.keep.note("Build or queue another song first")
                } else {
                    actions.lCutBlendNow()
                    actions.keep.note("Arming smooth L-cut blend…")
                }
            },
        )

        Spacer(Modifier.height(10.dp))

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlassPill(
                text = if (buildingMix) "Matching…" else "Remix & Blend",
                icon = Glyph.Discover,
                lit = true,
                modifier = Modifier.weight(1f),
                onClick = if (buildingMix || currentTrack == null) {
                    null
                } else {
                    {
                        buildingMix = true
                        scope.launch {
                            val blend = !telemetry.mixing
                            val count = actions.rebuildAiDjMixFrom(currentTrack, blendAfter = blend)
                            buildingMix = false
                            actions.keep.note(
                                when {
                                    count > 0 && blend -> "Matched $count songs · L-cutting into Deck B…"
                                    count > 0 -> "Deck B & queue remixed with $count BPM-matched tracks"
                                    else -> "No additional recommendations found"
                                },
                            )
                        }
                    }
                },
            )
            GlassPill(
                text = "Sort BPM",
                icon = Glyph.Sort,
                onClick = {
                    if (state.upcoming.size > 1) {
                        actions.playback.reorderQueueForDj(activeStyle == DjRemixStyle.HARMONIC)
                        actions.keep.note("Upcoming queue sorted by BPM & Camelot key")
                    } else {
                        actions.keep.note("Add more upcoming songs to sort")
                    }
                },
            )
        }

        Spacer(Modifier.height(12.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Ink.Black)
                .border(1.dp, Ink.Hairline, RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Txt(
                        when {
                            aiMergePlanning -> "Planning API DJ Merge…"
                            aiApiCheck.state == AiApiCheckState.WORKING -> "${aiApiCheck.providerLabel} Working · ${aiApiCheck.latencyMs ?: 0}ms"
                            aiApiCheck.state == AiApiCheckState.FAILED -> "API Check Failed"
                            aiApiCheck.state == AiApiCheckState.CHECKING -> "Testing AI endpoint…"
                            aiApiConnected -> "${aiApiProvider.label} Ready (Unchecked)"
                            else -> "OpenAI-Compatible AI API"
                        },
                        Type.Label,
                        color = if (aiApiCheck.state == AiApiCheckState.FAILED) Ink.Signal else Ink.White,
                        upper = true,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(2.dp))
                    Txt(
                        when {
                            aiMergePlanning -> "Matching BPM, keys & phrase pockets for Deck A -> B…"
                            activeCueHint != null && activeCueHint.outFrac != null && activeCueHint.inFrac != null ->
                                "Plan: ${(activeCueHint.outFrac!! * 100).roundToInt()}% -> ${(activeCueHint.inFrac!! * 100).roundToInt()}% · ${activeCueHint.overlapBars ?: 8} bars · ${activeCueHint.fxGesture.label}"
                            aiApiCheck.state == AiApiCheckState.WORKING -> "${aiApiCheck.model}${if (aiApiCheck.replyPreview.isNotBlank()) " · \"${aiApiCheck.replyPreview}\"" else ""}"
                            aiApiCheck.state == AiApiCheckState.FAILED -> aiApiCheck.message
                            aiApiCheck.state == AiApiCheckState.CHECKING -> aiApiCheck.endpoint
                            aiApiConnected -> "Tap API Merge to plan or Check API to test"
                            else -> "Tap OpenAI API above to configure URL & key"
                        },
                        Type.Meta,
                        color = if (aiApiCheck.state == AiApiCheckState.FAILED) Color(0xFFFFB4B4) else Ink.Grey,
                        maxLines = 2,
                    )
                }
                Spacer(Modifier.width(10.dp))
                GlassPill(
                    text = when (aiApiCheck.state) {
                        AiApiCheckState.CHECKING -> "Testing…"
                        AiApiCheckState.WORKING -> "API OK"
                        AiApiCheckState.FAILED -> "Retry"
                        AiApiCheckState.IDLE -> "Check API"
                    },
                    icon = when (aiApiCheck.state) {
                        AiApiCheckState.CHECKING -> Glyph.Sync
                        AiApiCheckState.WORKING -> Glyph.Check
                        AiApiCheckState.FAILED -> Glyph.Close
                        AiApiCheckState.IDLE -> Glyph.Discover
                    },
                    small = true,
                    lit = aiApiCheck.state == AiApiCheckState.WORKING,
                    onClick = if (aiApiCheck.state == AiApiCheckState.CHECKING) {
                        null
                    } else {
                        {
                            if (!container.isAiApiConfigured()) {
                                showApiSetup = true
                                actions.keep.note("Configure a Base URL or API key to test")
                            } else {
                                aiApiEditor.runCheck(container, scope, actions.keep::note)
                            }
                        }
                    },
                )
            }
            if (aiApiConnected && nextTrack != null && currentTrack != null) {
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlassPill(
                        text = if (aiMergePlanning) "Planning…" else if (activeCueHint != null) "Re-Plan API Merge" else "API Merge Plan",
                        icon = Glyph.Sync,
                        small = true,
                        lit = activeCueHint != null,
                        onClick = if (aiMergePlanning || telemetry.mixing) {
                            null
                        } else {
                            {
                                actions.playback.replanAiMerge()
                                actions.keep.note("Asking API for best BPM & phrase merge…")
                            }
                        },
                    )
                }
            }
        }

        AnimatedVisibility(showApiSetup) {
            Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                AiApiConfigSection(aiApiEditor, compact = true, onNote = actions.keep::note)
            }
        }
    }
    AiApiConfigDialogs(aiApiEditor, onNote = actions.keep::note)
    }
}

@Composable
private fun DeckTelemetryCard(
    label: String,
    track: Track?,
    bpm: Double,
    camelot: String,
    vocalPct: Int,
    stretchPct: Double?,
    highlightDot: Boolean,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .clip(shape)
            .background(Ink.Black)
            .border(1.dp, Ink.Hairline, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(if (highlightDot) Ink.Signal else Ink.Dim),
            )
            Spacer(Modifier.width(6.dp))
            Txt(label, Type.Label, color = Ink.Dim, maxLines = 1, upper = true)
        }
        Spacer(Modifier.height(6.dp))
        Txt(track?.title ?: "No track queued", Type.TitleSmall, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Txt(track?.artistLine.orEmpty().ifBlank { "Waiting" }, Type.Meta, color = Ink.Grey, maxLines = 1)
        Spacer(Modifier.height(8.dp))

        val bpmText = if (bpm > 0.0) "${bpm.roundToInt()} BPM" else if (track != null) "Syncing BPM…" else "Waiting"
        val stretchText = stretchPct?.let {
            val sign = if (it >= 0.0) "+" else ""
            " ($sign${"%.1f".format(java.util.Locale.ROOT, it)}%)"
        }.orEmpty()
        val keyPart = camelot.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
        val voxPart = if (bpm > 0.0) " · Vox ${vocalPct}%" else ""
        Txt("$bpmText$stretchText$keyPart$voxPart", Type.Label, color = Ink.White, maxLines = 1)
    }
}

@Composable
private fun DjWaveformMonitor(
    view: MixTransitionView?,
    telemetry: DjTelemetry,
    progress: Float,
    live: Boolean,
) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .height(92.dp)
            .clip(shape)
            .background(Ink.Black)
            .liquidGlass(shape, GlassWeight.Key)
            .border(1.dp, Ink.Hairline, shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val midY = h * 0.5f

            // Subtle center deck divider.
            drawLine(Ink.Hairline, Offset(0f, midY), Offset(w, midY), strokeWidth = 1.dp.toPx())

            if (view != null) {
                // Vertical beat grid lines across transition.
                view.beatMarks.forEach { frac ->
                    val x = frac.coerceIn(0f, 1f) * w
                    drawLine(Ink.Hairline, Offset(x, 0f), Offset(x, h), strokeWidth = 0.8.dp.toPx())
                }

                // Deck A upper 3-band spectral bars (low + mid + high).
                drawDeckSpectrum(view.outgoing, topHalf = true, width = w, midY = midY, halfH = midY - 4f)
                // Deck B lower 3-band spectral bars.
                drawDeckSpectrum(view.incoming, topHalf = false, width = w, midY = midY, halfH = midY - 4f)

                // Outgoing/Incoming crossfader curves.
                drawFaderCurve(view.fadeOut, w, h, Ink.White.copy(alpha = 0.55f))
                drawFaderCurve(view.fadeIn, w, h, Ink.White.copy(alpha = 0.88f))

                // Bass EQ swap marker.
                if (view.bassSwapAt in 0f..1f) {
                    val sx = view.bassSwapAt * w
                    drawLine(Ink.White.copy(alpha = 0.65f), Offset(sx, 2f), Offset(sx, h - 2f), strokeWidth = 1.2.dp.toPx())
                }
            } else {
                // Lightweight placeholder bars while Deck B decodes PCM peaks.
                val bars = 40
                val step = w / bars
                for (i in 0 until bars) {
                    val x = i * step + step * 0.5f
                    val env = 0.22f + 0.14f * kotlin.math.sin(i * 0.55f)
                    val len = env * (midY - 6f)
                    drawLine(Ink.Faint, Offset(x, midY - len), Offset(x, midY + len), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                }
            }

            // Live red AI DJ playhead while transition is executing.
            if (live) {
                val px = progress.coerceIn(0f, 1f) * w
                drawLine(Ink.Signal, Offset(px, 0f), Offset(px, h), strokeWidth = 2.dp.toPx())
            }
        }

        val statusTag = when {
            live -> "LIVE BLEND ${(progress * 100).roundToInt()}%"
            view != null && view.beats > 0 -> "${view.beats}-BEAT PREVIEW"
            telemetry.deckABpm > 0.0 -> "AI GRID LOCKED"
            else -> "ANALYSING WAVEFORMS"
        }
        Txt(
            statusTag,
            Type.Micro,
            color = if (live) Ink.Signal else Ink.Dim,
            upper = true,
            modifier = Modifier.align(Alignment.TopEnd).padding(2.dp),
        )
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawDeckSpectrum(
    deck: MixDeck,
    topHalf: Boolean,
    width: Float,
    midY: Float,
    halfH: Float,
) {
    val count = maxOf(deck.low.size, deck.mid.size, deck.high.size)
    if (count <= 0) return
    val bins = count.coerceAtMost(72)
    val step = width / bins.toFloat()
    val barW = (step * 0.56f).coerceAtLeast(1.5f)
    for (i in 0 until bins) {
        val idx = ((i.toFloat() / bins) * count).toInt().coerceIn(0, count - 1)
        val low = deck.low.getOrElse(idx) { 0f }
        val mid = deck.mid.getOrElse(idx) { 0f }
        val high = deck.high.getOrElse(idx) { 0f }
        val energy = (low * 0.45f + mid * 0.35f + high * 0.20f).coerceIn(0.06f, 1f)
        val len = energy * halfH
        val x = i * step + step * 0.5f
        val yStart = if (topHalf) midY - 2f else midY + 2f
        val yEnd = if (topHalf) midY - 2f - len else midY + 2f + len
        val alpha = 0.28f + 0.52f * low.coerceIn(0f, 1f)
        drawLine(Ink.White.copy(alpha = alpha), Offset(x, yStart), Offset(x, yEnd), strokeWidth = barW, cap = StrokeCap.Round)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawFaderCurve(
    curve: FloatArray,
    width: Float,
    height: Float,
    color: androidx.compose.ui.graphics.Color,
) {
    if (curve.size < 2) return
    val path = Path()
    for (i in curve.indices) {
        val x = (i.toFloat() / (curve.size - 1)) * width
        val y = height - 4f - curve[i].coerceIn(0f, 1f) * (height - 8f)
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    drawPath(path, color = color, style = Stroke(width = 1.6.dp.toPx()))
}

@Composable
private fun MetaChip(label: String, lit: Boolean = false) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        Modifier
            .clip(shape)
            .background(if (lit) Ink.White.copy(alpha = 0.14f) else Ink.Black)
            .border(1.dp, if (lit) Ink.Edge else Ink.Hairline, shape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Txt(label, Type.Label, color = if (lit) Ink.White else Ink.Grey, upper = true, maxLines = 1)
    }
}

private fun fmtCue(sec: Double): String {
    val s = sec.roundToInt().coerceAtLeast(0)
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}
