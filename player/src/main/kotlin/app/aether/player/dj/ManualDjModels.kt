package app.aether.player.dj

import app.aether.automix.HarmonicWheel
import app.aether.core.model.Track
import app.aether.player.automix.MixWaveform
import app.aether.player.automix.TransitionFilterProcessor
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/** Physical deck slot: Left (`A`) and Right (`B`). */
enum class DeckId { A, B }

/** Hardware crossfader contour presets selectable live and in Settings -> Sound. */
enum class CrossfaderCurve(val code: Int, val label: String) {
    SMOOTH(0, "Smooth"),
    BLEND(1, "Blend"),
    CUT(2, "Cut"),
    ;

    companion object {
        fun fromCode(code: Int): CrossfaderCurve =
            entries.firstOrNull { it.code == code } ?: SMOOTH
    }
}

/** Isolator EQ band identifiers matching 4th-order LR4 crossover stages. */
enum class EqBand { LOW, MID, HIGH }

/** User hot cue marker stored on a loaded deck (up to 4 slots per deck). */
data class HotCue(
    val slot: Int,
    val positionMs: Long,
)

/** Quantized sample-accurate beat loop state. */
data class BeatLoopState(
    val active: Boolean = false,
    val beats: Double = 4.0,
    val startMs: Long = 0L,
    val endMs: Long = 0L,
)

/**
 * Lock-free clock anchor for frame-accurate 60-120 fps scrolling waveforms & platter rotation.
 * Interpolates between controller sync ticks using monotonic `System.nanoTime()` & playback rate.
 */
data class DeckClock(
    val anchorPositionMs: Long = 0L,
    val anchorNanos: Long = 0L,
    val speed: Float = 1f,
    val isPlaying: Boolean = false,
) {
    fun positionAt(nowNanos: Long, durationMs: Long = Long.MAX_VALUE): Long {
        val safeDur = if (durationMs > 0L) durationMs else Long.MAX_VALUE
        if (!isPlaying || anchorNanos <= 0L) return anchorPositionMs.coerceIn(0L, safeDur)
        val dtMs = ((nowNanos - anchorNanos).coerceAtLeast(0L) / 1_000_000.0 * speed).roundToLong()
        return (anchorPositionMs + dtMs).coerceIn(0L, safeDur)
    }
}

/** Complete real-time telemetry and DSP control state for one physical deck. */
data class DeckState(
    val id: DeckId,
    val track: Track? = null,
    val isLoading: Boolean = false,
    val isReady: Boolean = false,
    val isPlaying: Boolean = false,
    val isAnalysing: Boolean = false,
    val errorMessage: String? = null,
    val clock: DeckClock = DeckClock(),
    val durationMs: Long = 0L,
    val analyzedBpm: Double = 0.0,
    val beatConfidence: Double = 0.0,
    val pitchPercent: Float = 0f,
    val syncEnabled: Boolean = false,
    val key: String = "",
    val camelot: String = "",
    val beatGrid: List<Double> = emptyList(),
    val downbeats: List<Double> = emptyList(),
    val phrases: List<Double> = emptyList(),
    val firstBeatSec: Double = 0.0,
    val eqLow: Float = 1f,
    val eqMid: Float = 1f,
    val eqHigh: Float = 1f,
    val killLow: Boolean = false,
    val killMid: Boolean = false,
    val killHigh: Boolean = false,
    val filterPos: Float = 0f,
    val echoWet: Float = 0f,
    val echoBeats: Double = 0.75,
    val trimGain: Float = 1f,
    val channelFader: Float = 1f,
    val cuePointMs: Long = 0L,
    val isCuePreviewing: Boolean = false,
    val hotCues: Map<Int, HotCue> = emptyMap(),
    val loop: BeatLoopState = BeatLoopState(),
    val waveform: MixWaveform.Bands? = null,
    val meterPeak: Float = 0f,
    val meterRms: Float = 0f,
) {
    val effectiveBpm: Double
        get() = if (analyzedBpm > 0.0) analyzedBpm * (1.0 + pitchPercent / 100.0) else 0.0

    val playbackSpeed: Float
        get() = (1f + pitchPercent / 100f).coerceIn(DjMath.MIN_PITCH_SPEED, DjMath.MAX_PITCH_SPEED)
}

/** Console-wide dual-deck state observed by UI components. */
data class ManualDjState(
    val active: Boolean = false,
    val resetGeneration: Long = 0L,
    val deckA: DeckState = DeckState(DeckId.A),
    val deckB: DeckState = DeckState(DeckId.B),
    val masterDeck: DeckId = DeckId.A,
    val crossfader: Float = -1f,
    val crossfaderCurve: CrossfaderCurve = CrossfaderCurve.SMOOTH,
    val headroomTrim: Boolean = true,
    val autoCue: Boolean = true,
    val defaultBlendBars: Int = 8,
    val harmonicRelation: String = "",
    val harmonicScore: Double = 0.5,
    val beatDeltaBpm: Double = 0.0,
    val phaseErrorBeats: Double = 0.0,
    val autoBlendActive: Boolean = false,
    val autoBlendProgress: Float = 0f,
    val autoBlendBars: Int = 8,
    val autoBlendTargetDeck: DeckId = DeckId.B,
    val statusNote: String? = null,
)

