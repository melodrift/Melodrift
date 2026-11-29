package app.aether.player.dj

import app.aether.core.model.Track
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-local binder connecting [PlaybackConnection]'s public [DjControls] facade with
 * [ManualDjController] inside `PlaybackService`, avoiding MediaSession custom-command serialization
 * overhead for 60 Hz continuous platter scrubs, faders, EQ knobs, and VU telemetry.
 */
internal object ManualDjBus {
    val _state = MutableStateFlow(ManualDjState())
    val state: StateFlow<ManualDjState> = _state.asStateFlow()

    @Volatile
    var handler: DjControlsBackend? = null

    val isEngaged: Boolean
        get() = _state.value.active
}

internal interface DjControlsBackend {
    fun open(initialDeckB: Track? = null)
    fun close()
    fun reset()
    fun setMaster(deck: DeckId)
    fun loadTrack(deck: DeckId, track: Track)
    fun togglePlay(deck: DeckId)
    fun play(deck: DeckId)
    fun pause(deck: DeckId)
    fun seekTo(deck: DeckId, positionMs: Long)
    fun setCueAction(deck: DeckId, pressed: Boolean)
    fun beatJump(deck: DeckId, beats: Double)
    fun scrubStart(deck: DeckId)
    fun scrubDelta(deck: DeckId, deltaMs: Long)
    fun scrubEnd(deck: DeckId)
    fun pitchNudge(deck: DeckId, deltaPercent: Float)
    fun setPitchPercent(deck: DeckId, percent: Float)
    fun resetPitch(deck: DeckId)
    fun toggleSync(deck: DeckId)
    fun beatAlignPhase(deck: DeckId)
    fun triggerHotCue(deck: DeckId, slot: Int)
    fun clearHotCue(deck: DeckId, slot: Int)
    fun toggleLoop(deck: DeckId, beats: Double)
    fun scaleLoop(deck: DeckId, factor: Double)
    fun exitLoop(deck: DeckId)
    fun setEq(deck: DeckId, band: EqBand, value: Float)
    fun toggleKill(deck: DeckId, band: EqBand)
    fun setFilter(deck: DeckId, pos: Float)
    fun setEcho(deck: DeckId, wet: Float, beats: Double)
    fun setTrimGain(deck: DeckId, gain: Float)
    fun setChannelFader(deck: DeckId, level: Float)
    fun setCrossfader(pos: Float)
    fun setCrossfaderCurve(curve: CrossfaderCurve)
    fun triggerAutoBlend(bars: Int)
    fun cancelAutoBlend()
}

/** Public dual-deck DJ control surface exposed via [app.aether.player.PlaybackConnection.dj]. */
class DjControls {
    val available: Boolean get() = ManualDjBus.handler != null
    val state: StateFlow<ManualDjState> get() = ManualDjBus.state

    fun open(initialDeckB: Track? = null) { ManualDjBus.handler?.open(initialDeckB) }
    fun close() { ManualDjBus.handler?.close() }
    fun reset() { ManualDjBus.handler?.reset() }
    fun setMaster(deck: DeckId) { ManualDjBus.handler?.setMaster(deck) }
    fun loadTrack(deck: DeckId, track: Track) { ManualDjBus.handler?.loadTrack(deck, track) }
    fun togglePlay(deck: DeckId) { ManualDjBus.handler?.togglePlay(deck) }
    fun play(deck: DeckId) { ManualDjBus.handler?.play(deck) }
    fun pause(deck: DeckId) { ManualDjBus.handler?.pause(deck) }
    fun seekTo(deck: DeckId, positionMs: Long) { ManualDjBus.handler?.seekTo(deck, positionMs) }
    fun setCueAction(deck: DeckId, pressed: Boolean) { ManualDjBus.handler?.setCueAction(deck, pressed) }
    fun beatJump(deck: DeckId, beats: Double) { ManualDjBus.handler?.beatJump(deck, beats) }
    fun scrubStart(deck: DeckId) { ManualDjBus.handler?.scrubStart(deck) }
    fun scrubDelta(deck: DeckId, deltaMs: Long) { ManualDjBus.handler?.scrubDelta(deck, deltaMs) }
    fun scrubEnd(deck: DeckId) { ManualDjBus.handler?.scrubEnd(deck) }
    fun pitchNudge(deck: DeckId, deltaPercent: Float) { ManualDjBus.handler?.pitchNudge(deck, deltaPercent) }
    fun setPitchPercent(deck: DeckId, percent: Float) { ManualDjBus.handler?.setPitchPercent(deck, percent) }
    fun resetPitch(deck: DeckId) { ManualDjBus.handler?.resetPitch(deck) }
    fun toggleSync(deck: DeckId) { ManualDjBus.handler?.toggleSync(deck) }
    fun beatAlignPhase(deck: DeckId) { ManualDjBus.handler?.beatAlignPhase(deck) }
    fun triggerHotCue(deck: DeckId, slot: Int) { ManualDjBus.handler?.triggerHotCue(deck, slot) }
    fun clearHotCue(deck: DeckId, slot: Int) { ManualDjBus.handler?.clearHotCue(deck, slot) }
    fun toggleLoop(deck: DeckId, beats: Double) { ManualDjBus.handler?.toggleLoop(deck, beats) }
    fun scaleLoop(deck: DeckId, factor: Double) { ManualDjBus.handler?.scaleLoop(deck, factor) }
    fun exitLoop(deck: DeckId) { ManualDjBus.handler?.exitLoop(deck) }
    fun setEq(deck: DeckId, band: EqBand, value: Float) { ManualDjBus.handler?.setEq(deck, band, value) }
    fun toggleKill(deck: DeckId, band: EqBand) { ManualDjBus.handler?.toggleKill(deck, band) }
    fun setFilter(deck: DeckId, pos: Float) { ManualDjBus.handler?.setFilter(deck, pos) }
    fun setEcho(deck: DeckId, wet: Float, beats: Double = 0.75) { ManualDjBus.handler?.setEcho(deck, wet, beats) }
    fun setTrimGain(deck: DeckId, gain: Float) { ManualDjBus.handler?.setTrimGain(deck, gain) }
    fun setChannelFader(deck: DeckId, level: Float) { ManualDjBus.handler?.setChannelFader(deck, level) }
    fun setCrossfader(pos: Float) { ManualDjBus.handler?.setCrossfader(pos) }
    fun setCrossfaderCurve(curve: CrossfaderCurve) { ManualDjBus.handler?.setCrossfaderCurve(curve) }
    fun triggerAutoBlend(bars: Int) { ManualDjBus.handler?.triggerAutoBlend(bars) }
    fun cancelAutoBlend() { ManualDjBus.handler?.cancelAutoBlend() }
}
