package app.aether.automix

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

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
    val lCutActive: Boolean = false,
    val plannedOutSec: Double = 0.0,
    val plannedInSec: Double = 0.0,
)

/** Best matched L-cut transition window found anywhere across both songs. */
data class BestMatchPair(
    val outStart: Double,
    val outEnd: Double,
    val inCue: Double,
    val inDrop: Double,
    val overlapSeconds: Double,
    val overlapBeats: Int,
    val bassSwapFraction: Double,
    val vocalOverlap: Double,
    val energyContinuity: Double,
    val score: Double,
    val outType: String,
    val inType: String,
)

private const val LCUT_MIN_OUT_FRACTION = 0.32
private const val LCUT_MIN_OUT_SECONDS = 22.0
private const val LCUT_MAX_IN_FRACTION = 0.70
private const val LCUT_MIN_IN_REMAINING_SECONDS = 20.0
private const val LCUT_MIN_OVERLAP_SECONDS = 4.0
private const val LCUT_MAX_OVERLAP_SECONDS = 28.0

private data class AnchorCandidate(
    val time: Double,
    val type: String,
    val bonus: Double,
)

private fun effectiveDownbeatsFor(analysis: TrackAnalysis, length: Double, beatSeconds: Double): List<Double> {
    if (analysis.downbeats.isNotEmpty()) return analysis.downbeats
    if (analysis.bpm !in 40.0..220.0 || beatSeconds <= 0.0 || length <= 1.0) return emptyList()
    val barSeconds = beatSeconds * 4.0
    val anchor0 = analysis.firstBeat.takeIf { it.isFinite() && it >= 0.0 && it < length } ?: 0.25
    return generateSequence(anchor0) { it + barSeconds }.takeWhile { it < length - 0.5 }.toList()
}

private fun addDedupedAnchor(
    dest: MutableList<AnchorCandidate>,
    candidate: AnchorCandidate,
    minSpacing: Double,
) {
    if (!candidate.time.isFinite() || candidate.time < 0.0) return
    val existingIdx = dest.indexOfFirst { abs(it.time - candidate.time) < minSpacing }
    if (existingIdx < 0) {
        dest += candidate
    } else if (candidate.bonus > dest[existingIdx].bonus) {
        dest[existingIdx] = candidate
    }
}

private fun collectExitAnchors(
    analysis: TrackAnalysis,
    length: Double,
    beatSeconds: Double,
    minExit: Double,
    contentEnd: Double,
): List<AnchorCandidate> {
    val barSeconds = beatSeconds * 4.0
    val spacing = max(2.0, barSeconds)
    val tol = max(0.6, beatSeconds * 2.0)
    val downbeats = effectiveDownbeatsFor(analysis, length, beatSeconds)
    val result = mutableListOf<AnchorCandidate>()

    fun snapExit(raw: Double, isTail: Boolean = false): Double {
        val clipped = raw.coerceIn(minExit, contentEnd)
        return if (isTail && abs(clipped - contentEnd) < 0.75) {
            clipped
        } else {
            onDownbeatBefore(analysis.copy(downbeats = downbeats), clipped, tol).coerceIn(minExit, contentEnd)
        }
    }

    for (c in analysis.mixOutCandidates) {
        if (c.time in minExit..contentEnd) {
            addDedupedAnchor(
                result,
                AnchorCandidate(snapExit(c.time), c.type, 0.14 * c.score.coerceIn(0.2, 1.0)),
                spacing,
            )
        }
    }
    for (p in analysis.phraseBoundaries) {
        if (p in minExit..contentEnd) {
            addDedupedAnchor(result, AnchorCandidate(snapExit(p), "phrase", 0.12), spacing)
        }
    }
    if (analysis.outroStartTime in minExit..contentEnd) {
        addDedupedAnchor(result, AnchorCandidate(snapExit(analysis.outroStartTime), "outro_start", 0.13), spacing)
    }
    if (analysis.mixOutTime in minExit..contentEnd) {
        addDedupedAnchor(result, AnchorCandidate(snapExit(analysis.mixOutTime), "mix_out", 0.14), spacing)
    }
    if (contentEnd >= minExit) {
        addDedupedAnchor(result, AnchorCandidate(snapExit(contentEnd, isTail = true), "content_end", 0.08), spacing)
    }

    val barStride = 4
    var barIndex = 0
    for (db in downbeats) {
        if (db in minExit..contentEnd) {
            if (barIndex % barStride == 0) {
                addDedupedAnchor(result, AnchorCandidate(db, "phrase_grid", 0.05), spacing)
            }
            barIndex++
        }
    }

    return result.sortedBy { it.time }
}

