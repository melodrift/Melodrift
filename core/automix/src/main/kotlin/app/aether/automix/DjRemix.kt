package app.aether.automix

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** AI DJ mixing profile selectable live from the Now Playing DJ console or Sound settings. */
enum class DjRemixStyle(val key: String, val label: String) {
    /** Beatmatched blend + loop extension + vocal-aware bass/EQ swap. */
    ADAPTIVE("adaptive", "Adaptive"),

    /** Extended phrase-locked club blends (16/8 bars) with pronounced bass swap & loops. */
    CLUB_LOOP("club", "Club Loop"),

    /** Key-conscious melodic blends (8/4 bars) with smooth EQ/filter handoffs. */
    HARMONIC("harmonic", "Harmonic"),
    ;

    companion object {
        fun fromKey(raw: String?): DjRemixStyle =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: ADAPTIVE
    }
}

/** Harmonic Camelot Wheel & octave-aware BPM math shared by transition planning and queue AI. */
object HarmonicWheel {

    /** Maps a normalized note name to chromatic pitch class 0..11 (C = 0). */
    private val NOTE_TO_PITCH = mapOf(
        "c" to 0, "b#" to 0, "b♯" to 0,
        "c#" to 1, "c♯" to 1, "db" to 1, "d♭" to 1,
        "d" to 2,
        "d#" to 3, "d♯" to 3, "eb" to 3, "e♭" to 3,
        "e" to 4, "fb" to 4, "f♭" to 4,
        "f" to 5, "e#" to 5, "e♯" to 5,
        "f#" to 6, "f♯" to 6, "gb" to 6, "g♭" to 6,
        "g" to 7,
        "g#" to 8, "g♯" to 8, "ab" to 8, "a♭" to 8,
        "a" to 9,
        "a#" to 10, "a♯" to 10, "bb" to 10, "b♭" to 10,
        "b" to 11, "cb" to 11, "c♭" to 11,
    )

    // Camelot numbers (1..12) for Major keys indexed by chromatic pitch 0..11 (C = 8B, C# = 3B, ...).
    private val MAJOR_CAMELOT = intArrayOf(8, 3, 10, 5, 12, 7, 2, 9, 4, 11, 6, 1)

    // Camelot numbers (1..12) for Minor keys indexed by chromatic pitch 0..11 (C min = 5A, A min = 8A, ...).
    private val MINOR_CAMELOT = intArrayOf(5, 12, 7, 2, 9, 4, 11, 6, 1, 8, 3, 10)

    private val CAMELOT_REGEX = Regex("""^(1[0-2]|[1-9])\s*([abAB])$""")

    /** Parses analyzer key strings ("A♭ minor", "C# major") or Camelot codes ("8A") into (camelotNumber 1..12, letter "A"/"B"). */
    fun toCamelotParts(rawKey: String): Pair<Int, String>? {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) return null

        CAMELOT_REGEX.matchEntire(trimmed)?.let { m ->
            val num = m.groupValues[1].toIntOrNull() ?: return null
            val letter = m.groupValues[2].uppercase()
            return num to letter
        }

        val parts = trimmed.lowercase()
            .replace('♯', '#')
            .replace('♭', 'b')
            .split(Regex("""\s+"""))
            .filter { it.isNotBlank() }
        if (parts.isEmpty()) return null

