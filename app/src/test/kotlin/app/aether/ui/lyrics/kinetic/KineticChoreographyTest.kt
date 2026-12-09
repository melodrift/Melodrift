package app.aether.ui.lyrics.kinetic

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import app.aether.core.designsystem.art.AmbientColors
import app.aether.core.lyrics.LyricsLine
import app.aether.core.lyrics.LyricsWord
import org.junit.Test
import kotlin.math.PI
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

        val mono = KineticPalette.fromSwatches(listOf(Color(0xFF777777), Color(0xFF333333)))
        assertTrue(abs(mono.accent.red - mono.accent.green) < 0.04f)
        assertTrue(abs(mono.accent.green - mono.accent.blue) < 0.04f)
    }

    @Test
    fun `kinetic palette preserves true album poster hue, saturation, and depth without washing out`() {
        val igorPink = Color(0xFFF7B2C4)
        val pinkPalette = KineticPalette.fromPosterColor(igorPink)
        assertTrue(AmbientColors.hueDistanceDeg(igorPink, pinkPalette.frameGlow) < 3f)
        assertTrue(abs(igorPink.luminance() - pinkPalette.frameGlow.luminance()) < 0.03f)
        assertEquals(pinkPalette.frameGlow, pinkPalette.accent)

        val deepCrimson = Color(0xFFA01820)
        val crimsonPalette = KineticPalette.fromPosterColor(deepCrimson)
        assertTrue(AmbientColors.hueDistanceDeg(deepCrimson, crimsonPalette.frameGlow) < 3f)
        assertTrue(abs(deepCrimson.luminance() - crimsonPalette.frameGlow.luminance()) < 0.03f)
        assertTrue(crimsonPalette.onAccent.luminance() > 0.8f)

        val multiHue = KineticPalette.fromSwatches(listOf(Color(0xFF2840C8), Color(0xFFD83070)))
        assertTrue(AmbientColors.hueDistanceDeg(Color(0xFF2840C8), multiHue.frameGlow) < 3f)
        assertTrue(AmbientColors.hueDistanceDeg(Color(0xFF2840C8), multiHue.deepAccent) < 4f)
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

    @Test
    fun `line streams merge same-line beats cleanly and track active word progression`() {
        val lines = listOf(
            LyricsLine(startMs = 1_000L, endMs = 4_200L, text = "Petal off the rose like I love her not"),
            LyricsLine(startMs = 12_000L, endMs = 14_000L, text = "Two hundred"),
        )
        val beats = KineticChoreographer.buildBeats(lines, listOf("petal gloss", null))
        val streams = KineticChoreographer.buildLineStreams(beats)
        assertEquals(2, streams.size)
        assertEquals(0, streams[0].lineIndex)
        assertEquals("petal gloss", streams[0].gloss)
        assertEquals(
            listOf("Petal", "off", "the", "rose", "like", "I", "love", "her", "not"),
            streams[0].words.map { it.text },
        )

        val firstWordIdx = KineticChoreographer.activeWordIndexAt(streams[0].words, streams[0].words.first().startMs)
        val midWordIdx = KineticChoreographer.activeWordIndexAt(streams[0].words, streams[0].words[4].startMs)
        assertEquals(0, firstWordIdx)
        assertEquals(4, midWordIdx)

        // Clears during >4.5s instrumental rest just like beatAt.
        assertNull(KineticChoreographer.lineStreamAt(streams, beats, 9_500L))
        assertEquals(1, KineticChoreographer.lineStreamAt(streams, beats, 12_200L)?.lineIndex)
    }

    @Test
    fun `perimeter sweep glow wraps seamlessly around 2pi and moves over time`() {
        val twoPi = (2.0 * PI).toFloat()
        val a0 = perimeterSweepIntensity(0f, motionSec = 1.4f, beatPulse = 0.5f)
        val a2Pi = perimeterSweepIntensity(twoPi, motionSec = 1.4f, beatPulse = 0.5f)
        assertTrue(abs(a0 - a2Pi) < 0.0001f)

        // Sampling at t=0 vs t=2s shifts where peak brightness falls along the perimeter.
        val samplesT0 = (0 until 16).map { i -> perimeterSweepIntensity(twoPi * i / 16f, motionSec = 0f, beatPulse = 0f) }
        val samplesT2 = (0 until 16).map { i -> perimeterSweepIntensity(twoPi * i / 16f, motionSec = 2.0f, beatPulse = 0f) }
        val maxT0 = samplesT0.maxOrNull() ?: 0f
        val minT0 = samplesT0.minOrNull() ?: 1f
        assertTrue(maxT0 > 0.7f && minT0 < 0.25f)
        assertTrue(samplesT0.indices.maxByOrNull { samplesT0[it] } != samplesT2.indices.maxByOrNull { samplesT2[it] })

        val corner = perimeterBoundaryPoint(400f, 800f, (PI / 4.0).toFloat())
        assertTrue(abs(corner.x - 400f) < 0.1f && abs(corner.y - 800f) < 0.1f)
    }

    @Test
    fun `escalator word scale peaks at center hero and tapers cleanly above and below`() {
        val hero = escalatorWordScale(0f, beatPulse = 0f)
        val eyebrow = escalatorWordScale(-1f, beatPulse = 0f)
        val sub = escalatorWordScale(1f, beatPulse = 0f)
        val exitTop = escalatorWordScale(-2f, beatPulse = 0f)
        assertEquals(1f, hero)
        assertTrue(sub in 0.45f..0.55f)
        assertTrue(eyebrow in 0.42f..0.50f)
        assertTrue(exitTop < eyebrow)
    }

    @Test
    fun `kinetic audio envelope flares on bass kicks and decays smoothly in silence`() {
        val env = KineticAudioEnvelope()
        repeat(20) { env.update(rms = 0.07f, bass = 0.04f, high = 0.02f, dtSec = 0.016f) }
        val idleKick = env.kick

        // Bass kick onset spikes kick & energy promptly.
        env.update(rms = 0.24f, bass = 0.19f, high = 0.05f, dtSec = 0.016f)
        env.update(rms = 0.22f, bass = 0.18f, high = 0.12f, dtSec = 0.016f)
        assertTrue(env.kick > idleKick + 0.25f)
        assertTrue(env.energy > 0.4f)
        assertTrue(env.sparkle > 0.2f)

        val peakKick = env.kick
        repeat(45) { env.decay(dtSec = 0.02f) }
        assertTrue(env.kick < peakKick * 0.25f)
        assertTrue(env.energy < 0.15f)
    }

    @Test
    fun `line streams group words into balanced 2d horizontal collage rows and track row progression`() {
        val line1 = LyricsLine(
            startMs = 1_000L,
            endMs = 4_000L,
            text = "I Was Doing FINE WiThOuT YA",
        )
        val line2 = LyricsLine(
            startMs = 4_500L,
            endMs = 7_000L,
            text = "'til I Saw your FACE,",
        )
        val streams = KineticChoreographer.buildLineStreams(KineticChoreographer.buildBeats(listOf(line1, line2)))
        assertEquals(2, streams.size)

        val rows1 = streams[0].rows
        assertEquals(
            listOf(listOf("I", "Was"), listOf("Doing", "FINE"), listOf("WiThOuT", "YA")),
            rows1.map { r -> r.words.map { it.text } },
        )
        assertEquals(listOf(0, 2, 4), rows1.map { it.wordStartIndex })

        val rows2 = streams[1].rows
        assertEquals(
            listOf(listOf("'til", "I"), listOf("Saw", "your"), listOf("FACE,")),
            rows2.map { r -> r.words.map { it.text } },
        )

        assertEquals(0, KineticChoreographer.activeRowIndexAt(rows1, rows1[0].startMs))
        assertEquals(1, KineticChoreographer.activeRowIndexAt(rows1, rows1[1].startMs))
        assertEquals(2, KineticChoreographer.activeRowIndexAt(rows1, rows1[2].startMs))
    }

    @Test
    fun `kinetic row scale and motion blur magnitude respond smoothly to focus and camera whip`() {
        assertEquals(1f, kineticRowScale(0f, beatPulse = 0f))
        assertTrue(kineticRowScale(0f, beatPulse = 1f) > 1.02f)
        assertTrue(kineticRowScale(-1f, beatPulse = 0f) in 0.54f..0.62f)
        assertTrue(kineticRowScale(-2f, beatPulse = 0f) < 0.42f)

        assertEquals(0f, motionBlurMagnitude(0f, 0f, 0f))
        val horizontalWhip = motionBlurMagnitude(-26f, 2f, 0.016f)
        val diagonalLineWhip = motionBlurMagnitude(36f, -12f, 0.048f)
        assertTrue(horizontalWhip > 25f)
        assertTrue(diagonalLineWhip > horizontalWhip)
    }
}