private fun collectEntryAnchors(
    nextAnalysis: TrackAnalysis,
    inLength: Double,
    inBeatSeconds: Double,
): List<AnchorCandidate> {
    val barSeconds = inBeatSeconds * 4.0
    val spacing = max(2.0, barSeconds)
    val tol = max(0.6, inBeatSeconds * 2.0)
    val audibleStart = audibleStartOf(nextAnalysis)
    val downbeats = effectiveDownbeatsFor(nextAnalysis, max(inLength, audibleStart + 45.0), inBeatSeconds)
    val maxIn = if (inLength > 0.0) {
        val tailReserve = max(LCUT_MIN_IN_REMAINING_SECONDS, inLength * 0.25)
        max(audibleStart + 2.0, min(inLength * LCUT_MAX_IN_FRACTION, inLength - tailReserve))
    } else {
        audibleStart + 45.0
    }

    val result = mutableListOf<AnchorCandidate>()
    fun snapEntry(raw: Double): Double {
        if (raw <= audibleStart + 0.5) return raw.coerceAtLeast(audibleStart)
        return (nearestValue(downbeats, raw, tol) ?: raw).coerceIn(audibleStart, maxIn)
    }

    for (ranked in rankMixInCandidates(nextAnalysis)) {
        if (ranked.time in audibleStart..maxIn) {
            addDedupedAnchor(
                result,
                AnchorCandidate(snapEntry(ranked.time), ranked.type, (ranked.rankScore * 0.14).coerceIn(0.0, 0.20)),
                spacing,
            )
        }
    }
    if (nextAnalysis.mixInTime in audibleStart..maxIn) {
        addDedupedAnchor(result, AnchorCandidate(snapEntry(nextAnalysis.mixInTime), "mix_in", 0.14), spacing)
    }
    for (p in nextAnalysis.phraseBoundaries) {
        if (p in audibleStart..maxIn) {
            addDedupedAnchor(result, AnchorCandidate(snapEntry(p), "phrase", 0.13), spacing)
        }
    }
    addDedupedAnchor(result, AnchorCandidate(audibleStart, "intro", 0.04), spacing)

    val barStride = 4
    var barIndex = 0
    for (db in downbeats) {
        if (db in audibleStart..maxIn) {
            if (barIndex % barStride == 0) {
                addDedupedAnchor(result, AnchorCandidate(db, "phrase_grid", 0.06), spacing)
            }
            barIndex++
        }
    }
    return result.sortedBy { it.time }
}

/**
 * Searches across compatible exit phrases of [analysis] (`32%..100%`, or immediate next downbeat
 * when [allowEarlyExit] is true) and entry phrases anywhere in [nextAnalysis] (`0%..70%`) to pick
 * the cleanest musical L-cut pair without mid-vocal collisions or dead gaps.
 */
