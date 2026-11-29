@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.aether.ui.dj

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.component.GlassCircle
import app.aether.core.designsystem.component.GlassPill
import app.aether.core.designsystem.component.GlassSegments
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.Icon
import app.aether.core.designsystem.component.LocalHaptics
import app.aether.core.designsystem.component.PillToggle
import app.aether.core.designsystem.component.Strapline
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.component.quietClick
import app.aether.core.designsystem.glass.GlassWeight
import app.aether.core.designsystem.glass.liquidGlass
import app.aether.core.designsystem.theme.Corners
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Mono
import app.aether.core.designsystem.theme.Sans
import app.aether.core.designsystem.theme.Type
import app.aether.player.dj.CrossfaderCurve
import app.aether.player.dj.DeckId
import app.aether.player.dj.DeckState
import app.aether.player.dj.DjControls
import app.aether.player.dj.DjMath
import app.aether.player.dj.EqBand
import app.aether.player.dj.ManualDjState
import app.aether.ui.common.LocalContainer
import kotlin.math.abs
import kotlin.math.max

private val DeckMono = TextStyle(
    fontFamily = Mono,
    fontSize = 10.sp,
    lineHeight = 12.sp,
)

private val DeckTinyCaps = TextStyle(
    fontFamily = Sans,
    fontSize = 9.sp,
    lineHeight = 11.sp,
    letterSpacing = 0.08.sp,
)

/**
 * Full-screen Pro Dual-Deck Manual DJ Booth built on pure AMOLED `#000000` and AETHER liquid glass.
 * Every knob, kill switch, fader, filter, echo, pitch slider, jog platter, hot cue, loop, and VU
 * meter drives live per-deck ExoPlayer & C++ DSP / LR4 Isolator stages via [DjControls].
 */