/** Deterministic DJ mixer math: crossfader contours, channel scaling, bipolar filter sweeps, tempo sync, and loop snapping. */
object DjMath {
    const val MIN_PITCH_PERCENT = -16f
    const val MAX_PITCH_PERCENT = 16f
    const val MIN_PITCH_SPEED = 0.84f
    const val MAX_PITCH_SPEED = 1.16f
    val LOOP_BEAT_OPTIONS = listOf(0.25, 0.5, 1.0, 2.0, 4.0, 8.0, 16.0)
    val ECHO_BEAT_OPTIONS = listOf(0.25, 0.5, 0.75, 1.0)
    val BLEND_BAR_OPTIONS = listOf(4, 8, 16)

    /**
     * Maps crossfader position [x] in `-1f..+1f` (`-1f` full A, `+1f` full B) and [curve]
     * into linear channel gains `(gainA, gainB)` in `0f..1f`.
     */
    fun crossfaderGains(x: Float, curve: CrossfaderCurve): Pair<Float, Float> {
        val clamped = x.coerceIn(-1f, 1f)
        val t = ((clamped + 1f) * 0.5f).coerceIn(0f, 1f)
        return when (curve) {
            CrossfaderCurve.SMOOTH -> {
                val theta = t * (PI.toFloat() * 0.5f)
                cos(theta).coerceIn(0f, 1f) to sin(theta).coerceIn(0f, 1f)
            }
            CrossfaderCurve.BLEND -> {
                (1f - t).coerceIn(0f, 1f) to t
            }
            CrossfaderCurve.CUT -> {
                val gainA = if (clamped > 0.78f) ((1f - clamped) / 0.22f).coerceIn(0f, 1f) else 1f
                val gainB = if (clamped < -0.78f) ((clamped + 1f) / 0.22f).coerceIn(0f, 1f) else 1f
                gainA to gainB
            }
        }
    }

    /**
     * Combines channel fader positions (`0f..1f`), crossfader (`-1f..+1f`), and optional peak-safe
     * center headroom trim into `(playerVolumeA, playerVolumeB, sinkTrim)`.
     */
    fun mixVolumes(
        faderA: Float,
        faderB: Float,
        crossfader: Float,
        curve: CrossfaderCurve,
        headroomTrim: Boolean,
    ): Triple<Float, Float, Float> {
        val (xfA, xfB) = crossfaderGains(crossfader, curve)
        // Smooth audio taper (~1.35 curve gives natural control near the top of the fader).
        val chA = faderA.coerceIn(0f, 1f).pow(1.35f)
        val chB = faderB.coerceIn(0f, 1f).pow(1.35f)
        val rawA = (chA * xfA).coerceIn(0f, 1f)
        val rawB = (chB * xfB).coerceIn(0f, 1f)
        if (!headroomTrim) return Triple(rawA, rawB, 1f)
        val sum = rawA + rawB
        val trim = if (sum > 1.05f) {
            (1f / (1f + 0.30f * (sum - 1f))).coerceIn(0.68f, 1f)
        } else {
            1f
        }
        return Triple(rawA, rawB, trim)
    }

    /**
     * Converts bipolar single-knob filter position `-1f..+1f` into `(lowPassHz, highPassHz)` for
     * [TransitionFilterProcessor.setCutoffs]. Center deadzone `[-0.03, +0.03]` parks flat (`20kHz, 20Hz`).
     */
    fun filterCutoffsFor(pos: Float): Pair<Float, Float> {
        val p = pos.coerceIn(-1f, 1f)
        if (abs(p) < 0.03f) {
            return TransitionFilterProcessor.OPEN_HZ to TransitionFilterProcessor.OFF_HZ
        }
        return if (p < 0f) {
            val t = ((-p - 0.03f) / 0.97f).coerceIn(0f, 1f)
            val lpf = (18_000.0 * (120.0 / 18_000.0).pow(t.toDouble())).toFloat()
            lpf to TransitionFilterProcessor.OFF_HZ
        } else {
            val t = ((p - 0.03f) / 0.97f).coerceIn(0f, 1f)
            val hpf = (25.0 * (2_000.0 / 25.0).pow(t.toDouble())).toFloat()
            TransitionFilterProcessor.OPEN_HZ to hpf
        }
    }

    /** Computes BPM-synced delay time in seconds clamped to [TransitionFilterProcessor]'s buffer limit. */
    fun echoDelaySeconds(bpm: Double, beats: Double): Float {
        val safeBpm = if (bpm in 40.0..220.0) bpm else 120.0
        val raw = (60.0 / safeBpm) * beats.coerceIn(0.125, 2.0)
        return raw.toFloat().coerceIn(0.06f, 0.95f)
    }

