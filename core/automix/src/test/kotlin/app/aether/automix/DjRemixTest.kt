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

    @Test
    fun `lCutAnywhere finds best matching interior phrase pair across both songs`() {
        val deckA = contouredTrack(
            id = "a",
            bpm = 120.0,
            key = "A minor",
            calmWindow = 96.0..120.0, // quiet/clear pocket around 48%..60%
            loudEverywhereElse = true,
        )
        val deckB = contouredTrack(
            id = "b",
            bpm = 122.0,
            key = "C major", // 8A <-> 8B relative match
            calmWindow = 80.0..104.0, // clean instrumental pre-drop around 40%..52% (past old 25% limit)
            loudEverywhereElse = true,
        )

        val lCutPlan = planTransition(
            analysis = deckA,
            nextAnalysis = deckB,
            currentTrack = TransitionTrackInfo("a", 200_000),
            nextTrack = TransitionTrackInfo("b", 200_000),
            currentTime = 12.0,
            duration = 200.0,
            mode = CrossfadeMode.SMART,
            advanced = true,
            djStyle = DjRemixStyle.ADAPTIVE,
            lCutAnywhere = true,
        )

        val legacyTailPlan = planTransition(
            analysis = deckA,
            nextAnalysis = deckB,
            currentTrack = TransitionTrackInfo("a", 200_000),
            nextTrack = TransitionTrackInfo("b", 200_000),
            currentTime = 12.0,
            duration = 200.0,
            mode = CrossfadeMode.SMART,
            advanced = true,
            djStyle = DjRemixStyle.ADAPTIVE,
            lCutAnywhere = false,
        )

        assertTrue("l-cut-best-match" in lCutPlan.policyReasons)
        assertEquals(TransitionStyle.DJ_BLEND, lCutPlan.transitionStyle)
        assertTrue(lCutPlan.bassSwap)
        // Outgoing exits near the interior pocket (~90s..130s) rather than waiting until the 190s outro.
        assertTrue(lCutPlan.transitionEnd in 80.0..140.0)
        // Incoming cues inside the interior pocket (> 50s, past old 25% cap of 50s).
        assertTrue(lCutPlan.incomingCueTime >= 52.0)
        // Legacy planner stays confined to the trailing window and opening intro.
        assertTrue(legacyTailPlan.transitionEnd > 170.0)
        assertTrue(legacyTailPlan.incomingCueTime <= 50.0)
    }

    @Test
    fun `immediate mix now with L-cut cues into song B best matching interior drop without jolting deck A speed`() {
        val deckA = contouredTrack(
            id = "a",
            bpm = 124.0,
            key = "A minor",
            calmWindow = 40.0..60.0,
            loudEverywhereElse = true,
        )
        val deckB = contouredTrack(
            id = "b",
            bpm = 126.0,
            key = "A minor",
            calmWindow = 84.0..108.0, // clean interior groove around 42%..54%; opening 0..30s is heavy vocals
            loudEverywhereElse = true,
        )

        val plan = planImmediateDjTransition(
            analysis = deckA,
            nextAnalysis = deckB,
            currentTime = 42.0,
            duration = 200.0,
            style = DjRemixStyle.ADAPTIVE,
        )

        assertFalse(plan.blocked)
        assertTrue("l-cut-best-match" in plan.policyReasons)
        assertEquals(1.0, plan.outgoingPlaybackRate, 1e-6)
        assertTrue(plan.incomingCueTime >= 60.0)
        assertEquals(TransitionStyle.DJ_BLEND, plan.transitionStyle)
    }

    @Test
    fun `seeking past first L-cut phrase seamlessly plans next best phrase ahead of playhead`() {
        val deckA = contouredTrack(
            id = "a",
            bpm = 120.0,
            key = "C major",
            calmWindow = 88.0..108.0,
            loudEverywhereElse = true,
        )
        val deckB = contouredTrack(
            id = "b",
            bpm = 120.0,
            key = "C major",
            calmWindow = 76.0..100.0,
            loudEverywhereElse = true,
        )

        val seekedPlan = planTransition(
            analysis = deckA,
            nextAnalysis = deckB,
            currentTrack = TransitionTrackInfo("a", 200_000),
            nextTrack = TransitionTrackInfo("b", 200_000),
            currentTime = 135.0,
            duration = 200.0,
            mode = CrossfadeMode.SMART,
            advanced = true,
            lCutAnywhere = true,
        )

        assertFalse(seekedPlan.blocked)
        assertTrue(seekedPlan.transitionEnd > 135.0)
    }

    @Test
    fun `lCut fader envelopes hold outgoing steady then feather smoothly without abrupt steps`() {
        assertEquals(0f, lCutRiseGain(0f, swapAt = 0.5f, vocalClash = 0f), 1e-6f)
        assertEquals(1f, lCutFallGain(0f, swapAt = 0.5f, vocalClash = 0f), 1e-6f)
        // L-cut plateau keeps outgoing track undisturbed during the early bed entry.
        assertEquals(1f, lCutFallGain(0.24f, swapAt = 0.5f, vocalClash = 0f), 1e-6f)
        assertTrue(lCutRiseGain(0.05f, swapAt = 0.5f, vocalClash = 0f) < 0.01f)
        assertEquals(1f, lCutRiseGain(1f, swapAt = 0.5f, vocalClash = 0f), 1e-6f)
        assertEquals(0f, lCutFallGain(1f, swapAt = 0.5f, vocalClash = 0f), 1e-6f)

        // Verify C1 smoothness across 100 steps (no sudden jump > 4%).
        var prevRise = 0f
        var prevFall = 1f
        for (i in 1..100) {
            val p = i / 100f
            val r = lCutRiseGain(p, swapAt = 0.5f, vocalClash = 0f)
            val f = lCutFallGain(p, swapAt = 0.5f, vocalClash = 0f)
            assertTrue(r >= prevRise - 1e-6f)
            assertTrue(f <= prevFall + 1e-6f)
            assertTrue(kotlin.math.abs(r - prevRise) < 0.045f)
            assertTrue(kotlin.math.abs(f - prevFall) < 0.045f)
            prevRise = r
            prevFall = f
        }
    }

    @Test
    fun `instant mix now locks onto next beat under 0_9s and works even before bpm finishes measuring`() {
        val deckA = track("a", bpm = 120.0, key = "A minor", vocal = 0.2)
        val deckB = track("b", bpm = 122.0, key = "A minor", vocal = 0.2)

        val fastPlan = planImmediateDjTransition(
            analysis = deckA,
            nextAnalysis = deckB,
            currentTime = 41.05,
            duration = 200.0,
            style = DjRemixStyle.ADAPTIVE,
            leadSeconds = 0.18,
        )
        assertFalse(fastPlan.blocked)
        assertTrue(fastPlan.transitionStart in 41.20..42.10)

        val unmeasured = TrackAnalysis(trackId = "cold", duration = 200.0)
        val coldPlan = planImmediateDjTransition(
            analysis = unmeasured,
            nextAnalysis = TrackAnalysis(trackId = "next", duration = 200.0),
            currentTime = 15.0,
            duration = 200.0,
            leadSeconds = 0.18,
        )
        assertFalse(coldPlan.blocked)
        assertEquals(TransitionStyle.DJ_FILTER, coldPlan.transitionStyle)
        assertTrue(coldPlan.transitionStart in 15.10..15.50)
    }

    private fun contouredTrack(
        id: String,
        bpm: Double,
        key: String,
        calmWindow: ClosedFloatingPointRange<Double>,
        loudEverywhereElse: Boolean,
    ): TrackAnalysis {
        val base = track(id, bpm = bpm, key = key, vocal = if (loudEverywhereElse) 0.78 else 0.1)
        val energy = (0 until 400).map { idx ->
            val t = idx / 2.0
            val inPocket = t in calmWindow
            val e = when {
                inPocket -> 0.88 // steady groovy pocket
                loudEverywhereElse -> 0.85
                else -> 0.55
            }
            EnergySample(t, e)
        }
        val low = (0 until 400).map { idx ->
            val t = idx / 2.0
            val kickDrop = t >= calmWindow.endInclusive - 2.0 && t <= calmWindow.endInclusive + 12.0
            EnergySample(t, if (kickDrop) 1.35 else 0.65)
        }
        val vocalMask = (0 until 400).map { idx ->
            val t = idx / 2.0
            if (t in calmWindow) 0.04 else if (loudEverywhereElse) 0.82 else 0.1
        }
        return base.copy(
            energyCurve = energy,
            lowEnergyCurve = low,
            vocalActivityMask = vocalMask,
        )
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

    @Test
    fun `custom cue fractions and bar count drive in-between merge and mismatched filter blend`() {
        val deckA = track("a", bpm = 122.0, key = "A minor", vocal = 0.45)
        val deckB = track("b", bpm = 124.0, key = "C major", vocal = 0.45)

        val customPlan = planTransition(
            analysis = deckA,
            nextAnalysis = deckB,
            currentTrack = TransitionTrackInfo("a", 200_000),
            nextTrack = TransitionTrackInfo("b", 200_000),
            currentTime = 15.0,
            duration = 200.0,
            mode = CrossfadeMode.SMART,
            advanced = true,
            djStyle = DjRemixStyle.ADAPTIVE,
            lCutAnywhere = true,
            preferredOutFraction = 0.48,
            preferredInFraction = 0.36,
            fxGesture = DjFxGesture.BASS_DROP,
            preferredBars = 12,
        )

        assertTrue("custom-cues" in customPlan.policyReasons)
        assertTrue("l-cut-best-match" in customPlan.policyReasons)
        assertEquals(TransitionStyle.DJ_BLEND, customPlan.transitionStyle)
        // Lands near ~48% mid-song exit (~96s of 200s) and ~36% entry (~72s minus 6-bar pre-roll).
        assertTrue(customPlan.transitionEnd in 76.0..118.0)
        assertTrue(customPlan.incomingCueTime >= 42.0)
        assertTrue(customPlan.transitionBeats in 36..52)

        // Wide tempo gap (92 BPM -> 128 BPM) with L-Cut uses interior DJ_FILTER instead of tail EQUAL_POWER.
        val slowA = track("slow", bpm = 92.0, key = "C major", vocal = 0.72)
        val fastB = track("fast", bpm = 128.0, key = "F♯ major", vocal = 0.72)
        val mismatchPlan = planTransition(
            analysis = slowA,
            nextAnalysis = fastB,
            currentTrack = TransitionTrackInfo("slow", 200_000),
            nextTrack = TransitionTrackInfo("fast", 200_000),
            currentTime = 20.0,
            duration = 200.0,
            mode = CrossfadeMode.SMART,
            advanced = true,
            djStyle = DjRemixStyle.ADAPTIVE,
            lCutAnywhere = true,
            preferredOutFraction = 0.55,
            preferredInFraction = 0.30,
            fxGesture = DjFxGesture.FILTER_SWEEP,
        )
        assertEquals(TransitionStyle.DJ_FILTER, mismatchPlan.transitionStyle)
        assertEquals(FilterTransitionVariant.SWEEP, mismatchPlan.filterVariant)
        assertTrue(mismatchPlan.transitionEnd in 90.0..135.0)
    }

    @Test
    fun `ending-only queue automix stays in ending window and blends short tracks cleanly`() {
        val deckA = contouredTrack(
            id = "a",
            bpm = 122.0,
            key = "A minor",
            calmWindow = 80.0..104.0,
            loudEverywhereElse = true,
        )
        val deckB = contouredTrack(
            id = "b",
            bpm = 124.0,
            key = "C major",
            calmWindow = 90.0..114.0,
            loudEverywhereElse = true,
        )
        val endingPlan = planTransition(
            analysis = deckA,
            nextAnalysis = deckB,
            currentTrack = TransitionTrackInfo("a", 200_000),
            nextTrack = TransitionTrackInfo("b", 200_000),
            currentTime = 15.0,
            duration = 200.0,
            mode = CrossfadeMode.SMART,
            advanced = true,
            mixWindow = true,
            lCutAnywhere = false,
        )
        assertFalse(endingPlan.blocked)
        assertFalse(endingPlan.phaseLock)
        assertTrue(endingPlan.transitionStart >= 170.0, "expected transition in last 30s, was ${endingPlan.transitionStart}")
        assertTrue(endingPlan.incomingCueTime <= 30.0, "expected cue in first 30s, was ${endingPlan.incomingCueTime}")

        val shortTrack = TrackAnalysis(trackId = "short", duration = 24.0)
        val shortNext = TrackAnalysis(trackId = "next", duration = 180.0)
        val shortPlan = planTransition(
            analysis = shortTrack,
            nextAnalysis = shortNext,
            currentTrack = TransitionTrackInfo("short", 24_000),
            nextTrack = TransitionTrackInfo("next", 180_000),
            currentTime = 5.0,
            duration = 24.0,
            fadeSeconds = 8.0,
            mode = CrossfadeMode.SMART,
            advanced = true,
            mixWindow = true,
            lCutAnywhere = false,
        )
        assertFalse(shortPlan.blocked)
        assertEquals("before-smart-short-crossfade-window", shortPlan.reason)
        assertTrue(shortPlan.fadeSeconds in 4.0..8.0)
    }

    @Test
    fun `same-beat blend preserves incoming downbeat cue alignment above audible start`() {
        fun gridTrack(id: String, bpm: Double): TrackAnalysis {
            val beat = 60.0 / bpm
            val downbeats = generateSequence(0.5) { it + 4 * beat }.takeWhile { it < 199.0 }.toList()
            val energy = (0 until 400).map { EnergySample(it / 2.0, 1.0) }
            return TrackAnalysis(
                status = TrackAnalysis.STATUS_READY,
                trackId = id,
                duration = 200.0,
                bpm = bpm,
                beatInterval = beat,
                beatConfidence = 0.9,
                downbeats = downbeats,
                phraseBoundaries = downbeats.filterIndexed { index, _ -> index % 8 == 0 },
                firstBeat = 0.5,
                key = "C major",
                keyConfidence = 0.9,
                audibleStartTime = 0.5,
                contentEndTime = 198.0,
                mixInTime = downbeats[4],
                energyCurve = energy,
                vocalProbability = 0.1,
            )
        }

        val current = gridTrack("out", 120.0)
        val next = gridTrack("in", 111.0)
        val plan = planTransition(
            analysis = current,
            nextAnalysis = next,
            currentTrack = TransitionTrackInfo("out", 200_000),
            nextTrack = TransitionTrackInfo("in", 200_000),
            currentTime = 10.0,
            duration = 200.0,
            mode = CrossfadeMode.SMART,
            advanced = true,
            mixWindow = true,
            lCutAnywhere = false,
        )
        assertEquals(TransitionStyle.DJ_BLEND, plan.transitionStyle)
        assertTrue(plan.incomingCueTime >= 0.45, "cue should not drop into pre-beat silence: ${plan.incomingCueTime}")
        assertTrue(
            next.downbeats.any { kotlin.math.abs(it - plan.incomingCueTime) < 0.02 },
            "expected incomingCueTime ${plan.incomingCueTime} on a downbeat",
        )
        assertTrue(
            current.downbeats.any { kotlin.math.abs(it - plan.transitionStart) < 0.02 },
            "expected transitionStart ${plan.transitionStart} on a downbeat",
        )
    }
}
