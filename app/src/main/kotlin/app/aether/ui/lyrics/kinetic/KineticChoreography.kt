package app.aether.ui.lyrics.kinetic

import app.aether.core.lyrics.LyricsLine
import app.aether.core.lyrics.WordTiming
import kotlin.math.abs

/** Structural typography role within a kinetic lyric beat. */
enum class KineticRole {
    /** Compact lead-in word stacked above the focal word. */
    Eyebrow,
    /** Dominant centerpiece word with peak scale and optional motion echo. */
    Hero,
    /** Punch word set inside a subtly tilted solid accent ribbon/card. */
    AccentBox,
    /** Expressive italic word set along the baseline or trailing cadence. */
    SubItalic,
}

/** Font voice paired with each kinetic word to mix serif, geometric sans, and script. */
enum class KineticFace {
    SansBlack,
    SansBold,
    SerifItalic,
    SerifDisplay,
    ClassicSerif,
}

/** Minimalist inline vector icon matched to concrete imagery in a lyric line. */
enum class KineticSymbol {
    Heart,
    BrokenHeart,
    Sparkles,
    Eye,
    Hundred,
    Shirt,
    Truck,
    Chain,
    Block,
    Rose,
    Diamond,
    Person,
    Crown,
    Fire,
    Moon,
    Sun,
    Bolt,
    Clock,
    Cash,
    Music,
}

/** One timed kinetic token positioned inside a [KineticBeat]. */
data class KineticWord(
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val role: KineticRole,
    val face: KineticFace,
    val sizeScale: Float,
    val tiltDeg: Float,
    val uppercase: Boolean,
    val hasEcho: Boolean,
    val underline: Boolean,
    val symbol: KineticSymbol? = null,
    val symbolAfter: Boolean = true,
)

/**
 * One compact horizontal row of 1–3 timed words displayed together during a [KineticLineStream]
 * so active phrases assemble word-by-word with horizontal re-centering and subtle camera tilt.
 */
data class KineticRow(
    val rowIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val tiltDeg: Float,
    val words: List<KineticWord>,
    val wordStartIndex: Int,
)

/** Continuous word stream for one [LyricsLine], grouped into staggered 2D horizontal rows. */
data class KineticLineStream(
    val lineIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val opposite: Boolean,
    val backgroundLine: String?,
    val gloss: String?,
    val words: List<KineticWord>,
    val rows: List<KineticRow> = emptyList(),
)

/** One poster-style visual phrase (typically 1–4 words) shown centered during [startMs]..[endMs]. */
data class KineticBeat(
    val lineIndex: Int,
    val beatIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val opposite: Boolean,
    val backgroundLine: String?,
    val gloss: String?,
    val archetype: Int,
    val words: List<KineticWord>,
)

/**
 * Splits timed [LyricsLine]s into balanced 2–4 word kinetic beats, pairs complementary
 * mixed typefaces/boxes, and attaches inline vector badges for imagery keywords.
 */
object KineticChoreographer {

    private data class SymbolHit(val symbol: KineticSymbol, val priority: Int, val preferAfter: Boolean)

    private val GLUE_WORDS = setOf(
        "a", "an", "and", "are", "as", "at", "be", "but", "by", "for", "from",
        "he", "her", "i", "im", "i'm", "in", "is", "it", "its", "it's", "my",
        "of", "on", "or", "our", "she", "so", "that", "the", "this", "to", "up",
        "was", "we", "with",
    )

    private val AD_LIB_WORDS = setOf(
        "ayy", "aye", "yeah", "yea", "ya", "woah", "whoa", "oh", "ooh", "uh",
        "huh", "hey", "ok", "okay", "yuh", "skrt", "tonight", "now", "forever",
    )

    private val CLAUSE_BREAK_PUNCT = charArrayOf(',', ';', '.', '!', '?', '…')