fun findBestAnywhereMatch(
    analysis: TrackAnalysis,
    nextAnalysis: TrackAnalysis,
    duration: Double,
    nextDuration: Double,
    style: DjRemixStyle = DjRemixStyle.ADAPTIVE,
    currentTime: Double = 0.0,
    allowEarlyExit: Boolean = false,
    leadSeconds: Double = 1.1,
    minExitOverride: Double? = null,
    preferredOutFraction: Double? = null,
    preferredInFraction: Double? = null,
    preferredBars: Int? = null,
): BestMatchPair? {
    val outLength = max(duration, analysis.duration)
    if (outLength <= 4.0) return null
    val inLength = max(nextDuration, nextAnalysis.duration)

    val outBpm = analysis.bpm
    val inBpm = nextAnalysis.bpm
    if (!allowEarlyExit && (outBpm !in 40.0..220.0 || inBpm !in 40.0..220.0)) return null
    val outBeatSec = if (outBpm in 40.0..220.0) 60.0 / outBpm else 0.5
    val barSec = outBeatSec * 4.0
    val outDownbeats = effectiveDownbeatsFor(analysis, outLength, outBeatSec)

    val tempoMatchable = outBpm in 40.0..220.0 && inBpm in 40.0..220.0 && stretchReachable(outBpm, inBpm)
    val alignedInBpm = if (tempoMatchable) alignTempoOctave(outBpm, inBpm) else inBpm
    val inBeatSec = if (alignedInBpm in 40.0..220.0) 60.0 / alignedInBpm else outBeatSec
    val mediaRatio = if (tempoMatchable && alignedInBpm > 0.0) roundRate(outBpm / alignedInBpm) else 1.0
    val inRate = when {
        !tempoMatchable -> 1.0
        allowEarlyExit -> mediaRatio.coerceIn(MIN_INCOMING_RATE, MAX_INCOMING_RATE)
        else -> incomingRateFor(mediaRatio, advanced = true)
    }
    val outRate = if (tempoMatchable && !allowEarlyExit) outgoingRateFor(mediaRatio, advanced = true) else 1.0
    val timelineScale = if (tempoMatchable) inRate / outRate else 1.0

    val outMean = meanEnergy(analysis.energyCurve)
    val inMean = meanEnergy(nextAnalysis.energyCurve)
    val inLowRef = lowEnergyReference(nextAnalysis.lowEnergyCurve)
    val audibleStart = audibleStartOf(nextAnalysis)

    val desiredBars = when (style) {
        DjRemixStyle.CLUB_LOOP -> 12
        DjRemixStyle.HARMONIC -> if (harmonicallyCompatible(trustedKey(analysis), trustedKey(nextAnalysis))) 12 else 8
        DjRemixStyle.ADAPTIVE -> 8
    }

    val safeNow = currentTime.coerceIn(0.0, max(0.0, outLength - 1.5))
    val immediateStart = if (allowEarlyExit) {
        val beats = analysis.tailBeats?.beats?.ifEmpty { null }
            ?: analysis.headBeats?.beats?.ifEmpty { null }
            ?: if (outBpm in 40.0..220.0) {
                val anchor0 = analysis.firstBeat.takeIf { it.isFinite() && it >= 0.0 } ?: 0.25
                generateSequence(anchor0) { it + outBeatSec }.takeWhile { it < outLength - 0.5 }.toList()
            } else {
                emptyList()
            }
        if (leadSeconds < 0.5) {
            val earliest = min(safeNow + leadSeconds.coerceAtLeast(0.12), outLength - 1.5)
            outDownbeats.firstOrNull { it >= earliest && it <= safeNow + outBeatSec * 2.0 + leadSeconds }
                ?: beats.firstOrNull { it >= earliest && it <= safeNow + outBeatSec + leadSeconds + 0.15 }
                ?: earliest
        } else {
            val earliest = min(safeNow + max(0.5, leadSeconds), outLength - 1.5)
            outDownbeats.firstOrNull { it >= earliest && it <= safeNow + barSec + leadSeconds }
                ?: beats.firstOrNull { it >= earliest && it <= safeNow + 3.0 }
                ?: earliest
        }
    } else {
        0.0
    }

    val contentEnd = analysis.contentEndTime.takeIf { it.isFinite() && it > 2.0 && it <= outLength } ?: outLength
    val outAnchors: List<AnchorCandidate> = if (allowEarlyExit) {
        val fitMax = (contentEnd - immediateStart).coerceAtLeast(1.5)
        val barOptions = listOf(8, 4, desiredBars).distinct()
        val list = barOptions.mapNotNull { bars ->
            val len = bars * barSec
            if (len in LCUT_MIN_OVERLAP_SECONDS..LCUT_MAX_OVERLAP_SECONDS && len <= fitMax) {
                val end = immediateStart + len
                AnchorCandidate(end, "immediate_${bars}bar", if (bars >= 8) 0.12 else 0.08)
            } else {
                null
            }
        }
        list.ifEmpty {
            listOf(AnchorCandidate(min(contentEnd, immediateStart + min(fitMax, 12.0)), "immediate_tail", 0.05))
        }
    } else {
        val minFrac = if (preferredOutFraction != null) 0.22 else LCUT_MIN_OUT_FRACTION
        val defaultMinExit = max(if (preferredOutFraction != null) 16.0 else LCUT_MIN_OUT_SECONDS, outLength * minFrac)
            .coerceAtMost(max(4.0, contentEnd - 2.0))
        val minExit = (minExitOverride ?: defaultMinExit).coerceAtMost(contentEnd)
        val collected = collectExitAnchors(analysis, outLength, outBeatSec, minExit, contentEnd).toMutableList()
        if (preferredOutFraction != null) {
            val targetOut = (preferredOutFraction.coerceIn(0.20, 0.96) * outLength).coerceIn(minExit, contentEnd)
            val snapped = onDownbeatBefore(analysis.copy(downbeats = outDownbeats), targetOut, max(0.8, outBeatSec * 2.0))
                .coerceIn(minExit, contentEnd)
            addDedupedAnchor(collected, AnchorCandidate(snapped, "ai_api_exit", 0.28), max(1.0, outBeatSec * 2.0))
        }
        collected.sortedBy { it.time }
    }

    val rawInAnchors = collectEntryAnchors(nextAnalysis, inLength, inBeatSec).toMutableList()
    if (preferredInFraction != null && inLength > 0.0) {
        val tailReserve = max(LCUT_MIN_IN_REMAINING_SECONDS, inLength * 0.25)
        val maxIn = max(audibleStart + 2.0, min(inLength * LCUT_MAX_IN_FRACTION, inLength - tailReserve))
        val targetIn = (preferredInFraction.coerceIn(0.0, 0.72) * inLength).coerceIn(audibleStart, maxIn)
        val inDownbeats = effectiveDownbeatsFor(nextAnalysis, max(inLength, audibleStart + 45.0), inBeatSec)
        val snappedIn = (nearestValue(inDownbeats, targetIn, max(0.8, inBeatSec * 2.0)) ?: targetIn)
            .coerceIn(audibleStart, maxIn)
        addDedupedAnchor(rawInAnchors, AnchorCandidate(snappedIn, "ai_api_entry", 0.28), max(1.0, inBeatSec * 2.0))
    }
    val inAnchors = rawInAnchors.sortedBy { it.time }
    if (outAnchors.isEmpty() || inAnchors.isEmpty()) return null

    var best: BestMatchPair? = null
    for (outAnchor in outAnchors) {
        val outEnd = outAnchor.time
        val outStart: Double
        val overlapSec: Double
        val overlapBars: Int
        if (allowEarlyExit) {
            outStart = immediateStart
            overlapSec = (outEnd - outStart).coerceAtLeast(1.5)
            overlapBars = (overlapSec / barSec).roundToInt().coerceAtLeast(1)
        } else {
            val barChoices = buildList {
                if (preferredBars != null) add(preferredBars.coerceIn(4, 16))
                add(desiredBars)
                add((desiredBars - 4).coerceAtLeast(4))
                add(8)
                add(4)
            }.distinct()
            val chosenBars = barChoices.firstOrNull { bars ->
                val sec = bars * barSec
                sec in LCUT_MIN_OVERLAP_SECONDS..LCUT_MAX_OVERLAP_SECONDS && outEnd - sec >= 5.0
            } ?: floor(min(outEnd - 5.0, LCUT_MAX_OVERLAP_SECONDS) / barSec).toInt().coerceAtLeast(1)
            if (chosenBars <= 0) continue
            val rawStart = (outEnd - chosenBars * barSec).coerceAtLeast(5.0)
            outStart = onDownbeatBefore(analysis.copy(downbeats = outDownbeats), rawStart, outBeatSec * 2.0)
                .coerceAtLeast(4.0)
            overlapSec = (outEnd - outStart).coerceAtLeast(1.5)
            if (overlapSec < LCUT_MIN_OVERLAP_SECONDS && outEnd > 6.0) continue
            overlapBars = (overlapSec / barSec).roundToInt().coerceAtLeast(1)
        }
        val overlapBeats = (overlapBars * 4).coerceAtLeast(4)
        val outMid = outStart + overlapSec * 0.50

        for (inAnchor in inAnchors) {
            val inDrop = inAnchor.time
            val targetPreRoll = overlapSec * 0.50 * timelineScale
            val inCue = if (inDrop - targetPreRoll >= audibleStart) {
                inDrop - targetPreRoll
            } else {
                audibleStart
            }
            val inHandoff = inCue + overlapSec * timelineScale
            if (inLength > 0.0 && inHandoff > inLength - 10.0) continue

            val rawSwap = if (inDrop - inCue > 0.5 * barSec * timelineScale) {
                ((inDrop - inCue) / (overlapSec * timelineScale)).coerceIn(0.36, 0.62)
            } else {
                bassSwapFractionFor(
                    analysis = analysis,
                    nextAnalysis = nextAnalysis,
                    transitionStart = outStart,
                    incomingCueTime = inCue,
                    outgoingBeatSeconds = outBeatSec,
                    incomingBeatSeconds = inBeatSec,
                    overlapSeconds = overlapSec,
                    overlapBeats = overlapBeats,
                ).coerceIn(0.36, 0.64)
            }

            // Vocal collision analysis (asymmetric L-cut aware).
            val simultaneous = simultaneousVocalFraction(
                outgoing = analysis,
                incoming = nextAnalysis,
                outStart = outStart,
                outEnd = outEnd,
                inStart = inCue,
                rate = timelineScale,
            )
            val preInVocal = vocalActivityBetween(nextAnalysis, inCue, min(inDrop + 0.25, inHandoff))
            val postOutVocal = vocalActivityBetween(analysis, outMid, outEnd)
            val preOutVocal = vocalActivityBetween(analysis, outStart, outMid)
            val postInVocal = vocalActivityBetween(nextAnalysis, inCue + overlapSec * 0.5 * timelineScale, inHandoff)
            val plannedClash = plannedVocalOverlap(analysis, nextAnalysis, outStart, outEnd, inCue, timelineScale)
            val windowClash = max(
                vocalOverlapAmount(preOutVocal, preInVocal),
                vocalOverlapAmount(postOutVocal, postInVocal),
            )
            val vocalOverlap = max(plannedClash, windowClash)

            val vocalScore = when {
                simultaneous != null -> when {
                    simultaneous <= 0.05 -> 0.44
                    simultaneous <= 0.16 -> 0.44 - (simultaneous - 0.05) * 3.5
                    else -> 0.05 - (simultaneous - 0.16) * 1.4
                }
                vocalOverlap <= 0.08 -> 0.24
                else -> 0.12 - vocalOverlap * 0.5
            }
            val cleanRunwayBonus = if (
                preInVocal != null && preInVocal < VOCAL_ACTIVE_THRESHOLD &&
                (postOutVocal == null || postOutVocal < VOCAL_ACTIVE_THRESHOLD)
            ) {
                0.10
            } else {
                0.0
            }

            // Energy continuity & dead-air avoidance.
            val outNorm = if (outMean > 0.0) {
                averageEnergy(analysis.energyCurve, outStart, outMid)?.div(outMean)?.coerceIn(0.0, 2.5)
            } else {
                null
            }
            val inCheckEnd = if (inLength > 0.0) {
                min(inLength, inDrop + max(4.0, overlapSec * 0.5) * timelineScale)
            } else {
                inDrop + max(4.0, overlapSec * 0.5) * timelineScale
            }
            val inNorm = if (inMean > 0.0) {
                averageEnergy(nextAnalysis.energyCurve, inDrop, inCheckEnd)?.div(inMean)?.coerceIn(0.0, 2.5)
            } else {
                null
            }
            val preInNorm = if (inMean > 0.0 && inDrop - inCue > 1.0) {
                averageEnergy(nextAnalysis.energyCurve, inCue, inDrop)?.div(inMean)?.coerceIn(0.0, 2.5)
            } else {
                inNorm
            }

            val energyContinuity = if (outNorm != null && inNorm != null) {
                (1.0 - min(1.0, abs(outNorm - inNorm) / 0.85)).coerceIn(0.0, 1.0)
            } else {
                0.55
            }
            var energyScore = energyContinuity * 0.36
            if (inNorm != null && inNorm < 0.28) energyScore -= 0.24
            if (outNorm != null && outNorm < 0.22) energyScore -= 0.16
            if (preInNorm != null && preInNorm < 0.12 && inDrop > audibleStart + 1.0) energyScore -= 0.14

            // Low-end kick arrival at incoming drop.
            val inKick = lowEnergyChange(nextAnalysis.lowEnergyCurve, inLowRef, inDrop, inBeatSec * 2.0)
            val bassScore = if (inKick != null && inKick > 0.08) (inKick * 0.22).coerceAtMost(0.18) else 0.0

            val tailProgressBonus = if (!allowEarlyExit) 0.015 * (outEnd / outLength).coerceIn(0.0, 1.0) else 0.0
            val aiOutBias = if (!allowEarlyExit && preferredOutFraction != null) {
                val d = abs((outEnd / outLength) - preferredOutFraction.coerceIn(0.20, 0.96))
                0.36 * (1.0 - min(1.0, d / 0.16))
            } else {
                0.0
            }
            val aiInBias = if (preferredInFraction != null && inLength > 0.0) {
                val d = abs((inDrop / inLength) - preferredInFraction.coerceIn(0.0, 0.72))
                0.36 * (1.0 - min(1.0, d / 0.16))
            } else {
                0.0
            }
            val totalScore = vocalScore + cleanRunwayBonus + energyScore + bassScore + outAnchor.bonus + inAnchor.bonus + tailProgressBonus + aiOutBias + aiInBias

            if (best == null || totalScore > best.score) {
                best = BestMatchPair(
                    outStart = outStart,
                    outEnd = outEnd,
                    inCue = inCue,
                    inDrop = inDrop,
                    overlapSeconds = overlapSec,
                    overlapBeats = overlapBeats,
                    bassSwapFraction = rawSwap,
                    vocalOverlap = vocalOverlap,
                    energyContinuity = energyContinuity,
                    score = totalScore,
                    outType = outAnchor.type,
                    inType = inAnchor.type,
                )
            }
        }
    }
    return best
}