@Composable
fun ManualDjConsole(
    onClose: () -> Unit,
    headerDragModifier: Modifier = Modifier,
) {
    val container = LocalContainer.current
    val dj = container.playback.dj
    val state by dj.state.collectAsStateWithLifecycle()
    val haptics = LocalHaptics.current

    var bayTab by remember { mutableIntStateOf(0) } // 0: Mixer, 1: Cues & Loops, 2: Transition
    var pickerFor by remember { mutableStateOf<DeckId?>(null) }

    // Ensure backend session opens immediately if screen renders directly.
    LaunchedEffect(Unit) {
        if (!dj.state.value.active) dj.open()
    }

    // Smooth 60-120fps frame ticker shared across platters and remaining clocks.
    var frameNanos by remember { mutableLongStateOf(System.nanoTime()) }
    val anyPlaying = state.deckA.isPlaying || state.deckB.isPlaying
    LaunchedEffect(anyPlaying, state.deckA.clock, state.deckB.clock) {
        if (!anyPlaying) {
            frameNanos = System.nanoTime()
            return@LaunchedEffect
        }
        while (true) {
            withFrameNanos { frameNanos = it }
        }
    }

    BackHandler(enabled = true) {
        if (pickerFor != null) {
            pickerFor = null
        } else {
            dj.close()
            onClose()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Ink.Black)
            .windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // 1. Top Booth Bar (drag gesture attached here only to avoid accidental dismissal)
            Row(
                headerDragModifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                GlassPill(
                    text = "Done",
                    icon = Glyph.Down,
                    small = true,
                    onClick = {
                        dj.close()
                        onClose()
                    },
                )

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GlassPill("Reset DJ", small = true, onClick = { dj.reset() })
                    GlassPill(
                        text = "M: ${state.masterDeck.name}",
                        small = true,
                        lit = true,
                        onClick = { dj.setMaster(if (state.masterDeck == DeckId.A) DeckId.B else DeckId.A) },
                    )
                    GlassPill(
                        text = state.crossfaderCurve.label,
                        small = true,
                        onClick = {
                            val next = CrossfaderCurve.entries[(state.crossfaderCurve.ordinal + 1) % CrossfaderCurve.entries.size]
                            container.settings.setDjCrossfaderCurve(next.code)
                            dj.setCrossfaderCurve(next)
                        },
                    )
                }
            }

            // 2. Parallel 60-120 fps Scrolling Waveforms + Beat Grid + Phase Bar
            ParallelWaveforms(
                deckA = state.deckA,
                deckB = state.deckB,
                masterDeck = state.masterDeck,
                harmonicRelation = state.harmonicRelation,
                beatDeltaBpm = state.beatDeltaBpm,
                onScrubStart = dj::scrubStart,
                onScrubDelta = dj::scrubDelta,
                onScrubEnd = dj::scrubEnd,
                onSeek = dj::seekTo,
                onAlignPhase = dj::beatAlignPhase,
            )

            // 3. Dual Deck Platter + Pitch + Sync + Cue + Play Transport Row
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DeckTransportCard(
                    deck = state.deckA,
                    posMs = state.deckA.clock.positionAt(frameNanos, state.deckA.durationMs),
                    accent = Ink.White,
                    onLoad = { pickerFor = DeckId.A },
                    dj = dj,
                    modifier = Modifier.weight(1f),
                )
                DeckTransportCard(
                    deck = state.deckB,
                    posMs = state.deckB.clock.positionAt(frameNanos, state.deckB.durationMs),
                    accent = Ink.Signal,
                    onLoad = { pickerFor = DeckId.B },
                    dj = dj,
                    modifier = Modifier.weight(1f),
                )
            }

            // 4. Center Control Bay Tabs (Mixer EQ/FX | Cues & Loops | Transition)
            GlassSegments(
                options = listOf("Mixer", "Cues & Loops", "Blend", "AI DJ"),
                selected = bayTab,
                onSelect = { bayTab = it },
                modifier = Modifier.fillMaxWidth(),
            )

            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .liquidGlass(Corners.Medium, GlassWeight.Pane)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                when (bayTab) {
                    0 -> MixerBay(state = state, dj = dj)
                    1 -> CuesLoopsBay(state = state, dj = dj)
                    2 -> TransitionBay(state = state, dj = dj)
                    else -> DjAiPanel()
                }
            }

            // 5. Pinned Bottom Hardware Crossfader Rail + Instant Phrase Blend
            Row(
                Modifier
                    .fillMaxWidth()
                    .liquidGlass(Corners.Medium, GlassWeight.Key)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Txt("A", DeckTinyCaps, color = if (state.crossfader < 0.25f) Ink.White else Ink.Dim)
                Spacer(Modifier.width(6.dp))
                Box(Modifier.weight(1f)) {
                    CrossfaderRail(
                        position = state.crossfader,
                        accentA = Ink.White,
                        accentB = Ink.Signal,
                        autoBlendActive = state.autoBlendActive,
                        autoBlendProgress = state.autoBlendProgress,
                        onPositionChange = dj::setCrossfader,
                    )
                }
                Spacer(Modifier.width(6.dp))
                Txt("B", DeckTinyCaps, color = if (state.crossfader > -0.25f) Ink.Signal else Ink.Dim)
                Spacer(Modifier.width(8.dp))
                GlassPill(
                    text = if (state.autoBlendActive) "Stop" else "${state.defaultBlendBars}B Mix",
                    small = true,
                    lit = state.autoBlendActive,
                    onClick = {
                        haptics.strong()
                        if (state.autoBlendActive) dj.cancelAutoBlend() else dj.triggerAutoBlend(state.defaultBlendBars)
                    },
                )
            }
        }

        // In-console Track Picker Overlay
        AnimatedVisibility(
            visible = pickerFor != null,
            enter = fadeIn() + slideInVertically { it / 4 },
            exit = fadeOut() + slideOutVertically { it / 4 },
        ) {
            val target = pickerFor ?: DeckId.B
            val reference = if (target == DeckId.A) state.deckB else state.deckA
            Box(Modifier.fillMaxSize().background(Ink.Black.copy(alpha = 0.96f))) {
                DjTrackPickerSheet(
                    targetDeck = target,
                    referenceDeck = reference,
                    onPick = { track ->
                        dj.loadTrack(target, track)
                        pickerFor = null
                    },
                    onClose = { pickerFor = null },
                )
            }
        }
    }
}

