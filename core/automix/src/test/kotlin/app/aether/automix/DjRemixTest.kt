package app.aether.automix

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DjRemixTest {

    @Test
    fun `camelot mapping handles sharps flats major and minor`() {
        assertEquals("8A", HarmonicWheel.toCamelot("A minor"))
        assertEquals("8B", HarmonicWheel.toCamelot("C major"))
        assertEquals("1A", HarmonicWheel.toCamelot("A♭ minor"))
        assertEquals("12A", HarmonicWheel.toCamelot("C# minor"))
        assertEquals("11A", HarmonicWheel.toCamelot("F♯ minor"))
        assertEquals("6B", HarmonicWheel.toCamelot("Bb major"))
        assertEquals("", HarmonicWheel.toCamelot(""))
    }

    @Test
    fun `camelot harmonic wheel rules match DJ wheel relationships`() {
        assertTrue(HarmonicWheel.harmonicallyCompatible("A minor", "C major")) // 8A <-> 8B relative
        assertTrue(HarmonicWheel.harmonicallyCompatible("A minor", "E minor")) // 8A <-> 9A step +1
        assertTrue(HarmonicWheel.harmonicallyCompatible("A minor", "D minor")) // 8A <-> 7A step -1
        assertFalse(HarmonicWheel.harmonicallyCompatible("A minor", "E♭ minor")) // 8A <-> 2A clash
        assertEquals("Relative", HarmonicWheel.harmonicRelation("A minor", "C major"))
        assertEquals("Key Match", HarmonicWheel.harmonicRelation("C# minor", "C♯ minor"))
    }

    @Test
    fun `octave aligned bpm matching computes stretch percent`() {
        assertEquals(128.0, HarmonicWheel.alignedBpm(128.0, 64.0), 1e-6)
        assertTrue(HarmonicWheel.bpmCompatibility(128.0, 64.0) > 0.99)

        val stretch = HarmonicWheel.stretchPercent(outgoingBpm = 128.0, incomingBpm = 124.0)!!
        assertEquals(((128.0 / 124.0) - 1.0) * 100.0, stretch, 1e-4)
    }

    @Test
    fun `immediate mix now anchors onto upcoming downbeat and beatmatches`() {
        val deckA = track("a", bpm = 126.0, key = "A minor", vocal = 0.2)
        val deckB = track("b", bpm = 122.0, key = "E minor", vocal = 0.25)

        val plan = planImmediateDjTransition(
            analysis = deckA,
            nextAnalysis = deckB,
            currentTime = 42.0,
            duration = deckA.duration,
            style = DjRemixStyle.ADAPTIVE,
        )

        assertTrue(plan.markerVisible)
        assertFalse(plan.blocked)
        assertTrue(plan.transitionStart >= 43.0)
        assertTrue(deckA.downbeats.any { kotlin.math.abs(it - plan.transitionStart) < 1e-6 })
        assertEquals(TransitionStyle.DJ_BLEND, plan.transitionStyle)
        assertTrue(plan.bassSwap)
        assertEquals(126.0 / 122.0, plan.incomingPlaybackRate, 1e-3)
    }

    @Test
    fun `distant tempo mix now falls back gracefully to filtered transition`() {
        val deckA = track("a", bpm = 128.0, key = "C major", vocal = 0.7)
        val deckB = track("b", bpm = 92.0, key = "G major", vocal = 0.7)

        val plan = planImmediateDjTransition(
            analysis = deckA,
            nextAnalysis = deckB,
            currentTime = 60.0,
            duration = deckA.duration,
            style = DjRemixStyle.HARMONIC,
        )

        assertEquals(TransitionStyle.DJ_FILTER, plan.transitionStyle)
        assertEquals(FilterTransitionVariant.SWEEP, plan.filterVariant)
        assertEquals(1.0, plan.incomingPlaybackRate, 1e-6)
    }

    @Test
    fun `club loop profile selects 16 bar phrase transition on matched pair`() {
        val deckA = track("a", bpm = 120.0, key = "C major", vocal = 0.1)
        val deckB = track("b", bpm = 120.0, key = "A minor", vocal = 0.1)

        val plan = planTransition(
            analysis = deckA,
            nextAnalysis = deckB,
            currentTrack = TransitionTrackInfo("a", 200_000),
            nextTrack = TransitionTrackInfo("b", 200_000),
            currentTime = 10.0,
            duration = 200.0,
            mode = CrossfadeMode.SMART,
            advanced = true,
            djStyle = DjRemixStyle.CLUB_LOOP,
        )

        assertEquals(TransitionStyle.DJ_BLEND, plan.transitionStyle)
        assertEquals(64, plan.transitionBeats)
    }

    @Test
    fun `provisional track without downbeats synthesizes beat-locked mix now transition`() {
        val deckA = track("a", bpm = 124.0, key = "A minor", vocal = 0.3).copy(
            downbeats = emptyList(),
            headBeats = null,
            tailBeats = null,
        )
        val deckB = track("b", bpm = 126.0, key = "C major", vocal = 0.2).copy(
            downbeats = emptyList(),
            headBeats = null,
            tailBeats = null,
        )

        val plan = planImmediateDjTransition(
            analysis = deckA,
            nextAnalysis = deckB,
            currentTime = 20.0,
            duration = deckA.duration,
            style = DjRemixStyle.ADAPTIVE,
        )

        assertEquals(TransitionStyle.DJ_BLEND, plan.transitionStyle)
        assertTrue(plan.bassSwap)
        assertTrue(plan.transitionStart >= 21.0)
        assertEquals(124.0 / 126.0, plan.incomingPlaybackRate, 1e-3)
    }

    @Test
    fun `harmonic style uses filter handoff instead of plain crossfade on tempo gap`() {
        val deckA = track("a", bpm = 120.0, key = "C major", vocal = 0.9)
        val deckB = track("b", bpm = 94.0, key = "F♯ major", vocal = 0.9)

        val plan = planTransition(
            analysis = deckA,
            nextAnalysis = deckB,
            currentTrack = TransitionTrackInfo("a", 200_000),
            nextTrack = TransitionTrackInfo("b", 200_000),
            currentTime = 10.0,
            duration = 200.0,
            mode = CrossfadeMode.SMART,
            advanced = true,
            djStyle = DjRemixStyle.HARMONIC,
        )

        assertEquals(TransitionStyle.DJ_FILTER, plan.transitionStyle)
    }

    private fun track(id: String, bpm: Double, key: String, vocal: Double): TrackAnalysis {
        val beat = 60.0 / bpm
        val beats = generateSequence(0.5) { it + beat }.takeWhile { it < 199.0 }.toList()
        val downbeats = beats.filterIndexed { i, _ -> i % 4 == 0 }
        val energy = (0 until 400).map { EnergySample(it / 2.0, 1.0) }
        return TrackAnalysis(
            status = TrackAnalysis.STATUS_READY,
            trackId = id,
            duration = 200.0,
            bpm = bpm,
            beatInterval = beat,
            beatConfidence = 0.9,
            downbeats = downbeats,
            headBeats = BeatSide(beats = beats, downbeats = downbeats, bpm = bpm, confidence = 0.9),
            tailBeats = BeatSide(beats = beats, downbeats = downbeats, bpm = bpm, confidence = 0.9),
            phraseBoundaries = downbeats.filterIndexed { i, _ -> i % 8 == 0 },
            firstBeat = 0.5,
            key = key,
            keyConfidence = 0.9,
            audibleStartTime = 0.5,
            contentEndTime = 198.0,
            mixInTime = downbeats[4],
            energyCurve = energy,
            vocalProbability = vocal,
            lowEnergyCurve = energy,
        )
    }
}