        val note = parts[0]
        val mode = parts.getOrNull(1)
        val isMinor = when {
            mode == "minor" || mode == "min" || mode == "m" -> true
            mode == "major" || mode == "maj" -> false
            note.endsWith("m") && note.length >= 2 && note.dropLast(1) in NOTE_TO_PITCH -> true
            else -> false
        }
        val cleanNote = if (isMinor && mode == null && note.endsWith("m")) note.dropLast(1) else note
        val pitch = NOTE_TO_PITCH[cleanNote] ?: return null
        return if (isMinor) {
            MINOR_CAMELOT[pitch] to "A"
        } else {
            MAJOR_CAMELOT[pitch] to "B"
        }
    }

    /** Formats a track's analyzer key into a Camelot code like `"8A"` or `"11B"`, or blank if unknown. */
    fun toCamelot(rawKey: String): String =
        toCamelotParts(rawKey)?.let { (n, l) -> "$n$l" } ?: ""

    /**
     * Harmonic compatibility score in `[0.0, 1.0]`:
     * - Exact Camelot match: `1.0`
     * - Relative Major/Minor (`8A` <-> `8B`): `0.94`
     * - Adjacent circle step (`8A` <-> `7A`/`9A`): `0.90`
     * - Energy lift (+2 fifths same mode or ±1 cross-mode): `0.70`
     * - Unknown key on either side: `0.50`
     * - Clash: `0.15`
     */
    fun compatibility(leftKey: String, rightKey: String): Double {
        val left = toCamelotParts(leftKey) ?: return 0.5
        val right = toCamelotParts(rightKey) ?: return 0.5
        val (n1, l1) = left
        val (n2, l2) = right
        val diff = ((n2 - n1) % 12 + 12) % 12
        val absDiff = min(diff, 12 - diff)
        return when {
            n1 == n2 && l1 == l2 -> 1.0
            n1 == n2 && l1 != l2 -> 0.94
            absDiff == 1 && l1 == l2 -> 0.90
            diff == 2 && l1 == l2 -> 0.72
            absDiff == 1 && l1 != l2 -> 0.58
            diff == 7 && l1 == l2 -> 0.65
            else -> 0.15
        }
    }

    fun harmonicallyCompatible(leftKey: String, rightKey: String): Boolean =
        compatibility(leftKey, rightKey) >= 0.85

    fun harmonicRelation(leftKey: String, rightKey: String): String {
        val left = toCamelotParts(leftKey) ?: return ""
        val right = toCamelotParts(rightKey) ?: return ""
        val (n1, l1) = left
        val (n2, l2) = right
        val diff = ((n2 - n1) % 12 + 12) % 12
        val absDiff = min(diff, 12 - diff)
        return when {
            n1 == n2 && l1 == l2 -> "Key Match"
            n1 == n2 && l1 != l2 -> "Relative"
            absDiff == 1 && l1 == l2 -> "Harmonic ±1"
            diff == 2 && l1 == l2 -> "Energy Lift"
            diff == 7 && l1 == l2 -> "Semitone Shift"
            else -> "Cross-Key"
        }
    }

    /** Folds [candidateBpm] by octave (`×2` / `÷2`) into `[targetBpm]`'s nearest tempo neighborhood. */
    fun alignedBpm(targetBpm: Double, candidateBpm: Double): Double {
        if (targetBpm <= 0.0 || candidateBpm <= 0.0) return candidateBpm
        val candidates = listOf(candidateBpm * 0.5, candidateBpm, candidateBpm * 2.0)
        return candidates.minByOrNull { abs(it - targetBpm) / targetBpm } ?: candidateBpm
    }

    /** Normalized BPM proximity score in `[0.0, 1.0]`. Half/double-time equivalents score near `1.0`. */
    fun bpmCompatibility(leftBpm: Double, rightBpm: Double): Double {
        if (leftBpm <= 0.0 || rightBpm <= 0.0) return 0.5
        val aligned = alignedBpm(leftBpm, rightBpm)
        val delta = abs(aligned - leftBpm) / max(1.0, leftBpm)
        return when {
            delta <= 0.02 -> 1.0
            delta <= 0.06 -> 1.0 - (delta - 0.02) * 3.5 // 1.0 -> 0.86
            delta <= 0.12 -> 0.86 - (delta - 0.06) * 5.0 // 0.86 -> 0.56
            delta <= 0.25 -> 0.56 - (delta - 0.12) * 3.0 // 0.56 -> 0.17
            else -> 0.05
        }
    }

    /** Tempo percentage adjustment applied to incoming deck to lock onto [outgoingBpm]. */
    fun stretchPercent(outgoingBpm: Double, incomingBpm: Double): Double? {
        if (outgoingBpm <= 0.0 || incomingBpm <= 0.0) return null
        val aligned = alignedBpm(outgoingBpm, incomingBpm)
        if (aligned <= 0.0) return null
        return ((outgoingBpm / aligned) - 1.0) * 100.0
    }
}