    private val KEYWORD_TABLE: Map<String, SymbolHit> = buildMap {
        fun add(symbol: KineticSymbol, priority: Int, preferAfter: Boolean, vararg words: String) {
            words.forEach { put(it, SymbolHit(symbol, priority, preferAfter)) }
        }
        add(KineticSymbol.Hundred, 10, false, "100", "hundred", "thousand", "million", "percent")
        add(KineticSymbol.Diamond, 10, true, "vvs", "vvss", "diamond", "diamonds", "ice", "crystal", "bling", "necklace", "chain", "ring", "rings", "gem")
        add(KineticSymbol.Rose, 10, true, "rose", "roses", "petal", "petals", "flower", "flowers", "bloom", "blossom", "leaf", "leaves")
        add(KineticSymbol.Heart, 10, false, "love", "loving", "loved", "loves", "heart", "hearts", "adore", "crush", "sweetheart", "darling")
        add(KineticSymbol.BrokenHeart, 10, false, "heartbreak", "broken", "broke", "pain", "cry", "crying", "tears", "tear", "lonely", "hurt")
        add(KineticSymbol.Shirt, 10, true, "jeans", "shirt", "shirts", "tee", "hoodie", "jacket", "coat", "fit", "outfit", "denim", "laurent")
        add(KineticSymbol.Truck, 10, true, "vans", "truck", "trucks", "car", "cars", "whip", "ride", "drive", "driving", "coupe", "wheels")
        add(KineticSymbol.Chain, 10, true, "tie", "tied", "ties", "knot", "knots", "link", "linked", "links")
        add(KineticSymbol.Block, 10, false, "block", "blocks", "stop", "never", "banned", "locked", "lock")
        add(KineticSymbol.Sparkles, 9, true, "star", "stars", "sparkle", "sparkles", "shine", "shining", "beautiful", "magic", "pretty", "glow", "glowing")
        add(KineticSymbol.Eye, 10, true, "look", "looking", "looks", "see", "seeing", "eye", "eyes", "watch", "watching", "stare", "vision")
        add(KineticSymbol.Crown, 9, true, "crown", "king", "kings", "queen", "queens", "royal", "throne", "prince", "princess")
        add(KineticSymbol.Fire, 9, true, "fire", "flame", "flames", "burn", "burning", "hot", "lit", "heat", "blaze", "smoke")
        add(KineticSymbol.Moon, 9, true, "night", "tonight", "midnight", "moon", "moonlight", "dark", "shadow", "shadows")
        add(KineticSymbol.Sun, 9, true, "sun", "sunshine", "sunlight", "bright", "gold", "golden", "morning", "dawn", "daylight")
        add(KineticSymbol.Bolt, 9, true, "flash", "lightning", "thunder", "electric", "fast", "rush", "strike")
        add(KineticSymbol.Clock, 8, false, "time", "clock", "wait", "waiting", "hour", "hours", "late", "minute", "minutes")
        add(KineticSymbol.Cash, 9, true, "money", "cash", "rich", "dollar", "dollars", "bank", "paid", "racks", "bills")
        add(KineticSymbol.Music, 9, true, "song", "songs", "sing", "singing", "music", "melody", "beat", "beats", "sound", "rhythm", "dance", "dancing")
        add(KineticSymbol.Person, 6, true, "girl", "girls", "shorty", "shorties", "baby", "babe", "brother", "brothers", "bro", "sister", "boy", "boys", "friend", "friends", "woman", "man")
        add(KineticSymbol.Person, 3, false, "you", "your", "youre", "you're")
    }

    /** Returns the [KineticSymbol] matched to [rawWord], if any, or null. */
    fun matchSymbol(rawWord: String): KineticSymbol? = hitFor(rawWord)?.symbol

    private fun hitFor(rawWord: String): SymbolHit? {
        val cleaned = normalizeToken(rawWord)
        if (cleaned.isEmpty()) return null
        return KEYWORD_TABLE[cleaned]
    }

    internal fun normalizeToken(raw: String): String =
        raw.lowercase()
            .replace(Regex("['’]s$"), "")
            .filter { it.isLetterOrDigit() }