@Composable
private fun DeckTransportCard(
    deck: DeckState,
    posMs: Long,
    accent: Color,
    onLoad: () -> Unit,
    dj: DjControls,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    Column(
        modifier
            .liquidGlass(Corners.Medium, GlassWeight.Pane)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        // Track title + Load trigger
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt(
                    text = deck.track?.title ?: "Deck ${deck.id.name} Empty",
                    style = Type.Label,
                    color = if (deck.track != null) Ink.White else Ink.Dim,
                    maxLines = 1,
                )
                val remMs = max(0L, deck.durationMs - posMs)
                val bpmLabel = when {
                    deck.effectiveBpm > 0.0 -> "${"%.1f".format(deck.effectiveBpm)} · ${deck.camelot.ifEmpty { "—" }}"
                    deck.isAnalysing -> "Measuring…"
                    else -> "—"
                }
                val remText = if (deck.durationMs > 0L) "-${formatMs(remMs)}" else "--:--"
                Txt("$bpmLabel  $remText", DeckMono, color = Ink.Grey, maxLines = 1)
            }
            Spacer(Modifier.width(4.dp))
            GlassPill("Load", small = true, onClick = onLoad)
        }

        // Platter + Vertical Pitch/Sync/Bend Strip
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            VinylJogPlatter(
                deck = deck,
                posMs = posMs,
                accent = accent,
                onScrubStart = { dj.scrubStart(deck.id) },
                onScrubDelta = { dj.scrubDelta(deck.id, it) },
                onScrubEnd = { dj.scrubEnd(deck.id) },
                size = 76.dp,
            )

            // Pitch slider + Sync + Bend column
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                val pitchStr = "${if (deck.pitchPercent >= 0f) "+" else ""}${"%.1f".format(deck.pitchPercent)}%"
                Txt(pitchStr, DeckMono, color = if (abs(deck.pitchPercent) > 0.05f) accent else Ink.Dim)

                MiniPitchSlider(
                    pitchPercent = deck.pitchPercent,
                    accent = accent,
                    onPitchChange = { dj.setPitchPercent(deck.id, it) },
                    onReset = { dj.resetPitch(deck.id) },
                )

                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    MomentaryPad("-B", Modifier.width(24.dp)) { pressed ->
                        dj.pitchNudge(deck.id, if (pressed) -3.5f else 0f)
                    }
                    MomentaryPad("+B", Modifier.width(24.dp)) { pressed ->
                        dj.pitchNudge(deck.id, if (pressed) 3.5f else 0f)
                    }
                }
            }
        }

        // Bottom CDJ Transport Row: SYNC | CUE | PLAY/PAUSE
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            GlassPill(
                text = "Sync",
                small = true,
                lit = deck.syncEnabled,
                onClick = { dj.toggleSync(deck.id) },
            )

            // Hardware press-and-hold CUE button
            Box(
                Modifier
                    .height(30.dp)
                    .clip(Corners.Pill)
                    .background(if (deck.isCuePreviewing) Color(0xFFFFB340).copy(alpha = 0.25f) else Color(0xFF141416))
                    .border(1.dp, if (deck.cuePointMs > 0L) Color(0xFFFFB340).copy(alpha = 0.7f) else Ink.Edge, Corners.Pill)
                    .pointerInput(deck.id) {
                        detectTapGestures(
                            onPress = {
                                haptics.strong()
                                dj.setCueAction(deck.id, true)
                                tryAwaitRelease()
                                dj.setCueAction(deck.id, false)
                            },
                        )
                    }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Txt("CUE", DeckTinyCaps, color = Color(0xFFFFB340), upper = true)
            }

            GlassCircle(
                glyph = if (deck.isPlaying) Glyph.Pause else Glyph.Play,
                label = if (deck.isPlaying) "Pause Deck ${deck.id.name}" else "Play Deck ${deck.id.name}",
                lit = deck.isPlaying,
                size = 36.dp,
                iconSize = 15.dp,
                onClick = {
                    haptics.strong()
                    dj.togglePlay(deck.id)
                },
            )
        }

        deck.errorMessage?.let { err ->
            Txt(err, DeckMono, color = Ink.Signal, maxLines = 1)
        }
    }
}