/** Live dual-deck telemetry exposed from [AutomixController] to the Now Playing AI DJ console. */
data class DjTelemetry(
    val active: Boolean = false,
    val mixing: Boolean = false,
    val deckABpm: Double = 0.0,
    val deckACamelot: String = "",
    val deckAKey: String = "",
    val deckAVocalPct: Int = 0,
    val deckAEnergyPct: Int = 0,
    val deckBBpm: Double = 0.0,
    val deckBCamelot: String = "",
    val deckBKey: String = "",
    val deckBVocalPct: Int = 0,
    val deckBEnergyPct: Int = 0,
    val harmonicRelation: String = "",
    val harmonicScore: Double = 0.0,
    val stretchPercent: Double = 0.0,
    val strategyLabel: String = "",
    val style: DjRemixStyle = DjRemixStyle.ADAPTIVE,
    val barCount: Int = 0,
    val beatGridLocked: Boolean = false,
    val bassSwapActive: Boolean = false,
    val loopMixActive: Boolean = false,
    val vocalProtectionActive: Boolean = false,
)

/**
 * Plans an immediate bar-locked AI DJ transition ("Mix Now") starting cleanly on the next beat/downbeat
 * just ahead of [currentTime], bypassing end-of-track waiting while keeping full beatmatch, bass swap,
 * and vocal-safe EQ logic.
 */
