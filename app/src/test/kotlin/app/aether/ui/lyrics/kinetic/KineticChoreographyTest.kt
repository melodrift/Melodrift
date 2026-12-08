package app.aether.ui.lyrics.kinetic

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import app.aether.core.designsystem.art.AmbientColors
import app.aether.core.lyrics.LyricsLine
import app.aether.core.lyrics.LyricsWord
import org.junit.Test
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KineticChoreographyTest {

    @Test
    fun `matches concrete imagery keywords while ignoring punctuation and possessives`() {
        assertEquals(KineticSymbol.Diamond, KineticChoreographer.matchSymbol("VVSs,"))
        assertEquals(KineticSymbol.Shirt, KineticChoreographer.matchSymbol("jeans,"))
        assertEquals(KineticSymbol.Truck, KineticChoreographer.matchSymbol("Vans"))
        assertEquals(KineticSymbol.Eye, KineticChoreographer.matchSymbol("look!"))
        assertEquals(KineticSymbol.Sparkles, KineticChoreographer.matchSymbol("Stars"))
        assertEquals(KineticSymbol.Chain, KineticChoreographer.matchSymbol("tie"))
        assertEquals(KineticSymbol.Hundred, KineticChoreographer.matchSymbol("hundred"))
        assertEquals(KineticSymbol.Person, KineticChoreographer.matchSymbol("brother's"))
        assertEquals(KineticSymbol.Block, KineticChoreographer.matchSymbol("block,"))
        assertEquals(KineticSymbol.Rose, KineticChoreographer.matchSymbol("rose"))
        assertEquals(KineticSymbol.Heart, KineticChoreographer.matchSymbol("love"))
        assertNull(KineticChoreographer.matchSymbol("still"))
    }

    @Test
    fun `phrases group into balanced 2 to 4 word beats without leaving dangling orphans`() {
        val line = LyricsLine(
            startMs = 1_000L,
            endMs = 5_000L,
            text = "Petal off the rose like I love her",
        )
        val beats = KineticChoreographer.buildBeats(listOf(line))
        assertTrue(beats.size >= 2)
        assertEquals(
            "Petal off the rose like I love her",
            beats.flatMap { it.words }.joinToString(" ") { it.text },
        )
        beats.forEach { beat ->
            assertTrue(beat.words.size in 2..4, "expected 2..4 words in beat, got ${beat.words.map { it.text }}")
            assertTrue(beat.startMs >= 1_000L)
            assertTrue(beat.endMs >= beat.startMs)
            assertTrue(beat.words.count { it.hasEcho } <= 1)
        }
    }

    @Test
    fun `provider word timings preserve exact timestamps and monotonic beat windows`() {
        val line1 = LyricsLine(
            startMs = 2_000L,
            endMs = 4_800L,
            text = "All VVSs, put you in a necklace",
            words = listOf(
                LyricsWord(2_000L, "All"),
                LyricsWord(2_350L, "VVSs,"),
                LyricsWord(2_900L, "put"),
                LyricsWord(3_250L, "you"),
                LyricsWord(3_600L, "in"),
                LyricsWord(3_900L, "a"),
                LyricsWord(4_200L, "necklace"),
            ),
        )
        val line2 = LyricsLine(
            startMs = 5_200L,
            endMs = 7_500L,
            text = "Girl, you look beautiful tonight",
        )
        val beats = KineticChoreographer.buildBeats(listOf(line1, line2), listOf("gloss one", null))
        assertTrue(beats.isNotEmpty())
        assertEquals(2_000L, beats.first().startMs)
        for (i in 1 until beats.size) {
            assertTrue(beats[i].startMs >= beats[i - 1].startMs)
        }
        // Gloss is carried cleanly on the closing beat of the romanised line.
        val line1Beats = beats.filter { it.lineIndex == 0 }
        assertEquals("gloss one", line1Beats.last().gloss)
        assertTrue(line1Beats.first().words.any { it.symbol == KineticSymbol.Diamond })
    }

    @Test
    fun `beat caps inline symbols at two distinct imagery badges`() {
        val line = LyricsLine(
            startMs = 1_000L,
            endMs = 4_000L,
            text = "fire rose crown heart star",
        )
        val beats = KineticChoreographer.buildBeats(listOf(line))
        beats.forEach { beat ->
            val symbols = beat.words.mapNotNull { it.symbol }
            assertTrue(symbols.size <= 2)
            assertEquals(symbols.distinct().size, symbols.size)
        }
    }

    @Test
    fun `beatAt locates active beat and clears across long instrumental rests`() {
        val lines = listOf(
            LyricsLine(startMs = 3_000L, endMs = 5_000L, text = "Two hundred shooters"),
            LyricsLine(startMs = 15_000L, endMs = 17_500L, text = "On my block"),
        )
        val beats = KineticChoreographer.buildBeats(lines)
        assertEquals(-1, KineticChoreographer.beatAt(beats, 1_000L))
        assertEquals(0, KineticChoreographer.beatAt(beats, 3_200L))
        // 8s into the 10s instrumental break (>4.5s past end of beat 0) clears stage cleanly.
        assertEquals(-1, KineticChoreographer.beatAt(beats, 11_000L))
        // Active again when beat 1 starts.
        assertEquals(beats.lastIndex, KineticChoreographer.beatAt(beats, 15_500L))
    }

    @Test
    fun `unspaced ideographic lines split via WordTiming units into kinetic beats`() {
        val line = LyricsLine(startMs = 1_000L, endMs = 4_000L, text = "夜空に星が輝く")
        val beats = KineticChoreographer.buildBeats(listOf(line))
        assertTrue(beats.size >= 2)
        assertEquals("夜空に星が輝く", beats.flatMap { it.words }.joinToString("") { it.text })
    }

    @Test
    fun `kinetic palette extracts bright accent with readable contrast and keeps neutral art neutral`() {
        val vibrant = KineticPalette.fromSwatches(listOf(Color(0xFFD49A2A), Color(0xFF8C3214)))
        assertTrue(vibrant.accent.luminance() > 0.36f)
        assertTrue(vibrant.onAccent.luminance() < 0.1f)
        assertEquals(4, vibrant.meshColors.size)
        assertEquals(4, vibrant.glowColors.size)

        val mono = KineticPalette.fromSwatches(listOf(Color(0xFF777777), Color(0xFF333333)))
        assertTrue(abs(mono.accent.red - mono.accent.green) < 0.04f)
        assertTrue(abs(mono.accent.green - mono.accent.blue) < 0.04f)
        assertTrue(abs(mono.meshGround.red - mono.meshGround.blue) < 0.04f)
    }

    @Test
    fun `kinetic palette maps BitChord four-colour mesh swatches into glow and dimmed ground`() {
        val bitchordMesh = listOf(
            Color(0xFF2840C8),
            Color(0xFFD83070),
            Color(0xFF28C880),
            Color(0xFFE0A44B),
        )
        val palette = KineticPalette.fromSwatches(bitchordMesh)
        assertEquals(bitchordMesh, palette.meshColors)
        assertEquals(AmbientColors.dimmed(bitchordMesh.first()), palette.meshGround)
        for (i in bitchordMesh.indices) {
            assertTrue(AmbientColors.hueDistanceDeg(bitchordMesh[i], palette.glowColors[i]) < 8f)
        }
    }

    @Test
    fun `cyclicSweepStops produce seamless sorted 0 to 1 gradients at any orbit phase`() {
        val colors = listOf(Color(0xFFE04060), Color(0xFF30A0E0), Color(0xFF9040D8), Color(0xFFE0A44B))
        for (phase in listOf(0f, 0.25f, 0.57f, 0.9999f)) {
            val stops = cyclicSweepStops(colors, phase)
            assertEquals(0f, stops.first().first)
            assertEquals(1f, stops.last().first)
            assertEquals(stops.first().second, stops.last().second)
            for (i in 1 until stops.size) {
                assertTrue(stops[i].first >= stops[i - 1].first)
            }
        }
    }

    @Test
    fun `mixedGlowColors keeps single colour intact and weaves blended bridges for multi-colour covers`() {
        val single = listOf(Color(0xFFE04060))
        assertEquals(single, mixedGlowColors(single, 0.4f))

        val pair = listOf(Color(0xFFE04060), Color(0xFF30A0E0))
        val mixed = mixedGlowColors(pair, 0.25f)
        assertEquals(4, mixed.size)
        assertEquals(pair[0], mixed[0])
        assertEquals(pair[1], mixed[2])
        assertTrue(mixed[1] != pair[0] && mixed[1] != pair[1])
    }

    @Test
    fun `fisheye warp magnifies center text dome while pinning corners across portrait and landscape`() {
        assertEquals(1f, fisheyeWarpFactor(0.5f, 0f))
        listOf(200f to 450f, 450f to 200f).forEach { (hw, hh) ->
            val cornerSq = fisheyeCornerRadiusSq(hw, hh)
            val textSq = fisheyeNormalizedRadiusSq(hw * 0.4f, hh * 0.25f, hw, hh)
            val center = fisheyeWarpFactor(0f, 0.28f, cornerSq)
            val textEdge = fisheyeWarpFactor(textSq, 0.28f, cornerSq)
            val corner = fisheyeWarpFactor(cornerSq, 0.28f, cornerSq)
            assertTrue(center < textEdge)
            assertTrue(textEdge < corner)
            assertTrue(abs(1f - corner) < 0.0001f)
        }
    }
}