    /**
     * Pitch percentage offset (`-16f..+16f`) required on a deck with natural [ownRawBpm]
     * to tempo-lock onto [targetEffectiveBpm] (folding across double/half-time octaves).
     */
    fun syncedPitchPercent(targetEffectiveBpm: Double, ownRawBpm: Double): Float {
        if (targetEffectiveBpm <= 0.0 || ownRawBpm <= 0.0) return 0f
        val aligned = HarmonicWheel.alignedBpm(targetEffectiveBpm, ownRawBpm)
        if (aligned <= 0.0) return 0f
        val rawPct = ((targetEffectiveBpm / aligned) - 1.0) * 100.0
        return rawPct.toFloat().coerceIn(MIN_PITCH_PERCENT, MAX_PITCH_PERCENT)
    }

    /**
     * Computes signed sub-beat phase difference in `[-0.5, +0.5)` between slave and master beat grids.
     * `0.0` indicates beat phase alignment; positive means slave leads slightly ahead of master.
     */
    fun phaseOffsetBeats(
        masterBpm: Double,
        masterFirstBeatSec: Double,
        masterPosSec: Double,
        slaveBpm: Double,
        slaveFirstBeatSec: Double,
        slavePosSec: Double,
    ): Double {
        if (masterBpm <= 0.0 || slaveBpm <= 0.0) return 0.0
        val mPeriod = 60.0 / masterBpm
        val sPeriod = 60.0 / slaveBpm
        val mPhase = positiveFrac((masterPosSec - masterFirstBeatSec) / mPeriod)
        val sPhase = positiveFrac((slavePosSec - slaveFirstBeatSec) / sPeriod)
        var diff = sPhase - mPhase
        if (diff >= 0.5) diff -= 1.0
        if (diff < -0.5) diff += 1.0
        return diff
    }

    /**
     * Snaps a quantized loop window `(startMs, endMs)` of length [beats] starting from the beat grid
     * nearest [posSec]. Uses fallback 120 BPM only when track BPM is completely unmeasured.
     */
    fun snappedLoopWindow(
        posSec: Double,
        beats: Double,
        bpm: Double,
        firstBeatSec: Double,
        durationSec: Double,
    ): Pair<Long, Long>? {
        val dur = durationSec.takeIf { it.isFinite() && it > 0.5 } ?: return null
        val safeBpm = if (bpm in 40.0..220.0) bpm else 120.0
        val beatSec = 60.0 / safeBpm
        val anchor0 = firstBeatSec.takeIf { it.isFinite() && it >= 0.0 && it < dur } ?: 0.0
        val k = round((posSec - anchor0) / beatSec)
        val snappedStart = (anchor0 + k * beatSec).coerceIn(0.0, max(0.0, dur - 0.12))
        val loopLen = max(0.10, beats * beatSec)
        val startMs = (snappedStart * 1000.0).toLong()
        val endMs = ((minOf(dur, snappedStart + loopLen)) * 1000.0).toLong()
        if (endMs - startMs < 90L) return null
        return startMs to endMs
    }

    /**
     * Decides whether Deck B should assume primary playback focus when closing DJ Desk.
     *
     * Handles both crossfader/channel dominance when both decks hold tracks and the
     * empty-Deck-A case (e.g. opened from Track Menu "Load to DJ Deck B" with no song playing).
     */
    fun isDeckBDominant(
        hasDeckATrack: Boolean,
        deckAPlaying: Boolean,
        hasDeckBTrack: Boolean,
        deckBPlaying: Boolean,
        volA: Float,
        volB: Float,
        crossfader: Float,
    ): Boolean {
        if (!hasDeckBTrack) return false
        if (!deckBPlaying && deckAPlaying) return false
        if (!hasDeckATrack) {
            return (deckBPlaying && (volB > 0.05f || crossfader >= -0.2f)) || crossfader > 0.2f
        }
        return volB > volA + 0.05f || (crossfader > 0.2f && !deckAPlaying)
    }

    /** Formats fractional beat labels cleanly for UI (`"1/4"`, `"1/2"`, `"1"`, `"4"`, `"16"`). */
    fun formatBeats(beats: Double): String = when {
        abs(beats - 0.25) < 0.01 -> "1/4"
        abs(beats - 0.5) < 0.01 -> "1/2"
        abs(beats - 0.75) < 0.01 -> "3/4"
        else -> beats.toInt().toString()
    }

    private fun positiveFrac(value: Double): Double {
        val f = value - floor(value)
        return if (f < 0.0) f + 1.0 else f
    }
}


/** Reset performance controls without discarding loaded media or its analysis. */
internal fun DeckState.resetControls(positionMs: Long, nowNanos: Long): DeckState = copy(
    isPlaying = false, clock = DeckClock(positionMs, nowNanos, 1f, false),
    pitchPercent = 0f, syncEnabled = false,
    eqLow = 1f, eqMid = 1f, eqHigh = 1f,
    killLow = false, killMid = false, killHigh = false,
    filterPos = 0f, echoWet = 0f, echoBeats = 0.75,
    trimGain = 1f, channelFader = 1f, cuePointMs = 0L,
    isCuePreviewing = false, hotCues = emptyMap(), loop = BeatLoopState(),
    meterPeak = 0f, meterRms = 0f,
)