/**
 * Plans a studio-smooth L-Cut best-match transition across both songs using [findBestAnywhereMatch].
 * Returns `null` when evidence is missing so callers can fall back to standard automix rules.
 */
fun planProDjLCutTransition(
    analysis: TrackAnalysis,
    nextAnalysis: TrackAnalysis,
    currentTime: Double = 0.0,
    duration: Double = 0.0,
    nextDuration: Double = 0.0,
    style: DjRemixStyle = DjRemixStyle.ADAPTIVE,
    advanced: Boolean = true,
    allowEarlyExit: Boolean = false,
    leadSeconds: Double = 1.1,
    policyReasons: List<String> = emptyList(),
    preferredOutFraction: Double? = null,
    preferredInFraction: Double? = null,
    fxGesture: DjFxGesture? = null,
    preferredBars: Int? = null,
): TransitionPlan? {
    val outLength = max(duration, analysis.duration)
    val inLength = max(nextDuration, nextAnalysis.duration)
    if (outLength <= 4.0) return null

    var match = findBestAnywhereMatch(
        analysis = analysis,
        nextAnalysis = nextAnalysis,
        duration = outLength,
        nextDuration = inLength,
        style = style,
        currentTime = currentTime,
        allowEarlyExit = allowEarlyExit,
        leadSeconds = leadSeconds,
        preferredOutFraction = preferredOutFraction,
        preferredInFraction = preferredInFraction,
        preferredBars = preferredBars,
    ) ?: return null

    // If user seeked past an earlier optimal phrase during natural playback, pick the best match ahead.
    if (!allowEarlyExit && match.outEnd <= currentTime + 1.5) {
        val ahead = findBestAnywhereMatch(
            analysis = analysis,
            nextAnalysis = nextAnalysis,
            duration = outLength,
            nextDuration = inLength,
            style = style,
            currentTime = currentTime,
            allowEarlyExit = false,
            minExitOverride = min(currentTime + 2.0, outLength),
            preferredOutFraction = preferredOutFraction,
            preferredInFraction = preferredInFraction,
            preferredBars = preferredBars,
        )
        if (ahead != null && ahead.outEnd > currentTime + 0.5) {
            match = ahead
        }
    }

    val outBpm = analysis.bpm
    val inBpm = nextAnalysis.bpm
    val tempoMatchable = outBpm in 40.0..220.0 && inBpm in 40.0..220.0 && stretchReachable(outBpm, inBpm)
    val alignedInBpm = if (tempoMatchable) alignTempoOctave(outBpm, inBpm) else inBpm
    val outBeatSec = if (outBpm in 40.0..220.0) 60.0 / outBpm else 0.5

    // Only defer severe unmatched clashes when not explicitly planned via AI API cues.
    val aiCurated = preferredOutFraction != null || preferredInFraction != null || preferredBars != null || fxGesture != null
    val outKey = trustedKey(analysis)
    val inKey = trustedKey(nextAnalysis)
    val keyClash = outKey.isNotBlank() && inKey.isNotBlank() && !harmonicallyCompatible(outKey, inKey)
    if (!allowEarlyExit && !aiCurated && !tempoMatchable && keyClash && match.vocalOverlap >= 0.45) {
        return null
    }

    val mediaRatio = if (tempoMatchable && alignedInBpm > 0.0) roundRate(outBpm / alignedInBpm) else 1.0
    val inRate = when {
        !tempoMatchable -> 1.0
        allowEarlyExit -> mediaRatio.coerceIn(MIN_INCOMING_RATE, MAX_INCOMING_RATE)
        else -> incomingRateFor(mediaRatio, advanced)
    }
    val outRate = if (tempoMatchable && !allowEarlyExit) outgoingRateFor(mediaRatio, advanced) else 1.0
    val ratioDelta = if (outBpm > 0.0 && alignedInBpm > 0.0) abs(1.0 - outBpm / alignedInBpm) else 1.0

    val styleMode = when {
        fxGesture == DjFxGesture.FILTER_SWEEP && !tempoMatchable -> TransitionStyle.DJ_FILTER
        tempoMatchable -> TransitionStyle.DJ_BLEND
        else -> TransitionStyle.DJ_FILTER
    }
    val variant = when {
        fxGesture == DjFxGesture.FILTER_SWEEP -> FilterTransitionVariant.SWEEP
        fxGesture == DjFxGesture.BASS_DROP && tempoMatchable -> FilterTransitionVariant.BASS_HANDOFF
        match.vocalOverlap >= 0.35 -> FilterTransitionVariant.SWEEP
        style == DjRemixStyle.HARMONIC -> FilterTransitionVariant.SWEEP
        tempoMatchable -> FilterTransitionVariant.BASS_HANDOFF
        else -> fallbackVariantFor(analysis, nextAnalysis, match.outEnd, outBeatSec)
    }
    val phaseLock = tempoMatchable &&
        analysis.beatConfidence >= MIN_DJ_CONFIDENCE &&
        nextAnalysis.beatConfidence >= MIN_DJ_CONFIDENCE

    val inHandoff = (match.inCue + match.overlapSeconds * (inRate / outRate)).let {
        if (inLength > 0.0) min(it, inLength - 1.0) else it
    }
    val started = currentTime >= match.outStart
    val reasonTag = if (allowEarlyExit) "mix-now-${style.key}" else if (started) "l-cut-${style.key}" else "before-l-cut-${style.key}"
    val curatedTag = if (aiCurated) {
        listOf("ai-api-curated")
    } else {
        emptyList()
    }

    return TransitionPlan(
        shouldStart = started,
        markerVisible = true,
        transitionStart = match.outStart,
        transitionEnd = match.outEnd,
        fadeSeconds = match.overlapSeconds,
        handoffStartSeconds = 0.0,
        handoffDuration = match.overlapSeconds,
        incomingCueTime = match.inCue,
        incomingHandoffTime = inHandoff,
        incomingPlaybackRate = inRate,
        outgoingPlaybackRate = outRate,
        pickupSeconds = audibleStartOf(nextAnalysis),
        transitionBeats = match.overlapBeats,
        bassSwap = tempoMatchable && (style != DjRemixStyle.HARMONIC || ratioDelta <= 0.12),
        bassSwapFraction = match.bassSwapFraction,
        transitionStyle = styleMode,
        filterSweep = if (styleMode == TransitionStyle.DJ_FILTER) FILTER_SWEEP * 0.78 else 0.0,
        filterVariant = variant,
        vocalOverlap = match.vocalOverlap,
        outgoingBpm = if (tempoMatchable) outBpm else 0.0,
        incomingBpm = if (tempoMatchable) alignedInBpm else 0.0,
        beatSeconds = if (outBpm in 40.0..220.0) outBeatSec else 0.0,
        phaseLock = phaseLock,
        echoSeconds = 0.0,
        policyReasons = (policyReasons + "l-cut-best-match" + curatedTag).distinct(),
        reason = reasonTag,
    )
}

