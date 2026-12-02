// AETHER: BitChord's Automix (app/src/main/java/com/music/bitchord/playback/smart/TrackAnalyzer.kt,
// github.com/kushagrasinghx/BitChord): its analysis kept and streamlined to pure on-device
// deterministic C++ DSP (native/analyzer/audio_analysis.cpp and tempo_analysis.cpp); what fed it
// from BitChord's audio cache is replaced by [AnalysisAudio].
/*
 * Modeled on Orchard's own TrackAnalyzer (https://github.com/SFG5453/Orchard).
 *
 * Copyright (C) 2026 Kushagra Singh
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation, either version 3 of the License, or (at your
 * option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General
 * Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along
 * with this program. If not, see <https://www.gnu.org/licenses/>.
 */

package app.aether.player.automix

import android.content.Context
import android.media.MediaDataSource
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.util.UnstableApi
import app.aether.automix.*
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Where the analyser reads a song's audio: the whole of it, as it is on the phone (a kept song, the
 * phone's own music) or once Automix has fetched it (a stream, into its own cache).
 */
interface AnalysisAudio {
    /**
     * [trackId]'s audio, ready to read now, or null while it isn't on the phone yet; asked again on
     * the next tick. Asking is what starts fetching it. Never blocks.
     */
    fun copyOf(trackId: String): AnalysisCopy?

    /**
     * Optional fast streaming reader for provisional head-only BPM & key detection while the full
     * track is still downloading. Default returns null.
     */
    fun fastCopyOf(trackId: String): AnalysisCopy? = null
}

/** One readable copy of a song: [key] names that copy, [open] gives a fresh source over it each time. */
class AnalysisCopy(val key: String, val open: () -> MediaDataSource?)

/**
 * Produces [TrackAnalysis] for tracks that are about to be mixed, and hands it
 * to [TransitionPlanner].
 *
 * [analysisFor] is called from the crossfade watcher every tick, so it never
 * blocks or computes: it returns what is already known, and an unanalysed
 * track simply reads as no evidence, which the policy ladder answers with a
 * plain fade.
 */