    /**
     * Converts synced [lines] (and optional Romanised [glosses]) into ordered [KineticBeat]s.
     * Blank separator lines do not produce beats.
     */
    fun buildBeats(
        lines: List<LyricsLine>,
        glosses: List<String?> = emptyList(),
    ): List<KineticBeat> {
        if (lines.isEmpty()) return emptyList()
        val beats = ArrayList<KineticBeat>(lines.size * 2)
        var globalBeatIdx = 0

        lines.forEachIndexed { lineIdx, line ->
            if (line.text.isBlank()) return@forEachIndexed
            val nextLineStart = lines.drop(lineIdx + 1).firstOrNull { it.text.isNotBlank() }?.startMs
            val units = timedUnitsFor(line, nextLineStart)
            if (units.isEmpty()) return@forEachIndexed
            val lineEnd = WordTiming.end(line, nextLineStart)
            val gloss = glosses.getOrNull(lineIdx)?.takeIf { it.isNotBlank() }
            val lineGroups = groupUnitsIntoBeats(units)

            lineGroups.forEachIndexed { groupIdx, group ->
                val startMs = group.first().startMs
                val nextGroupStart = lineGroups.getOrNull(groupIdx + 1)?.first()?.startMs
                val endMs = (nextGroupStart ?: lineEnd).coerceAtLeast(startMs)
                val isLastOfLine = groupIdx == lineGroups.lastIndex
                val archetype = (globalBeatIdx + abs(group.first().text.hashCode())) % 3
                val styledWords = styleBeatWords(group, groupIdx, units.size, endMs, archetype)

                beats += KineticBeat(
                    lineIndex = lineIdx,
                    beatIndex = groupIdx,
                    startMs = startMs,
                    endMs = endMs,
                    opposite = line.opposite,
                    backgroundLine = if (isLastOfLine) line.background?.text?.takeIf { it.isNotBlank() } else null,
                    gloss = if (isLastOfLine) gloss else null,
                    archetype = archetype,
                    words = styledWords,
                )
                globalBeatIdx++
            }
        }
        return beats
    }

    /** Binary searches the active beat at [positionMs], or returns -1 when before the first beat or during a long rest. */
    fun beatAt(beats: List<KineticBeat>, positionMs: Long): Int {
        if (beats.isEmpty() || positionMs < beats.first().startMs) return -1
        var lo = 0
        var hi = beats.lastIndex
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (beats[mid].startMs <= positionMs) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        if (ans < 0) return -1
        val beat = beats[ans]
        // Clear stale beat across long instrumental gaps (> 4.5s past its end) when there's a later beat waiting.
        val nextStart = beats.getOrNull(ans + 1)?.startMs
        if (nextStart != null && positionMs > beat.endMs + 4_500L && positionMs < nextStart - 400L) {
            return -1
        }
        return ans
    }

    /** Groups adjacent [beats] sharing a [KineticBeat.lineIndex] into one continuous word stream per line. */
    fun buildLineStreams(beats: List<KineticBeat>): List<KineticLineStream> {
        if (beats.isEmpty()) return emptyList()
        val streams = ArrayList<KineticLineStream>()
        var idx = 0
        while (idx < beats.size) {
            val lineIndex = beats[idx].lineIndex
            val startMs = beats[idx].startMs
            var endMs = beats[idx].endMs
            val opposite = beats[idx].opposite
            var backgroundLine: String? = beats[idx].backgroundLine
            var gloss: String? = beats[idx].gloss
            val words = ArrayList<KineticWord>(beats[idx].words)
            var next = idx + 1
            while (next < beats.size && beats[next].lineIndex == lineIndex) {
                val b = beats[next]
                endMs = maxOf(endMs, b.endMs)
                if (!b.backgroundLine.isNullOrBlank()) backgroundLine = b.backgroundLine
                if (!b.gloss.isNullOrBlank()) gloss = b.gloss
                words.addAll(b.words)
                next++
            }
            if (words.isNotEmpty()) {
                streams += KineticLineStream(
                    lineIndex = lineIndex,
                    startMs = startMs,
                    endMs = endMs,
                    opposite = opposite,
                    backgroundLine = backgroundLine,
                    gloss = gloss,
                    words = words,
                    rows = splitWordsIntoRows(words, lineIndex),
                )
            }
            idx = next
        }
        return streams
    }