@Composable
private fun MixerBay(state: ManualDjState, dj: DjControls) {
    Row(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // Channel A Isolator EQ + FX Strip
        ChannelEqFxColumn(
            deck = state.deckA,
            accent = Ink.White,
            dj = dj,
            modifier = Modifier.weight(1f),
        )

        // Center DJM Faders + Dual Live VU Meters
        Row(
            Modifier.padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            VerticalChannelFader(
                label = "CH A",
                value = state.deckA.channelFader,
                accent = Ink.White,
                onValueChange = { dj.setChannelFader(DeckId.A, it) },
            )
            StereoVuMeter(peak = state.deckA.meterPeak, rms = state.deckA.meterRms)
            StereoVuMeter(peak = state.deckB.meterPeak, rms = state.deckB.meterRms)
            VerticalChannelFader(
                label = "CH B",
                value = state.deckB.channelFader,
                accent = Ink.Signal,
                onValueChange = { dj.setChannelFader(DeckId.B, it) },
            )
        }

        // Channel B Isolator EQ + FX Strip
        ChannelEqFxColumn(
            deck = state.deckB,
            accent = Ink.Signal,
            dj = dj,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ChannelEqFxColumn(
    deck: DeckState,
    accent: Color,
    dj: DjControls,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // Row 1: HI & MID Isolator Knobs + Kills
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            EqBandCell("HI", deck.eqHigh, deck.killHigh, accent, { dj.setEq(deck.id, EqBand.HIGH, it) }, { dj.toggleKill(deck.id, EqBand.HIGH) })
            EqBandCell("MID", deck.eqMid, deck.killMid, accent, { dj.setEq(deck.id, EqBand.MID, it) }, { dj.toggleKill(deck.id, EqBand.MID) })
        }
        // Row 2: LOW Isolator Knob + TRIM
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            EqBandCell("LOW", deck.eqLow, deck.killLow, accent, { dj.setEq(deck.id, EqBand.LOW, it) }, { dj.toggleKill(deck.id, EqBand.LOW) })
            RotaryDjKnob(
                label = "TRIM",
                value = deck.trimGain,
                minValue = 0f,
                maxValue = 2f,
                defaultValue = 1f,
                bipolar = true,
                accent = accent,
                knobSize = 36.dp,
                onValueChange = { dj.setTrimGain(deck.id, it) },
            )
        }
        // Row 3: Bipolar LPF/HPF Filter + BPM Echo
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Top) {
            val filtReadout = when {
                deck.filterPos < -0.05f -> "LPF"
                deck.filterPos > 0.05f -> "HPF"
                else -> "FILT"
            }
            RotaryDjKnob(
                label = filtReadout,
                value = deck.filterPos,
                minValue = -1f,
                maxValue = 1f,
                defaultValue = 0f,
                bipolar = true,
                accent = if (abs(deck.filterPos) > 0.04f) Ink.Signal else accent,
                knobSize = 36.dp,
                onValueChange = { dj.setFilter(deck.id, it) },
            )

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                RotaryDjKnob(
                    label = "ECHO ${DjMath.formatBeats(deck.echoBeats)}",
                    value = deck.echoWet,
                    minValue = 0f,
                    maxValue = 0.75f,
                    defaultValue = 0f,
                    bipolar = false,
                    accent = if (deck.echoWet > 0.02f) accent else Ink.Grey,
                    knobSize = 36.dp,
                    onValueChange = { dj.setEcho(deck.id, it, deck.echoBeats) },
                )
                Txt(
                    text = "BEAT ÷",
                    style = DeckTinyCaps,
                    color = Ink.Dim,
                    modifier = Modifier
                        .clip(Corners.Pill)
                        .quietClick {
                            val opts = DjMath.ECHO_BEAT_OPTIONS
                            val nextIdx = (opts.indexOfFirst { abs(it - deck.echoBeats) < 0.02 }.coerceAtLeast(0) + 1) % opts.size
                            dj.setEcho(deck.id, deck.echoWet, opts[nextIdx])
                        }
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }
    }
}

@Composable
private fun EqBandCell(
    label: String,
    gain: Float,
    killed: Boolean,
    accent: Color,
    onGain: (Float) -> Unit,
    onKill: () -> Unit,
) {
    val haptics = LocalHaptics.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        RotaryDjKnob(
            label = label,
            value = gain,
            minValue = 0f,
            maxValue = 2f,
            defaultValue = 1f,
            bipolar = true,
            accent = accent,
            knobSize = 36.dp,
            killed = killed,
            onValueChange = onGain,
        )
        Box(
            Modifier
                .clip(Corners.Pill)
                .background(if (killed) Ink.Signal.copy(alpha = 0.28f) else Color(0xFF131315))
                .border(0.6.dp, if (killed) Ink.Signal else Ink.Hairline, Corners.Pill)
                .quietClick { haptics.select(); onKill() }
                .padding(horizontal = 7.dp, vertical = 1.dp),
        ) {
            Txt("K", DeckTinyCaps, color = if (killed) Ink.Signal else Ink.Dim)
        }
    }
}