@UnstableApi
class TrackAnalyzer(
    private val context: Context,
    private val audio: AnalysisAudio,
    /** How hard analysis may work: threads and priority. */
    private val performance: () -> AutomixPerformanceMode = { AutomixPerformanceMode.PERFORMANCE },
    /** Whether Automix wants background analysis now; priority Manual DJ requests bypass this. */
    private val wanted: () -> Boolean = { true },
) {

    init {
        AnalysisLog.install { message, error -> Log.w(TAG, message, error) }
    }

    /**
     * Whether background analysis is switched off right now: Automix is off. Read fresh at
     * every entry point and between stages of a pass in flight, unless a priority Manual DJ deck
     * request is active for that track.
     */
    private val stopped: Boolean get() = !wanted()

    /** The last thermal status the system reported; see [overheated]. */
    @Volatile private var thermalStatus = 0

    /**
     * Registered on first use rather than at construction: this class is a field initializer on
     * the playback service, which runs before the service has a base context to ask for a service.
     */
    private val thermalWatch by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.getSystemService(PowerManager::class.java)?.let { power ->
                thermalStatus = power.currentThermalStatus
                power.addThermalStatusListener(Runnable::run) { thermalStatus = it }
            }
        }
    }

    /**
     * Whether the phone has asked apps to shed load. No new pass is started
     * while it has: a pass is tens of seconds of decoding and inference, and
     * started on a phone already throttled to half its clocks it is the load
     * that keeps it there — measured, a session of back-to-back analyses held
     * a phone at SEVERE with every frame of the UI missing its vsync. A track
     * left unmeasured gets a plain crossfade, and is measured on a later tick
     * once the phone has cooled. A pass already running finishes.
     *
     * AETHER: refused outright only at CRITICAL. A phone being charged sits at
     * SEVERE for as long as it charges (the A059 did, measured 2026-11-17), and
     * refusing there left every song unmeasured, every transition a plain
     * crossfade. At SEVERE a pass runs gently instead ([warm]): one thread, at
     * background priority, and never back to back, which is the load BitChord
     * measured holding a phone there.
     */
    private val overheated: Boolean
        get() {
            thermalWatch
            return thermalStatus >= PowerManager.THERMAL_STATUS_CRITICAL ||
                (warm && SystemClock.elapsedRealtime() - lastPassEndedAt < WARM_REST_MS)
        }

    /** The phone is hot, short of critical: passes run one at a time, gently. See [overheated]. */
    private val warm: Boolean
        get() {
            thermalWatch
            return thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
        }

    /** When the last pass finished, so a warm phone rests between them. */
    @Volatile private var lastPassEndedAt = 0L

    private val results = ConcurrentHashMap<String, TrackAnalysis>()
    private val running = ConcurrentHashMap.newKeySet<String>()

    /**
     * How many times each track's whole-track pass has been refused for
     * decoding short. Counted rather than flagged so a rendition still filling
     * in its holes gets a few more chances, while one that is genuinely
     * truncated stops being re-decoded on every tick.
     */
    private val shortDecodes = ConcurrentHashMap<String, Int>()

    /** Tracks already looked for on disk this session; see [restoreOnce]. */
    private val restoreAttempted = ConcurrentHashMap.newKeySet<String>()

    /** Results that survive the process, kept inside cache storage with bounded size. */
    private val store = AnalysisStore {
        app.aether.player.PlayerCaches.pruneLegacyAnalysis(context)
        context.cacheDir
    }.also { app.aether.player.PlayerCaches.registerAnalysisStore(it) }

    /**
     * Cache keys already put through the whole-track pass, whatever came of it.
     *
     * What reopens a track that was written off: a copy of it nobody has read
     * yet. Without this the write-off is final for the session, and a rendition
     * that arrives seconds later — a quality upgrade, or the head fetch the
     * analyzer itself asked for — is never looked at. Measured, a track was
     * given up on at 22:09:24 and its `#hifi` copy finished downloading at
     * 22:09:41.
     */
    private val triedRenditions = ConcurrentHashMap.newKeySet<String>()
    private val previewRunning = ConcurrentHashMap.newKeySet<String>()
    private val previewAttempted = ConcurrentHashMap.newKeySet<String>()
    private val fullAnalyzed = ConcurrentHashMap.newKeySet<String>()
    private val priorityTracks = ConcurrentHashMap.newKeySet<String>()
    private val dspLock = Any()

    private fun isAborted(trackId: String): Boolean = stopped && trackId !in priorityTracks

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "aether-automix-analysis").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY
        }
    }

    private val previewExecutor = Executors.newFixedThreadPool(3) { runnable ->
        Thread(runnable, "aether-automix-preview").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY
        }
    }

    /**
     * What is known about [trackId] right now: never a computation, never a
     * block. Returns an empty analysis for anything not yet finished, which
     * [assessTransitionTier] reads as no evidence rather than as a failure.
     */
    fun analysisFor(trackId: String): TrackAnalysis = results[trackId] ?: TrackAnalysis(trackId = trackId)

    /**
     * Reads cached on-disk or in-memory analysis synchronously without starting an analyzer pass.
     * Used by the Dual-Deck console and automix to match BPM and Camelot keys for queued candidates.
     */
    fun cachedAnalysis(trackId: String): TrackAnalysis? =
        results[trackId]?.takeIf { it.isUsable } ?: store.load(trackId)?.takeIf { it.isUsable }

    /**
     * Looks [trackId] up on disk, once, off the playback thread.
     *
     * Deliberately not folded into [analysisFor], which is called several times
     * per tick from the playback thread and must never touch the filesystem.
     * The result lands in [results] a tick or two later, which is immaterial
     * against the seconds a real analysis takes — and against the alternative,
     * which is not having it at all.
     */
    private fun restoreOnce(trackId: String) {
        if (results.containsKey(trackId)) return
        // The set doubles as the once-guard: add() is true only for the first
        // caller, so a track with nothing stored is looked for once per session
        // rather than on every tick.
        if (!restoreAttempted.add(trackId)) return
        executor.execute {
            val stored = store.load(trackId) ?: return@execute
            Log.d(TAG, "Restored analysis for $trackId: bpm=${stored.bpm} conf=${stored.beatConfidence}")
            fullAnalyzed.add(trackId)
            results[trackId] = stored
        }
    }

    /** True once [trackId] has a result, including a failure. Nothing more will arrive. */
    fun isAnalysed(trackId: String): Boolean = results.containsKey(trackId)

    /**
     * True while a decode and inference for [trackId] is actually in flight.
     *
     * Distinct from "not analysed": a track waiting on bytes and a track being
     * worked on right now are the same absence of a result, and the difference
     * is the difference between something being wrong and something simply
     * taking the several seconds it takes.
     */
    fun isAnalysing(trackId: String): Boolean = trackId in running || trackId in previewRunning

    /**
     * Queues [trackId] for analysis immediately as a priority Manual DJ deck request, bypassing
     * the Smart Fade [wanted] gate so Deck A & Deck B telemetry, beat grids, and key matching work
     * even when automatic transitions are off.
     */
    fun requestPriority(trackId: String, durationSeconds: Double) {
        if (trackId.isBlank()) return
        priorityTracks.add(trackId)
        requestInternal(trackId, durationSeconds, urgent = true, bypassStopped = true)
    }

    /**
     * Queues [trackId] for analysis if it isn't done or in flight. Cheap to call on every tick: a
     * track measured before (in any session) is restored from the store, and one whose audio isn't
     * on the phone yet triggers an instant 15s head-stream preview pass while the whole file downloads.
     */
    fun request(trackId: String, durationSeconds: Double, urgent: Boolean = false) {
        requestInternal(trackId, durationSeconds, urgent = urgent, bypassStopped = false)
    }

    private fun requestInternal(
        trackId: String,
        durationSeconds: Double,
        urgent: Boolean,
        bypassStopped: Boolean,
    ) {
        if (trackId.isBlank()) return
        if (!bypassStopped && isAborted(trackId)) return
        if (trackId in running) {
            if (urgent) synchronized(waiting) { waiting.firstOrNull { it.trackId == trackId }?.urgent = true }
            return
        }
        restoreOnce(trackId)
        if (overheated) return
        val recorded = results[trackId]
        val hasWhole = trackId in fullAnalyzed || (recorded != null && recorded.status == TrackAnalysis.STATUS_READY && !recorded.isUsable)
        if (hasWhole) {
            priorityTracks.remove(trackId)
            return
        }

        val copy = audio.copyOf(trackId)
        if ((recorded == null || !recorded.isUsable) &&
            trackId !in previewAttempted &&
            previewRunning.add(trackId)
        ) {
            val headCopy = audio.fastCopyOf(trackId) ?: copy
            if (headCopy != null) {
                previewAttempted.add(trackId)
                previewExecutor.execute { runHeadPreview(trackId, durationSeconds, headCopy) }
            } else {
                previewRunning.remove(trackId)
            }
        }
        if (copy == null) {
            if (trackId !in previewRunning) priorityTracks.remove(trackId)
            return
        }
        if (recorded != null && copy.key in triedRenditions) {
            if (trackId !in previewRunning) priorityTracks.remove(trackId)
            return
        }
        if (!running.add(trackId)) return

        synchronized(waiting) { waiting += Waiting(trackId, durationSeconds, urgent, nextTicket++) }
        executor.execute(::runNext)
    }

    private fun runHeadPreview(trackId: String, durationSeconds: Double, copy: AnalysisCopy) {
        try {
            if (isAborted(trackId) || trackId in fullAnalyzed) return
            val effectiveDuration = if (durationSeconds.isFinite() && durationSeconds > 0.0) {
                durationSeconds
            } else {
                copy.open()?.use(AudioDecoder::containerDurationSeconds) ?: 180.0
            }
            val decodeSpan = minOf(effectiveDuration, HEAD_PREVIEW_SECONDS)
            if (decodeSpan < MIN_HEAD_SECONDS) return
            val decoded = copy.open()?.use { AudioDecoder.decodeRegion(it, 0.0, decodeSpan) { isAborted(trackId) } } ?: return
            val (pcm, _) = decoded
            val decodedSec = if (pcm.sampleRate > 0) pcm.samples.size / pcm.sampleRate else 0.0
            if (decodedSec < MIN_HEAD_SECONDS || isAborted(trackId)) return
            val totalDur = effectiveDuration.coerceAtLeast(decodedSec)
            val structRate = TrackFeatures.sampleRate
            val features = synchronized(dspLock) {
                val samples = if (abs(pcm.sampleRate - structRate) > 1.0) {
                    TrackFeatures.resample(pcm.samples, pcm.sampleRate, structRate) ?: return@synchronized null
                } else {
                    pcm.samples
                }
                TrackFeatures.analyze(samples, totalDur)
            } ?: return
            if (features.bpm <= 0.0 || isAborted(trackId)) return

            val dspProvision = provisionalAnalysis(trackId, totalDur, decodeSpan, features)
            results.putIfAbsent(trackId, dspProvision)
            Log.d(TAG, "Fast C++ DSP head preview $trackId: ${features.bpm} BPM ${features.key} (${decodedSec}s)")
        } catch (t: Throwable) {
            Log.w(TAG, "Fast preview failed for $trackId: ${t.message}")
        } finally {
            previewRunning.remove(trackId)
            if (trackId !in running) priorityTracks.remove(trackId)
        }
    }

    private fun provisionalAnalysis(
        trackId: String,
        duration: Double,
        measuredSpan: Double,
        features: TrackFeatures.Features,
    ): TrackAnalysis {
        val beatSec = if (features.beatInterval > 0.0) features.beatInterval else 60.0 / features.bpm
        val first = features.firstBeat.takeIf { it.isFinite() && it >= 0.0 } ?: 0.25
        val rawDownbeats = if (features.downbeats.isNotEmpty()) {
            features.downbeats
        } else {
            generateSequence(first) { it + beatSec * 4.0 }.takeWhile { it < measuredSpan + 0.5 }.toList()
        }
        val downbeats = rawDownbeats.filter { it <= measuredSpan + 0.5 }
        val allBeats = dspBeatGrid(first, beatSec, minOf(duration, DSP_SIDE_WINDOW_SECONDS))
        val conf = features.beatConfidence.coerceIn(0.0, 0.85)
        val headEnd = minOf(duration, DSP_SIDE_WINDOW_SECONDS)
        // Deliberately omit tail/exit anchors: only the opening ~15s was decoded here, so head
        // analysis informs entry cues only until the whole-track pass lands.
        return TrackAnalysis(
            status = TrackAnalysis.STATUS_READY,
            trackId = trackId,
            duration = duration,
            contentEndTime = 0.0,
            bpm = features.bpm,
            beatInterval = beatSec,
            beatConfidence = conf,
            downbeats = downbeats,
            firstBeat = first,
            phraseBoundaries = features.phraseBoundaries.filter { it <= measuredSpan + 0.5 },
            key = features.key,
            keyConfidence = features.keyConfidence,
            audibleStartTime = features.audibleStartTime,
            pickupTime = features.pickupTime,
            introEndTime = features.introEndTime,
            outroStartTime = 0.0,
            mixInTime = features.mixInTime.takeIf { it > 0.0 } ?: downbeats.getOrElse(4) { first },
            mixOutTime = 0.0,
            mixInCandidates = features.mixInCandidates,
            mixOutCandidates = emptyList(),
            energyCurve = features.energyCurve,
            lowEnergyCurve = features.lowEnergyCurve,
            vocalActivityMask = features.vocalActivityMask.map(::heuristicVocalOnModelScale),
            vocalProbability = 0.0,
            headBeats = beatSide(allBeats, downbeats, features.bpm, conf, 0.0, headEnd),
            tailBeats = null,
            vocalWindows = listOfNotNull(dspVocalWindow(features)),
        )
    }

    /** A pass waiting for the thread. */
    private class Waiting(val trackId: String, val durationSeconds: Double, @Volatile var urgent: Boolean, val ticket: Long)

    private val waiting = ArrayList<Waiting>()
    private var nextTicket = 0L

    /** One task per request: each runs the most pressing pass still waiting (urgent first, then oldest). */
    private fun runNext() {
        val next = synchronized(waiting) {
            val pick = mostPressing(waiting, { it.urgent }, { it.ticket }) ?: return
            waiting.remove(pick)
            pick
        }
        runPass(next.trackId, next.durationSeconds)
    }

    private fun runPass(trackId: String, durationSeconds: Double) {
        run {
            try {
                Process.setThreadPriority(
                    if (performance() == AutomixPerformanceMode.EFFICIENT || warm) {
                        Process.THREAD_PRIORITY_BACKGROUND
                    } else {
                        Process.THREAD_PRIORITY_DEFAULT
                    },
                )
                if (trackId in fullAnalyzed && results[trackId]?.isUsable == true) return@run
                if (isAborted(trackId)) return@run
                val outcome = analyze(trackId, durationSeconds)
                val whole = outcome.analysis
                if (whole != null) {
                    results[trackId] = whole
                    if (whole.isUsable) fullAnalyzed.add(trackId)
                    shortDecodes.remove(trackId)
                    store.save(trackId, whole)
                    restoreAttempted.add(trackId)
                } else if (outcome.decodedShort &&
                    shortDecodes.merge(trackId, 1, Int::plus)!! >= MAX_SHORT_DECODE_ATTEMPTS
                ) {
                    Log.w(TAG, "Giving up on $trackId after $MAX_SHORT_DECODE_ATTEMPTS short decodes")
                    results[trackId] = TrackAnalysis(
                        status = TrackAnalysis.STATUS_READY,
                        trackId = trackId,
                        duration = durationSeconds,
                    )
                }
            } catch (error: Throwable) {
                Log.w(TAG, "Analysis of $trackId failed", error)
                results[trackId] = TrackAnalysis(
                    status = TrackAnalysis.STATUS_READY,
                    trackId = trackId,
                    duration = durationSeconds,
                )
            } finally {
                lastPassEndedAt = SystemClock.elapsedRealtime()
                running.remove(trackId)
                if (trackId !in previewRunning) priorityTracks.remove(trackId)
            }
        }
    }

    /**
     * What a whole-track pass came back with.
     *
     * [decodedShort] is the difference between "this copy is broken, strike it"
     * and "there was no copy to read", which the caller counts very differently:
     * three strikes writes a track off for the session. Conflating the two spent
     * all three in 922ms on a track whose only complete copy had just been
     * rejected — the following two attempts decoded nothing because there was
     * nothing left to decode, and were counted as though they had tried.
     */
    private class WholeTrack(val analysis: TrackAnalysis?, val decodedShort: Boolean = false)

    /**
     * What the whole-track C++ DSP pass came back with.
     *
     * [decodedShort] distinguishes a broken/incomplete copy from an unreadable container.
     */
    private class Structural(
        val features: TrackFeatures.Features?,
        val levelWindow: CurveWindow? = null,
        val decodedShort: Boolean = false,
    )

    /**
     * Decodes the whole track and reduces it to deterministic C++ DSP features and an RMS level
     * curve. Keeping the PCM buffer local here ensures the entire audio array is eligible for GC
     * as soon as this method returns.
     */
    private fun structure(
        trackId: String,
        copy: AnalysisCopy,
        effectiveDuration: Double,
    ): Structural {
        val structRate = TrackFeatures.sampleRate
        val decoded = copy.open()?.use { AudioDecoder.decodeRegion(it, 0.0, effectiveDuration) { isAborted(trackId) } }
            ?: return Structural(null)
        val (pcm, actualStart) = decoded

        val decodedSeconds = if (pcm.sampleRate > 0) pcm.samples.size / pcm.sampleRate else 0.0
        if (decodedSeconds < effectiveDuration * MIN_DECODED_FRACTION) {
            Log.w(
                TAG,
                "Analysis of $trackId refused: ${copy.key} decoded " +
                    "${"%.1f".format(Locale.ROOT, decodedSeconds)}s of a " +
                    "${"%.1f".format(Locale.ROOT, effectiveDuration)}s " +
                    "container: cached with holes, or a truncated file?",
            )
            return Structural(null, decodedShort = true)
        }

        val samples = if (abs(pcm.sampleRate - structRate) > 1.0) {
            TrackFeatures.resample(pcm.samples, pcm.sampleRate, structRate) ?: return Structural(null)
        } else {
            pcm.samples
        }

        val levelWindow = monoLevelCurve(samples, structRate, actualStart)
        return Structural(TrackFeatures.analyze(samples, effectiveDuration), levelWindow = levelWindow)
    }

    /**
     * The whole-track deterministic C++ DSP pass. A null [WholeTrack.analysis] means "not now,
     * try again"; see [structure]'s short-decode guard.
     */
    private fun analyze(trackId: String, durationSeconds: Double): WholeTrack {
        val copy = audio.copyOf(trackId) ?: return WholeTrack(null)
        triedRenditions.add(copy.key)
        val openSource = copy.open

        val containerDuration = openSource()?.use(AudioDecoder::containerDurationSeconds)?.takeIf { it.isFinite() && it > 1.0 }
        // Container headers carry the actual encoded audio duration; catalog metadata can drift
        // by several seconds on streamed uploads and cause valid decodes to strike out as "short".
        var effectiveDuration = containerDuration ?: durationSeconds
        if (!effectiveDuration.isFinite() || effectiveDuration <= 0) {
            effectiveDuration = durationSeconds
        }
        if (effectiveDuration <= 0) {
            Log.d(TAG, "Skipping $trackId: ${copy.key} has no readable duration")
            return WholeTrack(empty(trackId, 0.0))
        }

        val structural = structure(trackId, copy, effectiveDuration)
        if (isAborted(trackId)) return WholeTrack(null)
        if (structural.decodedShort) return WholeTrack(null, decodedShort = true)
        val features = structural.features ?: return WholeTrack(empty(trackId, effectiveDuration))

        val beatSec = if (features.beatInterval > 0.0) features.beatInterval else if (features.bpm > 0.0) 60.0 / features.bpm else 0.0
        val firstBeat = features.firstBeat.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val downbeats = if (features.downbeats.isNotEmpty()) {
            features.downbeats
        } else if (beatSec > 0.0) {
            generateSequence(firstBeat) { it + beatSec * 4.0 }.takeWhile { it < effectiveDuration - 0.5 }.toList()
        } else {
            emptyList()
        }
        val allBeats = dspBeatGrid(firstBeat, beatSec, effectiveDuration)
        val headEnd = minOf(effectiveDuration, DSP_SIDE_WINDOW_SECONDS)
        val tailStart = max(0.0, effectiveDuration - DSP_SIDE_WINDOW_SECONDS)
        val headSide = beatSide(allBeats, downbeats, features.bpm, features.beatConfidence, 0.0, headEnd)
        val tailSide = beatSide(allBeats, downbeats, features.bpm, features.beatConfidence, tailStart, effectiveDuration)
        val vocalWin = dspVocalWindow(features)

        Log.d(
            TAG,
            "Analysed $trackId: bpm=${features.bpm} " +
                "conf=${features.beatConfidence} " +
                "key=${features.key} contentEnd=${features.contentEndTime} " +
                "mixOutCandidates=${features.mixOutCandidates.size} " +
                "grid=dsp downbeats=${downbeats.size}",
        )

        return WholeTrack(
            TrackAnalysis(
                status = TrackAnalysis.STATUS_READY,
                trackId = trackId,
                duration = effectiveDuration,
                contentEndTime = features.contentEndTime.takeIf { it > 0 } ?: effectiveDuration,
                bpm = features.bpm,
                beatInterval = beatSec,
                beatConfidence = features.beatConfidence,
                downbeats = downbeats,
                firstBeat = firstBeat,
                phraseBoundaries = features.phraseBoundaries,
                key = features.key,
                keyConfidence = features.keyConfidence,
                audibleStartTime = features.audibleStartTime,
                pickupTime = features.pickupTime,
                introEndTime = features.introEndTime,
                outroStartTime = features.outroStartTime,
                mixInTime = features.mixInTime,
                mixOutTime = features.mixOutTime,
                mixInCandidates = features.mixInCandidates,
                mixOutCandidates = features.mixOutCandidates,
                energyCurve = features.energyCurve,
                lowEnergyCurve = features.lowEnergyCurve,
                vocalActivityMask = features.vocalActivityMask.map(::heuristicVocalOnModelScale),
                vocalProbability = features.vocalProbability,
                headBeats = headSide,
                tailBeats = tailSide,
                vocalWindows = listOfNotNull(vocalWin),
                levelWindows = listOfNotNull(structural.levelWindow),
            ),
        )
    }

    private fun dspBeatGrid(firstBeat: Double, beatInterval: Double, duration: Double): List<Double> {
        if (beatInterval <= 0.0 || !beatInterval.isFinite()) return emptyList()
        val limit = max(duration, firstBeat)
        val out = ArrayList<Double>(((limit - firstBeat) / beatInterval).toInt().coerceAtLeast(1) + 4)
        var t = firstBeat.coerceAtLeast(0.0)
        while (t < limit) {
            out += t
            t += beatInterval
        }
        return out
    }

    private fun beatSide(
        allBeats: List<Double>,
        downbeats: List<Double>,
        bpm: Double,
        confidence: Double,
        from: Double,
        to: Double,
    ): BeatSide? {
        if (bpm <= 0.0 || allBeats.isEmpty()) return null
        val beats = allBeats.filter { it >= from && it <= to }
        if (beats.size < 4) return null
        return BeatSide(
            beats = beats,
            downbeats = downbeats.filter { it >= from && it <= to },
            bpm = bpm,
            confidence = confidence,
        )
    }

    private fun monoLevelCurve(samples: FloatArray, sampleRate: Double, actualStart: Double): CurveWindow? {
        val frame = (sampleRate / LEVEL_FRAME_RATE).toInt()
        if (frame <= 0) return null
        val count = samples.size / frame
        if (count <= 0) return null
        val values = FloatArray(count)
        for (index in 0 until count) {
            var sum = 0.0
            var n = 0
            var sample = index * frame
            val end = sample + frame
            while (sample < end) {
                val s = samples[sample]
                sum += s * s
                n++
                sample++
            }
            values[index] = levelFromRms(sqrt(sum / n)).toFloat()
        }
        return CurveWindow(actualStart, LEVEL_FRAME_RATE, values)
    }

    private fun dspVocalWindow(features: TrackFeatures.Features): CurveWindow? {
        val curve = features.energyCurve
        val mask = features.vocalActivityMask
        if (curve.size < 2 || mask.size != curve.size) return null
        val span = curve.last().time - curve.first().time
        if (span <= 0.0) return null
        val step = span / (curve.size - 1)
        if (step <= 0.0) return null
        return CurveWindow(
            startTime = curve.first().time,
            frameRate = 1.0 / step,
            values = FloatArray(mask.size) { heuristicVocalOnModelScale(mask[it]).toFloat() },
        )
    }

    /** Recorded ready-but-empty so a track that cannot be decoded is not retried every tick. */
    private fun empty(trackId: String, durationSeconds: Double) = TrackAnalysis(
        status = TrackAnalysis.STATUS_READY,
        trackId = trackId,
        duration = durationSeconds,
    )

    /**
     * Stereo audio of [fromSeconds]..[toSeconds] of [trackId] at [sampleRate], for a loop mix deck,
     * read off the copy analysis measured (so the deck's loop is cut from the same audio its downbeats
     * were found in). Blocking: call it off the main thread.
     */
    fun loopRegion(
        trackId: String,
        fromSeconds: Double,
        toSeconds: Double,
        sampleRate: Int,
    ): LoopRegion? {
        val began = SystemClock.elapsedRealtime()
        val copy = runCatching { audio.copyOf(trackId) }.getOrNull() ?: return null
        val (stereo, start) = copy.open()?.use { source ->
            AudioDecoder.decodeRegionStereo(source, max(0.0, fromSeconds), toSeconds) { stopped }
        } ?: return null
        if (stereo.left.isEmpty()) return null
        val rate = sampleRate.toDouble()
        val left: FloatArray
        val right: FloatArray
        if (abs(stereo.sampleRate - rate) > 0.5) {
            left = TrackFeatures.resample(stereo.left, stereo.sampleRate, rate) ?: return null
            right = TrackFeatures.resample(stereo.right, stereo.sampleRate, rate) ?: return null
        } else {
            left = stereo.left
            right = stereo.right
        }
        Log.d(
            TAG,
            "Loop region $trackId from ${copy.key}: asked ${"%.2f".format(Locale.ROOT, fromSeconds)}s, " +
                "got ${"%.3f".format(Locale.ROOT, start)}s + ${"%.2f".format(Locale.ROOT, left.size / rate)}s " +
                "at ${stereo.sampleRate.toInt()}->$sampleRate Hz in ${SystemClock.elapsedRealtime() - began}ms",
        )
        return LoopRegion(left, right, start)
    }

    /**
     * A three-band waveform of [fromSeconds]..[toSeconds] of [trackId], read off the same copy
     * analysis measured; null when there's no such copy to read. Blocking: call it off the main thread.
     */
    fun mixWaveform(
        trackId: String,
        fromSeconds: Double,
        toSeconds: Double,
        bins: Int,
        force: Boolean = false,
    ): MixWaveform.Bands? {
        val copy = runCatching {
            audio.copyOf(trackId) ?: if (force) audio.fastCopyOf(trackId) else null
        }.getOrNull() ?: return null
        return copy.open()?.use { source ->
            MixWaveform.build(source, fromSeconds, toSeconds, bins) { !force && isAborted(trackId) }
        }
    }

    fun release() {
        executor.shutdownNow()
        previewExecutor.shutdownNow()
        restoreAttempted.clear()
        shortDecodes.clear()
        triedRenditions.clear()
        previewRunning.clear()
        previewAttempted.clear()
        fullAnalyzed.clear()
        priorityTracks.clear()
    }

    private companion object {
        const val TAG = "AetherTrackAnalyzer"

        /** Head and tail beat-grid spans used for transition & loop searches (~65 s each end). */
        const val DSP_SIDE_WINDOW_SECONDS = 65.0

        /**
         * How much more than the average-bitrate estimate of the opening window
         * to insist on before decoding it. Covers the container header and the
         * fact that a track's opening is rarely at its own average bitrate.
         */
        const val HEAD_BYTES_MARGIN = 1.35

        /**
         * Floor under the computed threshold, and the whole requirement when the
         * duration is unknown. Roughly fifteen seconds at 128 kbps — a little
         * over [MIN_HEAD_SECONDS], so it guarantees a parsable container and a
         * usable decode without quietly reinstating the thirty-second demand the
         * bitrate estimate was just lowered away from.
         */
        const val MIN_HEAD_BYTES = 256L * 1024L

        /**
         * How much of the container's stated duration must actually decode
         * before the whole-track pass is trusted. Not 1.0: a decoder legitimately
         * comes up a frame or two short of the container's rounding, and
         * refusing over that would refuse everything.
         */
        const val MIN_DECODED_FRACTION = 0.95

        /** On a warm phone, the rest between one pass and the next. See [overheated]. */
        const val WARM_REST_MS = 60_000L

        /** Refusals before a track is written off as truncated rather than still filling in. */
        const val MAX_SHORT_DECODE_ATTEMPTS = 3

        /**
         * Clean-slate retries per rendition. One: a discard is worth doing when
         * the bytes on disk are unrecoverable and nothing would otherwise
         * overwrite them, and worth doing exactly once, because a second identical
         * answer means the source is serving that file rather than the cache
         * having mangled it.
         */
        const val MAX_RENDITION_DISCARDS = 1

        /**
         * How far two renditions' container durations may differ and still count
         * as the same cut. Generous enough for codec padding and the player's own
         * rounding, tight enough that a different edit of the same song — where a
         * borrowed beat grid would be useless — is rejected.
         */
        const val RENDITION_DURATION_TOLERANCE = 1.0

        /**
         * Stand-in bitrate for a rendition whose real length isn't recorded yet,
         * used only to rank copies against each other in [headSecondsOf]. About
         * 160kbps, the middle of what the streams in play here run at.
         */
        const val ASSUMED_BYTES_PER_SECOND = 20_000.0

        /**
         * The least decoded audio a head-only tempo estimate is allowed to rest
         * on. Twelve seconds is around 24 beats at 120 bpm — enough for the
         * grid's own confidence measure to mean something.
         */
        const val MIN_HEAD_SECONDS = 12.0

        /**
         * How much more of the file has to be cached before the head is worth
         * decoding again. Doubling bounds the attempts to a handful over a whole
         * download while still catching up quickly on a high-bitrate rendition
         * whose first attempt covered only a few seconds.
         */
        const val HEAD_RETRY_GROWTH = 2
        const val HEAD_PREVIEW_SECONDS = 15.0
    }
}

/** Which waiting pass goes next: one a mix is waiting on ([urgent]) first, then the one asked for first. */
internal fun <T> mostPressing(items: Collection<T>, urgent: (T) -> Boolean, ticket: (T) -> Long): T? =
    items.minWithOrNull(compareBy<T>({ !urgent(it) }, { ticket(it) }))