    /**
     * Groups [words] within a single lyric line into compact 1–3 word visual rows (`"I Was"`,
     * `"Doing FINE"`, `"WiThOuT YA"`) that re-center dynamically as words reveal on beat.
     */
    internal fun splitWordsIntoRows(
        words: List<KineticWord>,
        lineSeed: Int = 0,
    ): List<KineticRow> {
        if (words.isEmpty()) return emptyList()
        val isIdeographic = words.size >= 4 &&
            words.count { it.text.length <= 2 && it.text.any { c -> Character.isIdeographic(c.code) } } > words.size / 2
        val indexGroups: List<List<Int>> = if (isIdeographic) {
            words.indices.chunked(3)
        } else {
            groupIndicesIntoVisualRows(words)
        }
        return buildRowsFromGroups(words, indexGroups, lineSeed)
    }

    private fun groupIndicesIntoVisualRows(words: List<KineticWord>): List<List<Int>> {
        val groups = ArrayList<MutableList<Int>>()
        var cur = ArrayList<Int>()
        fun spanChars(indices: List<Int>): Int =
            indices.sumOf { words[it].text.length } + (indices.size - 1).coerceAtLeast(0)

        for (i in words.indices) {
            val w = words[i]
            cur += i
            val chars = spanChars(cur)
            val remaining = words.lastIndex - i
            val nextW = words.getOrNull(i + 1)
            val hasBreak = w.text.lastOrNull()?.let { it in CLAUSE_BREAK_PUNCT } == true
            val nextHasPunctBreak = nextW?.text?.lastOrNull()?.let { it in CLAUSE_BREAK_PUNCT } == true

            val singleWide = cur.size == 1 &&
                (w.text.length >= 10 || (nextW != null && chars + 1 + nextW.text.length > 17))
            val holdForCompactTrio = cur.size == 2 &&
                remaining == 1 &&
                !hasBreak &&
                nextW != null &&
                !nextHasPunctBreak &&
                chars + 1 + nextW.text.length <= 15
            val flushPair = cur.size == 2 && !holdForCompactTrio
            val flushTrio = cur.size >= 3 || chars >= 15

            if (singleWide || flushPair || flushTrio) {
                groups += cur
                cur = ArrayList()
            }
        }
        if (cur.isNotEmpty()) groups += cur
        return groups
    }

    private fun buildRowsFromGroups(
        words: List<KineticWord>,
        indexGroups: List<List<Int>>,
        lineSeed: Int,
    ): List<KineticRow> {
        var cursor = 0
        return indexGroups.mapIndexed { rowIdx, indices ->
            val rowWords = indices.map { words[it] }
            val startIdx = cursor
            cursor += rowWords.size
            val sign = if ((rowIdx + lineSeed) % 2 == 0) -1f else 1f
            val baseTilt = if (rowWords.size == 1) 1.5f else 2.6f
            KineticRow(
                rowIndex = rowIdx,
                startMs = rowWords.first().startMs,
                endMs = rowWords.last().endMs,
                tiltDeg = sign * baseTilt,
                words = rowWords,
                wordStartIndex = startIdx,
            )
        }
    }

    /** Returns the latest row index in [rows] whose [KineticRow.startMs] is at or before [positionMs]. */
    internal fun activeRowIndexAt(rows: List<KineticRow>, positionMs: Long): Int {
        if (rows.isEmpty()) return 0
        var active = 0
        for (i in rows.indices) {
            if (rows[i].startMs <= positionMs) active = i else break
        }
        return active
    }

    /** Resolves the active [KineticLineStream] at [positionMs], clearing long instrumental rests cleanly. */
    fun lineStreamAt(
        streams: List<KineticLineStream>,
        beats: List<KineticBeat>,
        positionMs: Long,
    ): KineticLineStream? {
        val activeBeatIdx = beatAt(beats, positionMs)
        if (activeBeatIdx < 0) return null
        val targetLine = beats[activeBeatIdx].lineIndex
        return streams.firstOrNull { it.lineIndex == targetLine }
    }