@Composable
private fun CuesLoopsBay(state: ManualDjState, dj: DjControls) {
    Row(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DeckPerformanceColumn(deck = state.deckA, accent = Ink.White, dj = dj, modifier = Modifier.weight(1f))
        Box(Modifier.width(0.5.dp).height(140.dp).background(Ink.Hairline))
        DeckPerformanceColumn(deck = state.deckB, accent = Ink.Signal, dj = dj, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun DeckPerformanceColumn(
    deck: DeckState,
    accent: Color,
    dj: DjControls,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Txt("HOT CUES · DECK ${deck.id.name}", DeckTinyCaps, color = accent, upper = true)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (slot in 0..3) {
                val hc = deck.hotCues[slot]
                Box(
                    Modifier
                        .weight(1f)
                        .height(34.dp)
                        .clip(Corners.Small)
                        .background(if (hc != null) accent.copy(alpha = 0.22f) else Color(0xFF121214))
                        .border(0.8.dp, if (hc != null) accent else Ink.Edge, Corners.Small)
                        .combinedClickable(
                            onClick = { haptics.strong(); dj.triggerHotCue(deck.id, slot) },
                            onLongClick = { haptics.tick(); dj.clearHotCue(deck.id, slot) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Txt("${slot + 1}", DeckTinyCaps, color = if (hc != null) accent else Ink.Dim)
                        if (hc != null) Txt(formatMs(hc.positionMs), DeckMono, color = Ink.Grey, maxLines = 1)
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Txt("AUTO LOOP", DeckTinyCaps, color = Ink.Grey, upper = true)
            if (deck.loop.active) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SmallPad("÷2", false, accent) { dj.scaleLoop(deck.id, 0.5) }
                    SmallPad("×2", false, accent) { dj.scaleLoop(deck.id, 2.0) }
                    SmallPad("OUT", true, Ink.Signal) { dj.exitLoop(deck.id) }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            listOf(0.5, 1.0, 2.0, 4.0, 8.0).forEach { beats ->
                val on = deck.loop.active && abs(deck.loop.beats - beats) < 0.01
                SmallPad(DjMath.formatBeats(beats), on, accent, Modifier.weight(1f)) {
                    dj.toggleLoop(deck.id, beats)
                }
            }
        }

        Txt("BEAT JUMP", DeckTinyCaps, color = Ink.Grey, upper = true)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            listOf(-4.0 to "-4", -1.0 to "-1", 1.0 to "+1", 4.0 to "+4").forEach { (b, lbl) ->
                SmallPad(lbl, false, accent, Modifier.weight(1f)) { dj.beatJump(deck.id, b) }
            }
        }
    }
}

@Composable
private fun TransitionBay(state: ManualDjState, dj: DjControls) {
    val container = LocalContainer.current
    val settings = container.settings
    val curveCode by settings.djCrossfaderCurve.collectAsStateWithLifecycle()
    val autoCue by settings.djAutoCue.collectAsStateWithLifecycle()
    val headroom by settings.djHeadroomTrim.collectAsStateWithLifecycle()

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt("MANUAL TIMED AUTO-BLEND", DeckTinyCaps, color = Ink.Grey, upper = true)
                Txt(
                    state.statusNote ?: "Fades crossfader across exact master bars. Drag slider to take over anytime.",
                    Type.Meta,
                    color = Ink.Grey,
                    maxLines = 2,
                )
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DjMath.BLEND_BAR_OPTIONS.forEach { bars ->
                GlassPill(
                    text = "$bars Bars",
                    lit = state.autoBlendActive && state.autoBlendBars == bars,
                    small = true,
                    onClick = {
                        settings.setDjBlendBars(bars)
                        dj.triggerAutoBlend(bars)
                    },
                )
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Txt("CROSSFADER CURVE", DeckTinyCaps, color = Ink.Grey, upper = true)
            GlassSegments(
                options = CrossfaderCurve.entries.map { it.label },
                selected = curveCode.coerceIn(0, 2),
                onSelect = { idx ->
                    settings.setDjCrossfaderCurve(idx)
                    dj.setCrossfaderCurve(CrossfaderCurve.fromCode(idx))
                },
            )
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Txt("Auto-cue incoming track on downbeat", Type.Meta, color = Ink.White, modifier = Modifier.weight(1f))
            PillToggle(on = autoCue, onToggle = { settings.setDjAutoCue(!autoCue) }, label = "Auto cue")
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Txt("Peak-safe center blend headroom trim", Type.Meta, color = Ink.White, modifier = Modifier.weight(1f))
            PillToggle(on = headroom, onToggle = { settings.setDjHeadroomTrim(!headroom) }, label = "Headroom trim")
        }
    }
}

@Composable
private fun MiniPitchSlider(
    pitchPercent: Float,
    accent: Color,
    onPitchChange: (Float) -> Unit,
    onReset: () -> Unit,
) {
    val haptics = LocalHaptics.current
    val curPitch by rememberUpdatedState(pitchPercent)
    val curChange by rememberUpdatedState(onPitchChange)
    var dragPitch by remember { mutableFloatStateOf(pitchPercent) }

    Box(
        Modifier
            .width(34.dp)
            .height(50.dp)
            .clip(Corners.Small)
            .background(Color(0xFF0E0E10))
            .border(0.6.dp, Ink.Hairline, Corners.Small)
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { haptics.select(); onReset() })
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { dragPitch = curPitch },
                ) { change, dragAmount ->
                    change.consume()
                    val delta = (dragAmount / max(1f, size.height.toFloat())) * 32f
                    val next = (dragPitch + delta).coerceIn(DjMath.MIN_PITCH_PERCENT, DjMath.MAX_PITCH_PERCENT)
                    dragPitch = next
                    curChange(if (abs(next) < 0.25f) 0f else next)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val cy = size.height * 0.5f
            drawLine(Ink.Edge, androidx.compose.ui.geometry.Offset(6f, cy), androidx.compose.ui.geometry.Offset(size.width - 6f, cy), 1f)
            val norm = (pitchPercent / DjMath.MAX_PITCH_PERCENT).coerceIn(-1f, 1f)
            val y = cy + norm * (size.height * 0.36f)
            drawRoundRect(
                color = if (abs(pitchPercent) < 0.05f) Ink.White else accent,
                topLeft = androidx.compose.ui.geometry.Offset(4.dp.toPx(), y - 3.dp.toPx()),
                size = androidx.compose.ui.geometry.Size(size.width - 8.dp.toPx(), 6.dp.toPx()),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()),
            )
        }
    }
}