/**
 * Plans an immediate beat-locked L-cut AI DJ transition ("Mix Now") starting cleanly on the next
 * beat/downbeat just ahead of [currentTime], matching anywhere into [nextAnalysis] where it blends best.
 */
fun planImmediateDjTransition(
    analysis: TrackAnalysis,
    nextAnalysis: TrackAnalysis,
    currentTime: Double,
    duration: Double,
    style: DjRemixStyle = DjRemixStyle.ADAPTIVE,
    leadSeconds: Double = 1.1,
    preferredOutFraction: Double? = null,
    preferredInFraction: Double? = null,
    fxGesture: DjFxGesture? = null,
    preferredBars: Int? = null,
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

    val earliestStart = min(
        safeNow + if (leadSeconds < 0.5) leadSeconds.coerceAtLeast(0.12) else max(0.5, leadSeconds),
        length - 1.2,
    )
    val effectiveDownbeats = if (analysis.downbeats.isNotEmpty()) {
        analysis.downbeats
    } else if (currentBpm in 40.0..220.0) {
        val anchor0 = analysis.firstBeat.takeIf { it.isFinite() && it >= 0.0 } ?: 0.25
        generateSequence(anchor0) { it + barSeconds }.takeWhile { it < length - 0.5 }.toList()
    } else {
        emptyList()
    }
    val allBeats = analysis.tailBeats?.beats?.ifEmpty { null } ?: analysis.headBeats?.beats.orEmpty()
    val anchorStart = if (leadSeconds < 0.5) {
        effectiveDownbeats.firstOrNull { it >= earliestStart && it <= safeNow + beatSeconds * 2.0 + leadSeconds }
            ?: allBeats.firstOrNull { it >= earliestStart && it <= safeNow + beatSeconds + leadSeconds + 0.15 }
            ?: earliestStart
    } else {
        effectiveDownbeats.firstOrNull { it >= earliestStart && it <= safeNow + barSeconds + leadSeconds }
            ?: allBeats.firstOrNull { it >= earliestStart && it <= safeNow + 3.0 }
            ?: earliestStart
    }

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

    // Search anywhere across Song B (0%..70%) for the cleanest phrase/drop L-cut match.
    planProDjLCutTransition(
        analysis = analysis,
        nextAnalysis = nextAnalysis,
        currentTime = safeNow,
        duration = length,
        nextDuration = nextAnalysis.duration,
        style = style,
        advanced = true,
        allowEarlyExit = true,
        leadSeconds = leadSeconds,
        preferredOutFraction = preferredOutFraction,
        preferredInFraction = preferredInFraction,
        fxGesture = fxGesture,
        preferredBars = preferredBars,
    )?.let { return it }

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

private fun smoothStep(u: Float): Float {
    val t = u.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/**
 * Uncatchable S-curve incoming L-cut fader gain (`0 -> 1`): zero-slope silent onset while Deck B
 * creeps in underneath Deck A's groove behind a sweeping high-pass, cresting past the bass swap.
 */
fun lCutRiseGain(progress: Float, swapAt: Float = 0.5f, vocalClash: Float = 0f): Float {
    val p = progress.coerceIn(0f, 1f)
    val swap = swapAt.coerceIn(0.32f, 0.64f)
    val entryEnd = (swap + 0.36f).coerceIn(0.68f, 0.92f)
    val s = smoothStep(p / entryEnd)
    val clashExp = 1f + vocalClash.coerceIn(0f, 1f) * 0.45f
    val shaped = s.pow(1.28f * clashExp)
    return sin(shaped.toDouble() * PI * 0.5).toFloat().coerceIn(0f, 1f)
}

/**
 * Uncatchable S-curve outgoing L-cut fader gain (`1 -> 0`): holds Deck A undisturbed while Deck B
 * establishes its bed underneath, then feathers softly off behind a closing low-pass with zero kink.
 */
fun lCutFallGain(progress: Float, swapAt: Float = 0.5f, vocalClash: Float = 0f): Float {
    val p = progress.coerceIn(0f, 1f)
    val swap = swapAt.coerceIn(0.32f, 0.64f)
    val clash = vocalClash.coerceIn(0f, 1f)
    val holdUntil = (minOf(swap * 0.64f, 0.26f) * (1f - 0.55f * clash)).coerceIn(0.05f, 0.26f)
    val s = smoothStep((p - holdUntil) / (1f - holdUntil))
    return cos(s.toDouble() * PI * 0.5).toFloat().coerceIn(0f, 1f)
}