    /** Returns the latest word index in [words] whose [KineticWord.startMs] is at or before [positionMs]. */
    fun activeWordIndexAt(words: List<KineticWord>, positionMs: Long): Int {
        if (words.isEmpty()) return 0
        var active = 0
        for (i in words.indices) {
            if (words[i].startMs <= positionMs) active = i else break
        }
        return active
    }

    private fun timedUnitsFor(line: LyricsLine, nextStartMs: Long?): List<WordTiming.Unit> {
        val rawWords = WordTiming.words(line)
        if (rawWords.size == 1 && rawWords.first().length >= 6 && rawWords.first().any { Character.isIdeographic(it.code) }) {
            // Unspaced CJK phrase: use syllable/character units from WordTiming so characters animate smoothly.
            return WordTiming.units(line, nextStartMs)
        }
        val starts = WordTiming.starts(line, nextStartMs)
        return rawWords.mapIndexed { i, text -> WordTiming.Unit(text, starts.getOrElse(i) { line.startMs }) }
    }

    internal fun groupUnitsIntoBeats(units: List<WordTiming.Unit>): List<List<WordTiming.Unit>> {
        if (units.isEmpty()) return emptyList()
        val isIdeographic = units.size >= 4 && units.count { it.text.length <= 2 && it.text.any { c -> Character.isIdeographic(c.code) } } > units.size / 2
        if (isIdeographic) {
            // Bundle 2–3 CJK units per poster beat so screen cadence matches English beats.
            return units.chunked(3)
        }

        val groups = ArrayList<MutableList<WordTiming.Unit>>()
        var current = ArrayList<WordTiming.Unit>()

        fun effectiveChars(list: List<WordTiming.Unit>): Int =
            list.sumOf { it.text.length } + (list.size - 1).coerceAtLeast(0)

        for (i in units.indices) {
            val u = units[i]
            current += u
            val token = u.text
            val hasBreak = token.isNotEmpty() && token.last() in CLAUSE_BREAK_PUNCT
            val chars = effectiveChars(current)
            val strongSingle = current.size == 1 && hasBreak && token.length >= 9
            val fullPhrase = current.size >= 3 || (current.size >= 2 && (hasBreak || chars >= 16)) || chars >= 22

            if (strongSingle || fullPhrase) {
                groups += current
                current = ArrayList()
            }
        }
        if (current.isNotEmpty()) {
            groups += current
        }

        // Smooth out awkward trailing single-word orphans by rebalancing 3+1 -> 2+2 or merging <= 4 total.
        if (groups.size >= 2) {
            val last = groups.last()
            val prev = groups[groups.lastIndex - 1]
            if (last.size == 1) {
                val combinedChars = prev.sumOf { it.text.length } + last.sumOf { it.text.length } + prev.size
                if (prev.size <= 2 && combinedChars <= 22) {
                    prev.addAll(last)
                    groups.removeAt(groups.lastIndex)
                } else if (prev.size >= 3) {
                    val moved = prev.removeAt(prev.lastIndex)
                    last.add(0, moved)
                }
            }
        }
        return groups
    }