fun planImmediateDjTransition(
    analysis: TrackAnalysis,
    nextAnalysis: TrackAnalysis,
    currentTime: Double,
    duration: Double,
    style: DjRemixStyle = DjRemixStyle.ADAPTIVE,
    leadSeconds: Double = 1.1,
): TransitionPlan {
    val length = max(duration, analysis.duration)
    if (length <= 0.0) return TransitionPlan(blocked = true, reason = "no-duration")

    val safeNow = currentTime.coerceIn(0.0, max(0.0, length - 0.5))
    val remaining = length - safeNow
    if (remaining < 1.5) {
        val overlap = max(0.8, remaining - 0.15)
        return TransitionPlan(
            shouldStart = true,
            markerVisible = true,
            transitionStart = safeNow,
            transitionEnd = safeNow + overlap,
            fadeSeconds = overlap,
            handoffDuration = overlap,
            incomingCueTime = nextAnalysis.audibleStartTime ?: 0.0,
            transitionStyle = TransitionStyle.EQUAL_POWER,
            reason = "mix-now-tail",
        )
    }

    val currentBpm = analysis.bpm
    val nextBpm = nextAnalysis.bpm
    val beatSeconds = if (currentBpm in 40.0..220.0) 60.0 / currentBpm else 0.5
    val barSeconds = beatSeconds * 4.0

    // Anchor Mix Now start onto the first upcoming downbeat >= safeNow + leadSeconds,
    // synthesizing a 4/4 grid from firstBeat when sparse provisional analysis has few downbeats.
    val earliestStart = min(safeNow + max(0.5, leadSeconds), length - 1.2)
    val effectiveDownbeats = if (analysis.downbeats.isNotEmpty()) {
        analysis.downbeats
    } else if (currentBpm in 40.0..220.0) {
        val anchor0 = analysis.firstBeat.takeIf { it.isFinite() && it >= 0.0 } ?: 0.25
        generateSequence(anchor0) { it + barSeconds }.takeWhile { it < length - 0.5 }.toList()
    } else {
        emptyList()
    }
    val allBeats = analysis.tailBeats?.beats?.ifEmpty { null } ?: analysis.headBeats?.beats.orEmpty()
    val anchorStart = effectiveDownbeats.firstOrNull { it >= earliestStart && it <= safeNow + barSeconds + leadSeconds }
        ?: allBeats.firstOrNull { it >= earliestStart && it <= safeNow + 3.0 }
        ?: earliestStart

    val maxFitOverlap = (length - anchorStart - 0.25).coerceAtLeast(1.5)
    val desiredBars = when (style) {
        DjRemixStyle.CLUB_LOOP -> 8
        DjRemixStyle.HARMONIC -> 8
        DjRemixStyle.ADAPTIVE -> 4
    }
    val rawOverlap = desiredBars * barSeconds
    val actualOverlap = when {
        rawOverlap <= maxFitOverlap -> rawOverlap
        4 * barSeconds <= maxFitOverlap -> 4 * barSeconds
        2 * barSeconds <= maxFitOverlap -> 2 * barSeconds
        else -> maxFitOverlap.coerceAtMost(8.0)
    }.coerceIn(2.0, 24.0)

    val alignedNext = HarmonicWheel.alignedBpm(currentBpm, nextBpm)
    val ratioDelta = if (currentBpm > 0.0 && alignedNext > 0.0) abs(1.0 - currentBpm / alignedNext) else 1.0
    val beatMatchable = currentBpm > 0.0 && nextBpm > 0.0 && ratioDelta <= 0.14
    val incomingRate = if (beatMatchable) {
        ((currentBpm / alignedNext).coerceIn(MIN_INCOMING_RATE, MAX_INCOMING_RATE) * 10000.0).roundToInt() / 10000.0
    } else {
        1.0
    }

    val nextLength = nextAnalysis.duration
    val cueBase = nextAnalysis.audibleStartTime ?: nextAnalysis.pickupTime ?: 0.0
    val dropBase = nextAnalysis.mixInTime.takeIf { it > 0.0 } ?: cueBase
    val incomingCue = when {
        style == DjRemixStyle.CLUB_LOOP && dropBase > actualOverlap * incomingRate && (nextLength <= 0.0 || dropBase + 4.0 < nextLength) ->
            (dropBase - actualOverlap * incomingRate).coerceAtLeast(cueBase)
        else -> cueBase.coerceAtLeast(0.0)
    }
    val handoffTime = (incomingCue + actualOverlap * incomingRate).let {
        if (nextLength > 0.0) min(it, nextLength - 1.0) else it
    }

    val bassSwap = beatMatchable && (style != DjRemixStyle.HARMONIC || ratioDelta <= 0.08)
    val transitionStyle = if (beatMatchable) TransitionStyle.DJ_BLEND else TransitionStyle.DJ_FILTER
    val vocalClash = (analysis.vocalProbability + nextAnalysis.vocalProbability) * 0.5
    val filterVariant = when {
        vocalClash >= 0.62 -> FilterTransitionVariant.SWEEP
        style == DjRemixStyle.CLUB_LOOP -> FilterTransitionVariant.BASS_HANDOFF
        else -> FilterTransitionVariant.ECHO_RIDE
    }

    val barsExecuted = (actualOverlap / barSeconds).roundToInt().coerceAtLeast(1)
    return TransitionPlan(
        shouldStart = safeNow >= anchorStart,
        markerVisible = true,
        transitionStart = anchorStart,
        transitionEnd = anchorStart + actualOverlap,
        fadeSeconds = actualOverlap,
        handoffStartSeconds = 0.0,
        handoffDuration = actualOverlap,
        incomingCueTime = incomingCue,
        incomingHandoffTime = handoffTime,
        incomingPlaybackRate = incomingRate,
        outgoingPlaybackRate = 1.0,
        pickupSeconds = cueBase,
        transitionBeats = barsExecuted * 4,
        bassSwap = bassSwap,
        transitionStyle = transitionStyle,
        filterSweep = if (transitionStyle == TransitionStyle.DJ_FILTER) 0.72 else 0.0,
        filterVariant = filterVariant,
        vocalOverlap = vocalClash,
        beatSeconds = if (beatMatchable) beatSeconds else 0.0,
        phaseLock = false,
        echoSeconds = 0.0,
        reason = "mix-now-${style.key}",
    )
}