@Composable
private fun MomentaryPad(
    text: String,
    modifier: Modifier = Modifier,
    onPressChanged: (Boolean) -> Unit,
) {
    val haptics = LocalHaptics.current
    var active by remember { mutableStateOf(false) }
    Box(
        modifier
            .height(20.dp)
            .clip(Corners.Small)
            .background(if (active) Ink.White.copy(alpha = 0.22f) else Color(0xFF141416))
            .border(0.6.dp, if (active) Ink.White else Ink.Hairline, Corners.Small)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        haptics.tick()
                        active = true
                        onPressChanged(true)
                        tryAwaitRelease()
                        active = false
                        onPressChanged(false)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Txt(text, DeckMono, color = if (active) Ink.White else Ink.Grey)
    }
}

@Composable
private fun SmallPad(
    text: String,
    active: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val haptics = LocalHaptics.current
    Box(
        modifier
            .height(26.dp)
            .clip(Corners.Small)
            .background(if (active) accent.copy(alpha = 0.25f) else Color(0xFF131315))
            .border(0.7.dp, if (active) accent else Ink.Hairline, Corners.Small)
            .semantics { role = Role.Button }
            .quietClick { haptics.select(); onClick() }
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Txt(text, DeckMono, color = if (active) accent else Ink.Grey, align = TextAlign.Center)
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val m = totalSec / 60L
    val s = totalSec % 60L
    return "%d:%02d".format(m, s)
}