    private fun styleBeatWords(
        group: List<WordTiming.Unit>,
        groupIdx: Int,
        @Suppress("UNUSED_PARAMETER") lineWordCount: Int,
        beatEndMs: Long,
        archetype: Int,
    ): List<KineticWord> {
        // Choose at most 2 distinct high-value icons across the beat so iconography stays crisp, never cluttered.
        val hits = group.map { hitFor(it.text) }
        val chosenIndices = HashSet<Int>()
        val usedSymbols = HashSet<KineticSymbol>()
        hits.withIndex()
            .filter { it.value != null }
            .sortedByDescending { it.value!!.priority }
            .forEach { (idx, hit) ->
                if (chosenIndices.size < 2 && hit!!.symbol !in usedSymbols) {
                    if (hit.priority >= 6 || chosenIndices.isEmpty()) {
                        chosenIndices += idx
                        usedSymbols += hit.symbol
                    }
                }
            }

        val heroIdx = pickHeroIndex(group)

        return group.mapIndexed { idx, unit ->
            val clean = normalizeToken(unit.text)
            val endMs = (group.getOrNull(idx + 1)?.startMs ?: beatEndMs).coerceAtLeast(unit.startMs)
            val isAdLib = clean in AD_LIB_WORDS || unit.text.endsWith("!")
            val isGlue = clean in GLUE_WORDS
            val hit = if (idx in chosenIndices) hits[idx] else null

            val role = when {
                group.size == 1 -> if (isAdLib || archetype == 2) KineticRole.AccentBox else KineticRole.Hero
                idx == heroIdx -> if (archetype == 2 && !isGlue && clean.length in 3..8) KineticRole.AccentBox else KineticRole.Hero
                idx == group.lastIndex && (isAdLib || (archetype == 0 && !isGlue && clean.length in 3..9)) -> KineticRole.AccentBox
                idx < heroIdx -> if (isGlue || idx == 0) KineticRole.Eyebrow else KineticRole.SubItalic
                else -> KineticRole.SubItalic
            }

            val face = when (role) {
                KineticRole.Hero -> when (archetype) {
                    0 -> KineticFace.SansBlack
                    1 -> KineticFace.SerifDisplay
                    else -> KineticFace.SansBold
                }
                KineticRole.AccentBox -> if (isAdLib || idx == heroIdx) KineticFace.SansBlack else KineticFace.ClassicSerif
                KineticRole.Eyebrow -> if (idx == 0 && groupIdx % 2 == 0) KineticFace.SerifItalic else KineticFace.SansBold
                KineticRole.SubItalic -> if (clean.length <= 5) KineticFace.SerifItalic else KineticFace.ClassicSerif
            }

            val sizeScale = when (role) {
                KineticRole.Hero -> when {
                    unit.text.length <= 4 -> 1.18f
                    unit.text.length >= 10 -> 0.86f
                    else -> 1.0f
                }
                KineticRole.AccentBox -> if (idx == heroIdx) 0.94f else 0.72f
                KineticRole.Eyebrow -> if (isGlue) 0.44f else 0.54f
                KineticRole.SubItalic -> if (isGlue) 0.46f else 0.60f
            }

            val tiltDeg = when (role) {
                KineticRole.AccentBox -> if ((idx + groupIdx) % 2 == 0) -2.8f else 2.2f
                KineticRole.SubItalic -> if (groupIdx % 2 == 0) -1.2f else 0.8f
                else -> 0f
            }

            val hasEcho = idx == heroIdx && (role == KineticRole.Hero || group.size == 1)
            val underline = (role == KineticRole.Hero && archetype == 1 && !hasEcho) ||
                (role == KineticRole.AccentBox && hit?.symbol == KineticSymbol.Hundred)

            KineticWord(
                text = unit.text,
                startMs = unit.startMs,
                endMs = endMs,
                role = role,
                face = face,
                sizeScale = sizeScale,
                tiltDeg = tiltDeg,
                uppercase = unit.text.any(Char::isLetter) && unit.text.all { !it.isLetter() || it.isUpperCase() },
                hasEcho = hasEcho,
                underline = underline,
                symbol = hit?.symbol,
                symbolAfter = hit?.preferAfter ?: true,
            )
        }
    }

    private fun pickHeroIndex(group: List<WordTiming.Unit>): Int {
        if (group.size <= 1) return 0
        var bestIdx = group.lastIndex
        var bestScore = Int.MIN_VALUE
        group.forEachIndexed { i, unit ->
            val norm = normalizeToken(unit.text)
            val hasSym = hitFor(unit.text)?.priority ?: 0
            val lenBonus = norm.length.coerceAtMost(9) * 2
            val gluePenalty = if (norm in GLUE_WORDS) -14 else 0
            // Slight preference for middle slot in 3-word beats (Eyebrow / HERO / Box).
            val centerBonus = if (group.size == 3 && i == 1) 6 else 0
            val score = lenBonus + hasSym + gluePenalty + centerBonus
            if (score > bestScore) {
                bestScore = score
                bestIdx = i
            }
        }
        return bestIdx
    }
}
