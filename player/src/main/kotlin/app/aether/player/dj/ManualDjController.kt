@file:OptIn(UnstableApi::class)

package app.aether.player.dj

import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import app.aether.automix.HarmonicWheel
import app.aether.automix.TrackAnalysis
import app.aether.core.model.Track
import app.aether.player.AutomixState
import app.aether.player.Blend
import app.aether.player.automix.MixWaveform
import app.aether.player.automix.TransitionFilterProcessor
import app.aether.player.toMediaItem
import app.aether.player.toTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal class DjPeerHandle(
    val player: ExoPlayer,
    val isolator: DjIsolatorProcessor,
    val filter: TransitionFilterProcessor,
)

/**
 * Real-time dual-deck hardware DJ controller binding AETHER's two [ExoPlayer] instances and
 * per-deck DSP chains ([DjIsolatorProcessor] + [TransitionFilterProcessor]) to [ManualDjBus].
 *
 * Designed for main-thread ExoPlayer control and zero-blocking IO waveform / C++ DSP analysis.
 */
internal class ManualDjController(
    private val scope: CoroutineScope,
    private val buildStandby: () -> DjPeerHandle,
    private val currentSessionHandle: () -> DjPeerHandle,
    private val onAdoptMaster: (outgoing: ExoPlayer, incoming: ExoPlayer) -> Unit,
    private val onParkAutomation: () -> Unit,
    private val onWarmTrack: (MediaItem, playing: Boolean) -> Unit,
    private val requestPriorityAnalysis: (trackId: String, durationSeconds: Double) -> Unit,
    private val readAnalysis: (trackId: String) -> TrackAnalysis,
    private val decodeWaveform: (trackId: String, durationSeconds: Double, bins: Int) -> MixWaveform.Bands?,
    private val crossfaderCurveSetting: StateFlow<Int>,
    private val autoCueSetting: StateFlow<Boolean>,
    private val headroomTrimSetting: StateFlow<Boolean>,
    private val blendBarsSetting: StateFlow<Int>,
) : DjControlsBackend {

    private var leftPeer: DjPeerHandle? = null
    private var rightPeer: DjPeerHandle? = null
    private var leftListener: Player.Listener? = null
    private var rightListener: Player.Listener? = null

    private var preservedQueueTail: List<MediaItem> = emptyList()
    private var savedRepeatMode: Int = Player.REPEAT_MODE_OFF
    private val userTouchedSeek = mutableSetOf<DeckId>()
    private val scrubWasPlaying = mutableMapOf<DeckId, Boolean>()
    private val scrubTargetMs = mutableMapOf<DeckId, Long>()
    private val lastScrubSeekUptime = mutableMapOf<DeckId, Long>()
    private val lastAnalysisAskUptime = mutableMapOf<DeckId, Long>()
    private val nudgePercent = mutableMapOf(DeckId.A to 0f, DeckId.B to 0f)
    private val smoothMeterPeak = mutableMapOf(DeckId.A to 0f, DeckId.B to 0f)
    private val smoothMeterRms = mutableMapOf(DeckId.A to 0f, DeckId.B to 0f)
    private val lastLoopJumpUptime = mutableMapOf(DeckId.A to 0L, DeckId.B to 0L)

    private var tickJob: Job? = null
    private var autoBlendJob: Job? = null
    private val waveformJobs = mutableMapOf<DeckId, Job>()
    private val waveformCache = object : LinkedHashMap<String, MixWaveform.Bands>(MAX_WAVEFORM_CACHE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MixWaveform.Bands>?): Boolean =
            size > MAX_WAVEFORM_CACHE
    }

    init {
        ManualDjBus.handler = this
        scope.launch {
            crossfaderCurveSetting.collect { code ->
                if (!ManualDjBus.isEngaged) return@collect
                updateState { it.copy(crossfaderCurve = CrossfaderCurve.fromCode(code)) }
                applyMixerState(ManualDjBus._state.value)
            }
        }
        scope.launch {
            autoCueSetting.collect { on ->
                if (!ManualDjBus.isEngaged) return@collect
                updateState { it.copy(autoCue = on) }
            }
        }
        scope.launch {
            headroomTrimSetting.collect { on ->
                if (!ManualDjBus.isEngaged) return@collect
                updateState { it.copy(headroomTrim = on) }
                applyMixerState(ManualDjBus._state.value)
            }
        }
        scope.launch {
            blendBarsSetting.collect { bars ->
                if (!ManualDjBus.isEngaged) return@collect
                updateState { it.copy(defaultBlendBars = bars) }
            }
        }
    }

    override fun open(initialDeckB: Track?) {
        val current = ManualDjBus._state.value
        if (current.active) {
            if (initialDeckB != null) loadTrack(DeckId.B, initialDeckB)
            return
        }

        onParkAutomation()

        val primary = currentSessionHandle()
        val secondary = buildStandby()
        leftPeer = primary
        rightPeer = secondary

        // Preserve items queued after the active track and repeat state so handing off back keeps Up Next intact.
        preservedQueueTail = snapshotQueueTail(primary.player)
        savedRepeatMode = primary.player.repeatMode

        primary.player.repeatMode = Player.REPEAT_MODE_OFF
        primary.player.pauseAtEndOfMediaItems = true
        primary.player.playbackParameters = PlaybackParameters.DEFAULT

        secondary.player.playWhenReady = false
        secondary.player.repeatMode = Player.REPEAT_MODE_OFF
        secondary.player.pauseAtEndOfMediaItems = true
        secondary.player.playbackParameters = PlaybackParameters.DEFAULT

        attachPlayerListener(DeckId.A, primary)
        attachPlayerListener(DeckId.B, secondary)

        primary.isolator.resetFlat()
        primary.isolator.meteringEnabled = true
        primary.filter.open()
        primary.filter.parkEcho()
        primary.filter.setBlendTrim(1f)

        secondary.isolator.resetFlat()
        secondary.isolator.meteringEnabled = true
        secondary.filter.open()
        secondary.filter.parkEcho()
        secondary.filter.setBlendTrim(1f)

        val itemA = primary.player.currentMediaItem
        val trackA = itemA?.toTrack()
        val durA = resolveDurationMs(primary.player, trackA)
        val posA = primary.player.currentPosition.coerceAtLeast(0L)
        val playingA = primary.player.playWhenReady && primary.player.playbackState != Player.STATE_ENDED

        val nextIdx = primary.player.nextMediaItemIndex
        val nextItem = if (nextIdx != C.INDEX_UNSET) primary.player.getMediaItemAt(nextIdx) else null
        val targetDeckB = initialDeckB ?: nextItem?.toTrack()
        if (targetDeckB == null) {
            secondary.player.clearMediaItems()
        }

        userTouchedSeek.clear()
        scrubWasPlaying.clear()
        lastAnalysisAskUptime.clear()
        nudgePercent[DeckId.A] = 0f
        nudgePercent[DeckId.B] = 0f
        smoothMeterPeak[DeckId.A] = 0f
        smoothMeterPeak[DeckId.B] = 0f
        smoothMeterRms[DeckId.A] = 0f
        smoothMeterRms[DeckId.B] = 0f

        val rawA = DeckState(
            id = DeckId.A,
            track = trackA,
            isReady = primary.player.playbackState == Player.STATE_READY,
            isPlaying = playingA,
            isAnalysing = trackA != null,
            clock = DeckClock(posA, System.nanoTime(), 1f, playingA),
            durationMs = durA,
            cuePointMs = 0L,
            waveform = trackA?.id?.value?.let { waveformCache[it] },
        )
        val initA = trackA?.let { rawA.withAnalysis(readAnalysis(it.id.value)) } ?: rawA

        val initB = DeckState(id = DeckId.B)

        val baseState = ManualDjState(
            active = true,
            deckA = initA,
            deckB = initB,
            masterDeck = DeckId.A,
            crossfader = -1f,
            crossfaderCurve = CrossfaderCurve.fromCode(crossfaderCurveSetting.value),
            headroomTrim = headroomTrimSetting.value,
            autoCue = autoCueSetting.value,
            defaultBlendBars = blendBarsSetting.value,
        )
        ManualDjBus._state.value = enrichComparison(baseState)
        applyMixerState(ManualDjBus._state.value)

        if (itemA != null && trackA != null) {
            prepareAnalysisAndWaveform(DeckId.A, itemA, trackA, durA)
        }
        if (targetDeckB != null) {
            loadTrack(DeckId.B, targetDeckB)
        }

        startTicker()
    }

    override fun close() {
        val st = ManualDjBus._state.value
        if (!st.active) return

        tickJob?.cancel()
        tickJob = null
        autoBlendJob?.cancel()
        autoBlendJob = null
        waveformJobs.values.forEach { it.cancel() }
        waveformJobs.clear()
        lastAnalysisAskUptime.clear()

        val peerA = leftPeer
        val peerB = rightPeer
        detachPlayerListeners()

        if (peerA != null && peerB != null) {
            val (volA, volB, _) = DjMath.mixVolumes(
                st.deckA.channelFader,
                st.deckB.channelFader,
                st.crossfader,
                st.crossfaderCurve,
                st.headroomTrim,
            )
            val bDominant = DjMath.isDeckBDominant(
                hasDeckATrack = st.deckA.track != null,
                deckAPlaying = st.deckA.isPlaying,
                hasDeckBTrack = st.deckB.track != null,
                deckBPlaying = st.deckB.isPlaying,
                volA = volA,
                volB = volB,
                crossfader = st.crossfader,
            )

            val winner = if (bDominant) peerB else peerA
            val loser = if (bDominant) peerA else peerB

            // Reset DSP processors & playback speed cleanly before resuming normal session playback.
            for (peer in listOf(peerA, peerB)) {
                peer.isolator.resetFlat()
                peer.isolator.meteringEnabled = false
                peer.filter.open()
                peer.filter.parkEcho()
                peer.filter.setBlendTrim(1f)
                peer.player.playbackParameters = PlaybackParameters.DEFAULT
                peer.player.pauseAtEndOfMediaItems = false
            }

            loser.player.playWhenReady = false
            loser.player.repeatMode = Player.REPEAT_MODE_OFF
            loser.player.volume = 1f
            winner.player.repeatMode = savedRepeatMode
            winner.player.volume = 1f

            // Ensure the winning deck keeps the listener's preserved Up Next queue items.
            val currentSession = currentSessionHandle()
            if (winner.player.mediaItemCount <= 1 && preservedQueueTail.isNotEmpty()) {
                val winId = winner.player.currentMediaItem?.mediaId
                val filteredTail = preservedQueueTail.filter { it.mediaId != winId }
                if (filteredTail.isNotEmpty()) {
                    winner.player.addMediaItems(filteredTail)
                }
            }
            if (winner.player !== currentSession.player) {
                onAdoptMaster(currentSession.player, winner.player)
            }
        }

        AutomixState.publish(null)
        leftPeer = null
        rightPeer = null
        preservedQueueTail = emptyList()
        savedRepeatMode = Player.REPEAT_MODE_OFF
        ManualDjBus._state.value = ManualDjState(active = false)
    }

    override fun reset() {
        if (!ManualDjBus.isEngaged) return
        cancelAutoBlend()
        scrubWasPlaying.clear()
        scrubTargetMs.clear()
        lastScrubSeekUptime.clear()
        for (deck in DeckId.entries) {
            // Prevent pending analysis from moving a deliberately reset deck to its auto-cue.
            userTouchedSeek.add(deck)
            nudgePercent[deck] = 0f
            smoothMeterPeak[deck] = 0f
            smoothMeterRms[deck] = 0f
            lastLoopJumpUptime[deck] = 0L
            peerFor(deck)?.let { peer ->
                peer.player.pause()
                peer.player.playbackParameters = PlaybackParameters.DEFAULT
                peer.isolator.resetFlat()
                peer.filter.open()
                peer.filter.parkEcho()
            }
        }
        val now = System.nanoTime()
        updateState { st ->
            val master = if (st.deckA.track == null && st.deckB.track != null) DeckId.B else DeckId.A
            enrichComparison(st.copy(
                resetGeneration = st.resetGeneration + 1,
                deckA = st.deckA.resetControls(leftPeer?.player?.currentPosition?.coerceAtLeast(0L) ?: 0L, now),
                deckB = st.deckB.resetControls(rightPeer?.player?.currentPosition?.coerceAtLeast(0L) ?: 0L, now),
                masterDeck = master, crossfader = if (master == DeckId.A) -1f else 1f,
                crossfaderCurve = CrossfaderCurve.fromCode(crossfaderCurveSetting.value),
                autoBlendActive = false, autoBlendProgress = 0f,
                autoBlendBars = st.defaultBlendBars,
                autoBlendTargetDeck = if (master == DeckId.A) DeckId.B else DeckId.A,
                statusNote = "DJ reset. Decks paused; mixer, effects, pitch, loops and cues reset.",
            ))
        }
        applyMixerState(ManualDjBus._state.value)
    }

    override fun setMaster(deck: DeckId) {
        updateState { enrichComparison(it.copy(masterDeck = deck)) }
    }

    override fun loadTrack(deck: DeckId, track: Track) {
        if (!ManualDjBus.isEngaged) open()
        val peer = peerFor(deck) ?: return
        autoBlendJob?.let { job ->
            if (ManualDjBus._state.value.autoBlendTargetDeck == deck) {
                job.cancel()
                autoBlendJob = null
            }
        }

        if (deck == DeckId.A) userTouchedSeek.remove(DeckId.A) else userTouchedSeek.remove(DeckId.B)
        nudgePercent[deck] = 0f

        val item = track.toMediaItem()
        val durMs = track.durationMs?.takeIf { it > 0L } ?: 0L
        val cachedWave = waveformCache[track.id.value]
        val existingAnalysis = readAnalysis(track.id.value)

        lastAnalysisAskUptime.remove(deck)

        updateDeck(deck) { prev ->
            prev.copy(
                track = track,
                isLoading = true,
                isReady = false,
                isPlaying = false,
                isAnalysing = true,
                errorMessage = null,
                clock = DeckClock(0L, System.nanoTime(), 1f, false),
                durationMs = durMs.takeIf { it > 0L } ?: (existingAnalysis.duration * 1000.0).roundToLong().coerceAtLeast(0L),
                pitchPercent = 0f,
                syncEnabled = false,
                cuePointMs = 0L,
                isCuePreviewing = false,
                hotCues = emptyMap(),
                loop = BeatLoopState(),
                waveform = cachedWave,
            ).withAnalysis(existingAnalysis)
        }

        peer.player.playWhenReady = false
        peer.player.playbackParameters = PlaybackParameters.DEFAULT
        peer.player.setMediaItem(item)
        peer.player.prepare()

        // If user enabled Auto-Cue and analysis already exists, cue immediately to audible start/first downbeat.
        val st = ManualDjBus._state.value
        if (st.autoCue && existingAnalysis.isUsable) {
            val cueMs = preferredAutoCueMs(existingAnalysis, durMs)
            if (cueMs > 0L) {
                peer.player.seekTo(cueMs)
                updateDeck(deck) {
                    it.copy(
                        cuePointMs = cueMs,
                        clock = DeckClock(cueMs, System.nanoTime(), it.playbackSpeed, false),
                    )
                }
            }
        }

        prepareAnalysisAndWaveform(deck, item, track, durMs)
        applyMixerState(ManualDjBus._state.value)
    }

    override fun togglePlay(deck: DeckId) {
        val st = deckState(deck)
        if (st.isPlaying) pause(deck) else play(deck)
    }

    override fun play(deck: DeckId) {
        val peer = peerFor(deck) ?: return
        val st = deckState(deck)
        if (st.track == null) return

        // Restart from top or cue point if deck reached track end.
        if (peer.player.playbackState == Player.STATE_ENDED ||
            (st.durationMs > 0L && peer.player.currentPosition >= st.durationMs - 250L)
        ) {
            val restartMs = st.cuePointMs.coerceIn(0L, max(0L, st.durationMs - 200L))
            peer.player.seekTo(restartMs)
        }
        peer.player.play()
        val nowPos = peer.player.currentPosition.coerceAtLeast(0L)
        updateDeck(deck) {
            it.copy(
                isPlaying = true,
                clock = DeckClock(nowPos, System.nanoTime(), effectiveSpeedOf(deck, it), true),
            )
        }
    }

    override fun pause(deck: DeckId) {
        val peer = peerFor(deck) ?: return
        peer.player.pause()
        val nowPos = peer.player.currentPosition.coerceAtLeast(0L)
        updateDeck(deck) {
            it.copy(
                isPlaying = false,
                isCuePreviewing = false,
                clock = DeckClock(nowPos, System.nanoTime(), effectiveSpeedOf(deck, it), false),
            )
        }
    }

    override fun seekTo(deck: DeckId, positionMs: Long) {
        val peer = peerFor(deck) ?: return
        val st = deckState(deck)
        val clamped = positionMs.coerceIn(0L, max(0L, st.durationMs))
        userTouchedSeek.add(deck)
        peer.player.seekTo(clamped)
        updateDeck(deck) {
            val clearLoop = it.loop.active && (clamped < it.loop.startMs || clamped > it.loop.endMs)
            it.copy(
                loop = if (clearLoop) BeatLoopState() else it.loop,
                clock = DeckClock(clamped, System.nanoTime(), effectiveSpeedOf(deck, it), it.isPlaying),
            )
        }
    }

    override fun setCueAction(deck: DeckId, pressed: Boolean) {
        val peer = peerFor(deck) ?: return
        val st = deckState(deck)
        if (st.track == null) return

        if (pressed) {
            if (st.isPlaying) {
                peer.player.pause()
                peer.player.seekTo(st.cuePointMs)
                updateDeck(deck) {
                    it.copy(
                        isPlaying = false,
                        isCuePreviewing = false,
                        clock = DeckClock(st.cuePointMs, System.nanoTime(), effectiveSpeedOf(deck, it), false),
                    )
                }
            } else {
                val curMs = peer.player.currentPosition.coerceAtLeast(0L)
                if (abs(curMs - st.cuePointMs) <= CUE_MATCH_TOLERANCE_MS) {
                    peer.player.seekTo(st.cuePointMs)
                    peer.player.play()
                    updateDeck(deck) {
                        it.copy(
                            isPlaying = true,
                            isCuePreviewing = true,
                            clock = DeckClock(st.cuePointMs, System.nanoTime(), effectiveSpeedOf(deck, it), true),
                        )
                    }
                } else {
                    userTouchedSeek.add(deck)
                    updateDeck(deck) { it.copy(cuePointMs = curMs) }
                }
            }
        } else if (st.isCuePreviewing) {
            peer.player.pause()
            peer.player.seekTo(st.cuePointMs)
            updateDeck(deck) {
                it.copy(
                    isPlaying = false,
                    isCuePreviewing = false,
                    clock = DeckClock(st.cuePointMs, System.nanoTime(), effectiveSpeedOf(deck, it), false),
                )
            }
        }
    }

    override fun beatJump(deck: DeckId, beats: Double) {
        val peer = peerFor(deck) ?: return
        val st = deckState(deck)
        if (st.track == null || st.durationMs <= 0L) return
        val bpm = if (st.analyzedBpm in 40.0..220.0) st.analyzedBpm else 120.0
        val stepMs = ((60.0 / bpm) * beats * 1000.0).roundToLong()
        val cur = st.clock.positionAt(System.nanoTime(), st.durationMs)
        seekTo(deck, (cur + stepMs).coerceIn(0L, max(0L, st.durationMs - 100L)))
    }

    override fun scrubStart(deck: DeckId) {
        val peer = peerFor(deck) ?: return
        val st = deckState(deck)
        if (st.track == null) return
        scrubWasPlaying[deck] = st.isPlaying
        userTouchedSeek.add(deck)
        val cur = peer.player.currentPosition.coerceAtLeast(0L)
        scrubTargetMs[deck] = cur
        if (st.isPlaying) {
            peer.player.pause()
        }
        updateDeck(deck) {
            it.copy(clock = DeckClock(cur, System.nanoTime(), effectiveSpeedOf(deck, it), false))
        }
    }

    override fun scrubDelta(deck: DeckId, deltaMs: Long) {
        val peer = peerFor(deck) ?: return
        val st = deckState(deck)
        if (st.track == null) return
        val base = scrubTargetMs[deck] ?: st.clock.anchorPositionMs
        val next = (base + deltaMs).coerceIn(0L, max(0L, st.durationMs))
        scrubTargetMs[deck] = next

        // Smooth UI clock immediately on every frame, while throttling heavy ExoPlayer seeks cleanly.
        val now = SystemClock.elapsedRealtime()
        val lastSeek = lastScrubSeekUptime[deck] ?: 0L
        if (now - lastSeek >= SCRUB_SEEK_INTERVAL_MS) {
            lastScrubSeekUptime[deck] = now
            peer.player.seekTo(next)
        }
        updateDeck(deck) {
            it.copy(clock = DeckClock(next, System.nanoTime(), effectiveSpeedOf(deck, it), false))
        }
    }

    override fun scrubEnd(deck: DeckId) {
        val peer = peerFor(deck) ?: return
        val target = scrubTargetMs.remove(deck)
        if (target != null) {
            peer.player.seekTo(target)
        }
        val wasPlaying = scrubWasPlaying.remove(deck) == true
        if (wasPlaying) {
            peer.player.play()
        }
        val pos = target ?: peer.player.currentPosition.coerceAtLeast(0L)
        updateDeck(deck) {
            it.copy(
                isPlaying = wasPlaying,
                clock = DeckClock(pos, System.nanoTime(), effectiveSpeedOf(deck, it), wasPlaying),
            )
        }
    }

    override fun pitchNudge(deck: DeckId, deltaPercent: Float) {
        val peer = peerFor(deck) ?: return
        val st = deckState(deck)
        val clamped = deltaPercent.coerceIn(-6f, 6f)
        nudgePercent[deck] = clamped
        val totalSpeed = (1f + (st.pitchPercent + clamped) / 100f).coerceIn(0.75f, 1.25f)
        peer.player.playbackParameters = PlaybackParameters(totalSpeed)
        val nowPos = peer.player.currentPosition.coerceAtLeast(0L)
        updateDeck(deck) {
            it.copy(clock = DeckClock(nowPos, System.nanoTime(), totalSpeed, it.isPlaying))
        }
    }

    override fun setPitchPercent(deck: DeckId, percent: Float) {
        val clamped = percent.coerceIn(DjMath.MIN_PITCH_PERCENT, DjMath.MAX_PITCH_PERCENT)
        updateDeck(deck) {
            it.copy(pitchPercent = clamped, syncEnabled = false)
        }
        applySpeedToPeer(deck)

        // If this deck is the current master and the opposite deck is beat-synced, track its pitch change!
        val full = ManualDjBus._state.value
        if (full.masterDeck == deck) {
            val otherDeck = if (deck == DeckId.A) DeckId.B else DeckId.A
            val other = if (otherDeck == DeckId.A) full.deckA else full.deckB
            if (other.syncEnabled) {
                syncDeckToMaster(otherDeck)
            }
        }
        updateState { enrichComparison(it) }
    }

    override fun resetPitch(deck: DeckId) {
        updateDeck(deck) { it.copy(pitchPercent = 0f, syncEnabled = false) }
        applySpeedToPeer(deck)
        val full = ManualDjBus._state.value
        if (full.masterDeck == deck) {
            val otherDeck = if (deck == DeckId.A) DeckId.B else DeckId.A
            if ((if (otherDeck == DeckId.A) full.deckA else full.deckB).syncEnabled) {
                syncDeckToMaster(otherDeck)
            }
        }
        updateState { enrichComparison(it) }
    }

    override fun toggleSync(deck: DeckId) {
        val st = ManualDjBus._state.value
        val cur = if (deck == DeckId.A) st.deckA else st.deckB
        if (cur.syncEnabled) {
            updateDeck(deck) { it.copy(syncEnabled = false) }
            return
        }
        val otherDeck = if (deck == DeckId.A) DeckId.B else DeckId.A
        updateState { it.copy(masterDeck = otherDeck) }
        syncDeckToMaster(deck, alignPhase = true)
    }

    override fun beatAlignPhase(deck: DeckId) {
        val st = ManualDjBus._state.value
        val slave = if (deck == DeckId.A) st.deckA else st.deckB
        val otherDeck = if (deck == DeckId.A) DeckId.B else DeckId.A
        val master = if (otherDeck == DeckId.A) st.deckA else st.deckB
        val peer = peerFor(deck) ?: return
        if (slave.analyzedBpm <= 0.0 || master.analyzedBpm <= 0.0) return

        val nowNanos = System.nanoTime()
        val mPosSec = master.clock.positionAt(nowNanos, master.durationMs) / 1000.0
        val sPosSec = slave.clock.positionAt(nowNanos, slave.durationMs) / 1000.0
        val phaseDiffBeats = DjMath.phaseOffsetBeats(
            masterBpm = master.analyzedBpm,
            masterFirstBeatSec = master.firstBeatSec,
            masterPosSec = mPosSec,
            slaveBpm = slave.analyzedBpm,
            slaveFirstBeatSec = slave.firstBeatSec,
            slavePosSec = sPosSec,
        )
        if (abs(phaseDiffBeats) < 0.015) return
        val beatMs = (60.0 / slave.analyzedBpm) * 1000.0
        val shiftMs = (-phaseDiffBeats * beatMs).roundToLong()
        val nextMs = (peer.player.currentPosition + shiftMs).coerceIn(0L, max(0L, slave.durationMs - 100L))
        peer.player.seekTo(nextMs)
        updateDeck(deck) {
            it.copy(clock = DeckClock(nextMs, System.nanoTime(), effectiveSpeedOf(deck, it), it.isPlaying))
        }
        updateState { enrichComparison(it) }
    }

    override fun triggerHotCue(deck: DeckId, slot: Int) {
        if (slot !in 0..3) return
        val peer = peerFor(deck) ?: return
        val st = deckState(deck)
        if (st.track == null) return
        val existing = st.hotCues[slot]
        if (existing == null) {
            val curMs = st.clock.positionAt(System.nanoTime(), st.durationMs)
            updateDeck(deck) { it.copy(hotCues = it.hotCues + (slot to HotCue(slot, curMs))) }
        } else {
            userTouchedSeek.add(deck)
            peer.player.seekTo(existing.positionMs)
            if (!st.isPlaying) peer.player.play()
            updateDeck(deck) {
                it.copy(
                    isPlaying = true,
                    clock = DeckClock(existing.positionMs, System.nanoTime(), effectiveSpeedOf(deck, it), true),
                )
            }
        }
    }

    override fun clearHotCue(deck: DeckId, slot: Int) {
        updateDeck(deck) { it.copy(hotCues = it.hotCues - slot) }
    }

    override fun toggleLoop(deck: DeckId, beats: Double) {
        val st = deckState(deck)
        if (st.track == null || st.durationMs <= 0L) return
        if (st.loop.active && abs(st.loop.beats - beats) < 0.01) {
            exitLoop(deck)
            return
        }
        val posSec = st.clock.positionAt(System.nanoTime(), st.durationMs) / 1000.0
        val window = DjMath.snappedLoopWindow(
            posSec = posSec,
            beats = beats,
            bpm = st.analyzedBpm,
            firstBeatSec = st.firstBeatSec,
            durationSec = st.durationMs / 1000.0,
        ) ?: return
        updateDeck(deck) {
            it.copy(loop = BeatLoopState(active = true, beats = beats, startMs = window.first, endMs = window.second))
        }
    }

    override fun scaleLoop(deck: DeckId, factor: Double) {
        val st = deckState(deck)
        if (!st.loop.active || st.durationMs <= 0L) return
        val newBeats = (st.loop.beats * factor).coerceIn(0.25, 16.0)
        val bpm = if (st.analyzedBpm in 40.0..220.0) st.analyzedBpm else 120.0
        val lenMs = ((60.0 / bpm) * newBeats * 1000.0).roundToLong().coerceAtLeast(100L)
        val endMs = (st.loop.startMs + lenMs).coerceAtMost(st.durationMs)
        updateDeck(deck) {
            it.copy(loop = it.loop.copy(beats = newBeats, endMs = endMs))
        }
    }

    override fun exitLoop(deck: DeckId) {
        updateDeck(deck) { it.copy(loop = BeatLoopState()) }
    }

    override fun setEq(deck: DeckId, band: EqBand, value: Float) {
        val v = value.coerceIn(0f, DjIsolatorProcessor.MAX_GAIN)
        updateDeck(deck) {
            when (band) {
                EqBand.LOW -> it.copy(eqLow = v)
                EqBand.MID -> it.copy(eqMid = v)
                EqBand.HIGH -> it.copy(eqHigh = v)
            }
        }
        applyMixerState(ManualDjBus._state.value)
    }

    override fun toggleKill(deck: DeckId, band: EqBand) {
        updateDeck(deck) {
            when (band) {
                EqBand.LOW -> it.copy(killLow = !it.killLow)
                EqBand.MID -> it.copy(killMid = !it.killMid)
                EqBand.HIGH -> it.copy(killHigh = !it.killHigh)
            }
        }
        applyMixerState(ManualDjBus._state.value)
    }

    override fun setFilter(deck: DeckId, pos: Float) {
        val p = pos.coerceIn(-1f, 1f)
        updateDeck(deck) { it.copy(filterPos = p) }
        applyMixerState(ManualDjBus._state.value)
    }

    override fun setEcho(deck: DeckId, wet: Float, beats: Double) {
        val w = wet.coerceIn(0f, 0.75f)
        val b = beats.coerceIn(0.25, 1.0)
        updateDeck(deck) { it.copy(echoWet = w, echoBeats = b) }
        applyMixerState(ManualDjBus._state.value)
    }

    override fun setTrimGain(deck: DeckId, gain: Float) {
        val g = gain.coerceIn(0f, DjIsolatorProcessor.MAX_GAIN)
        updateDeck(deck) { it.copy(trimGain = g) }
        applyMixerState(ManualDjBus._state.value)
    }

    override fun setChannelFader(deck: DeckId, level: Float) {
        val l = level.coerceIn(0f, 1f)
        updateDeck(deck) { it.copy(channelFader = l) }
        applyMixerState(ManualDjBus._state.value)
    }

    override fun setCrossfader(pos: Float) {
        autoBlendJob?.cancel()
        autoBlendJob = null
        val x = pos.coerceIn(-1f, 1f)
        updateState { it.copy(crossfader = x, autoBlendActive = false, autoBlendProgress = 0f) }
        applyMixerState(ManualDjBus._state.value)
    }

    override fun setCrossfaderCurve(curve: CrossfaderCurve) {
        updateState { it.copy(crossfaderCurve = curve) }
        applyMixerState(ManualDjBus._state.value)
    }

    override fun triggerAutoBlend(bars: Int) {
        val st = ManualDjBus._state.value
        val validBars = bars.coerceIn(1, 32)
        val targetDeck = if (st.crossfader < 0f) DeckId.B else DeckId.A
        val sourceDeck = if (targetDeck == DeckId.B) DeckId.A else DeckId.B
        val targetState = if (targetDeck == DeckId.B) st.deckB else st.deckA
        val sourceState = if (sourceDeck == DeckId.B) st.deckB else st.deckA

        if (targetState.track == null) {
            updateState { it.copy(statusNote = "Load a track onto Deck ${targetDeck.name} to blend") }
            return
        }

        autoBlendJob?.cancel()
        // If destination deck is paused and both tempi sit close, lock BPM + start destination smoothly.
        if (!targetState.isPlaying) {
            if (targetState.analyzedBpm > 0.0 && sourceState.effectiveBpm > 0.0) {
                val aligned = HarmonicWheel.alignedBpm(sourceState.effectiveBpm, targetState.analyzedBpm)
                val delta = abs(sourceState.effectiveBpm - aligned) / max(1.0, aligned)
                if (delta <= 0.16) {
                    syncDeckToMaster(targetDeck, alignPhase = true)
                }
            }
            if (targetState.channelFader < 0.1f) {
                setChannelFader(targetDeck, 1f)
            }
            play(targetDeck)
        }

        val masterState = if (st.masterDeck == DeckId.A) st.deckA else st.deckB
        val masterBpm = masterState.effectiveBpm.takeIf { it in 40.0..220.0 }
            ?: sourceState.effectiveBpm.takeIf { it in 40.0..220.0 }
            ?: 120.0
        val durationMs = ((validBars * 4.0 * 60.0 / masterBpm) * 1000.0).roundToLong().coerceIn(2_000L, 45_000L)
        val startXf = ManualDjBus._state.value.crossfader
        val endXf = if (targetDeck == DeckId.B) 1f else -1f

        autoBlendJob = scope.launch {
            val started = SystemClock.elapsedRealtime()
            updateState {
                it.copy(
                    autoBlendActive = true,
                    autoBlendProgress = 0f,
                    autoBlendBars = validBars,
                    autoBlendTargetDeck = targetDeck,
                    statusNote = null,
                )
            }
            while (isActive) {
                val elapsed = SystemClock.elapsedRealtime() - started
                val p = (elapsed.toFloat() / durationMs).coerceIn(0f, 1f)
                // Smooth S-curve crossfader glide
                val eased = p * p * (3f - 2f * p)
                val xf = startXf + (endXf - startXf) * eased
                updateState {
                    it.copy(
                        crossfader = xf,
                        autoBlendActive = p < 1f,
                        autoBlendProgress = p,
                    )
                }
                applyMixerState(ManualDjBus._state.value)
                if (p >= 1f) {
                    // Promote destination as new master deck on completion.
                    updateState {
                        enrichComparison(it.copy(masterDeck = targetDeck, autoBlendActive = false, autoBlendProgress = 1f))
                    }
                    break
                }
                delay(16L)
            }
        }
    }

    override fun cancelAutoBlend() {
        autoBlendJob?.cancel()
        autoBlendJob = null
        updateState { it.copy(autoBlendActive = false, autoBlendProgress = 0f) }
    }

    private fun startTicker() {
        tickJob?.cancel()
        tickJob = scope.launch {
            while (isActive) {
                delay(TICK_MS)
                val st = ManualDjBus._state.value
                if (!st.active) break

                val peerA = leftPeer ?: continue
                val peerB = rightPeer ?: continue

                // 1. Sample-accurate beat-loop enforcement on both decks.
                checkLoopWrap(DeckId.A, peerA, st.deckA)
                checkLoopWrap(DeckId.B, peerB, st.deckB)

                // 2. Smooth ballistic VU meter readout + C++ DSP analysis hydration + clock drift check.
                val nextA = pollDeckTelemetry(DeckId.A, peerA, st.deckA)
                val nextB = pollDeckTelemetry(DeckId.B, peerB, st.deckB)

                if (nextA !== st.deckA || nextB !== st.deckB) {
                    updateState { current ->
                        enrichComparison(current.copy(deckA = nextA, deckB = nextB))
                    }
                }
            }
        }
    }

    private fun checkLoopWrap(deck: DeckId, peer: DjPeerHandle, st: DeckState) {
        if (!st.loop.active || !st.isPlaying || st.loop.endMs <= st.loop.startMs) return
        val nowMs = peer.player.currentPosition
        if (nowMs >= st.loop.endMs - LOOP_WRAP_GUARD_MS) {
            val uptime = SystemClock.elapsedRealtime()
            val last = lastLoopJumpUptime[deck] ?: 0L
            if (uptime - last >= LOOP_DEBOUNCE_MS) {
                lastLoopJumpUptime[deck] = uptime
                peer.player.seekTo(st.loop.startMs)
                updateDeck(deck) {
                    it.copy(clock = DeckClock(st.loop.startMs, System.nanoTime(), effectiveSpeedOf(deck, it), true))
                }
            }
        }
    }

    private fun pollDeckTelemetry(deck: DeckId, peer: DjPeerHandle, cur: DeckState): DeckState {
        var updated = cur
        val trackId = cur.track?.id?.value

        // Ballistic VU smoothing (fast attack, smooth decay).
        val rawPeak = if (cur.isPlaying) peer.isolator.meterPeak.coerceIn(0f, 1.4f) else 0f
        val rawRms = if (cur.isPlaying) peer.isolator.meterRms.coerceIn(0f, 1.2f) else 0f
        val prevPeak = smoothMeterPeak[deck] ?: 0f
        val prevRms = smoothMeterRms[deck] ?: 0f
        val nextPeak = if (rawPeak >= prevPeak) rawPeak else (prevPeak * 0.78f).let { if (it < 0.008f) 0f else it }
        val nextRms = if (rawRms >= prevRms) rawRms else (prevRms * 0.78f).let { if (it < 0.008f) 0f else it }
        smoothMeterPeak[deck] = nextPeak
        smoothMeterRms[deck] = nextRms

        val meterChanged = abs(nextPeak - cur.meterPeak) > 0.01f || abs(nextRms - cur.meterRms) > 0.01f
        if (meterChanged) {
            updated = updated.copy(meterPeak = nextPeak, meterRms = nextRms)
        }

        // Periodic ExoPlayer position anchor synchronization (guards against clock drift).
        if (cur.track != null && cur.isPlaying && deck !in scrubTargetMs) {
            val realMs = peer.player.currentPosition.coerceAtLeast(0L)
            val predictedMs = cur.clock.positionAt(System.nanoTime(), cur.durationMs)
            if (abs(realMs - predictedMs) > CLOCK_DRIFT_RESYNC_MS) {
                updated = updated.copy(
                    clock = DeckClock(realMs, System.nanoTime(), effectiveSpeedOf(deck, updated), true),
                )
            }
        }

        // Hydrate duration once container loads.
        val playerDur = peer.player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
        if (playerDur != null && playerDur != updated.durationMs) {
            updated = updated.copy(durationMs = playerDur)
        }

        // Hydrate C++ DSP BPM / key / beatgrid once TrackAnalyzer completes (and re-ask while streaming download settles).
        if (trackId != null && (updated.analyzedBpm <= 0.0 || updated.beatGrid.isEmpty() || updated.isAnalysing)) {
            val analysis = readAnalysis(trackId)
            if (analysis.isUsable) {
                val cueUpdate = if (
                    ManualDjBus._state.value.autoCue &&
                    deck !in userTouchedSeek &&
                    !updated.isPlaying &&
                    updated.cuePointMs == 0L &&
                    updated.clock.anchorPositionMs == 0L
                ) {
                    val autoCueMs = preferredAutoCueMs(analysis, updated.durationMs)
                    if (autoCueMs > 0L) {
                        peer.player.seekTo(autoCueMs)
                        autoCueMs
                    } else 0L
                } else {
                    updated.cuePointMs
                }

                updated = updated.withAnalysis(analysis).copy(
                    cuePointMs = cueUpdate,
                    clock = if (cueUpdate != updated.cuePointMs) {
                        DeckClock(cueUpdate, System.nanoTime(), effectiveSpeedOf(deck, updated), false)
                    } else {
                        updated.clock
                    },
                )
            } else if (analysis.status == TrackAnalysis.STATUS_READY) {
                updated = updated.copy(isAnalysing = false)
            } else if (updated.isAnalysing) {
                val now = SystemClock.elapsedRealtime()
                val lastAsk = lastAnalysisAskUptime[deck] ?: 0L
                if (now - lastAsk >= ANALYSIS_RETRY_MS) {
                    lastAnalysisAskUptime[deck] = now
                    val durSec = if (updated.durationMs > 0L) updated.durationMs / 1000.0 else 180.0
                    requestPriorityAnalysis(trackId, durSec)
                }
            }
        }

        return updated
    }

    private fun prepareAnalysisAndWaveform(deck: DeckId, item: MediaItem, track: Track, durMs: Long) {
        onWarmTrack(item, true)
        val durSec = if (durMs > 0L) durMs / 1000.0 else 180.0
        lastAnalysisAskUptime[deck] = SystemClock.elapsedRealtime()
        requestPriorityAnalysis(track.id.value, durSec)

        if (waveformCache.containsKey(track.id.value)) return
        waveformJobs[deck]?.cancel()
        waveformJobs[deck] = scope.launch {
            val bins = (durSec * BINS_PER_SECOND).roundToInt().coerceIn(MIN_WAVEFORM_BINS, MAX_WAVEFORM_BINS)
            // Retry cleanly while streaming copies finish downloading into Automix's audio cache.
            for (attempt in 0 until MAX_WAVEFORM_ATTEMPTS) {
                if (!ManualDjBus.isEngaged || deckState(deck).track?.id != track.id) return@launch
                val targetDur = deckState(deck).durationMs.takeIf { it > 0L }?.div(1000.0) ?: durSec
                val bands = withContext(Dispatchers.IO) {
                    runCatching { decodeWaveform(track.id.value, targetDur, bins) }.getOrNull()
                }
                if (bands != null && bands.low.isNotEmpty()) {
                    waveformCache[track.id.value] = bands
                    if (deckState(deck).track?.id == track.id) {
                        updateDeck(deck) { it.copy(waveform = bands) }
                    }
                    return@launch
                }
                delay(WAVEFORM_RETRY_DELAY_MS)
            }
        }
    }

    private fun syncDeckToMaster(deck: DeckId, alignPhase: Boolean = false) {
        val st = ManualDjBus._state.value
        val otherDeck = if (deck == DeckId.A) DeckId.B else DeckId.A
        val targetMaster = if (otherDeck == DeckId.A) st.deckA else st.deckB
        val slave = if (deck == DeckId.A) st.deckA else st.deckB
        if (targetMaster.effectiveBpm <= 0.0 || slave.analyzedBpm <= 0.0) return

        val syncedPitch = DjMath.syncedPitchPercent(targetMaster.effectiveBpm, slave.analyzedBpm)
        updateDeck(deck) { it.copy(pitchPercent = syncedPitch, syncEnabled = true) }
        applySpeedToPeer(deck)
        if (alignPhase) {
            beatAlignPhase(deck)
        }
        updateState { enrichComparison(it) }
    }

    private fun applySpeedToPeer(deck: DeckId) {
        val peer = peerFor(deck) ?: return
        val st = deckState(deck)
        val totalSpeed = (1f + (st.pitchPercent + (nudgePercent[deck] ?: 0f)) / 100f)
            .coerceIn(DjMath.MIN_PITCH_SPEED - 0.08f, DjMath.MAX_PITCH_SPEED + 0.08f)
        peer.player.playbackParameters = PlaybackParameters(totalSpeed)
        val pos = peer.player.currentPosition.coerceAtLeast(0L)
        updateDeck(deck) {
            it.copy(clock = DeckClock(pos, System.nanoTime(), totalSpeed, it.isPlaying))
        }
    }

    private fun applyMixerState(st: ManualDjState) {
        val peerA = leftPeer ?: return
        val peerB = rightPeer ?: return

        val (volA, volB, sinkTrim) = DjMath.mixVolumes(
            st.deckA.channelFader,
            st.deckB.channelFader,
            st.crossfader,
            st.crossfaderCurve,
            st.headroomTrim,
        )

        peerA.player.volume = volA
        peerB.player.volume = volB
        peerA.filter.setBlendTrim(sinkTrim)
        peerB.filter.setBlendTrim(sinkTrim)

        applyChannelDsp(peerA, st.deckA)
        applyChannelDsp(peerB, st.deckB)

        // Drive Now Playing particle artwork blend when two tracks mix live.
        val idA = st.deckA.track?.id?.value
        val idB = st.deckB.track?.id?.value
        if (idA != null && idB != null && volA > 0.05f && volB > 0.05f) {
            val blendFrac = ((st.crossfader + 1f) * 0.5f).coerceIn(0f, 1f)
            AutomixState.publish(Blend(idA, idB, blendFrac, System.nanoTime(), 0f))
        } else {
            AutomixState.publish(null)
        }
    }

    private fun applyChannelDsp(peer: DjPeerHandle, d: DeckState) {
        peer.isolator.update(
            low = if (d.killLow) 0f else d.eqLow,
            mid = if (d.killMid) 0f else d.eqMid,
            high = if (d.killHigh) 0f else d.eqHigh,
            trim = d.trimGain,
        )
        val (lpf, hpf) = DjMath.filterCutoffsFor(d.filterPos)
        peer.filter.setCutoffs(lpf, hpf)
        if (d.echoWet <= 0.01f) {
            peer.filter.parkEcho()
        } else {
            peer.filter.setEcho(
                delaySeconds = DjMath.echoDelaySeconds(d.effectiveBpm, d.echoBeats),
                send = d.echoWet,
                dry = 1f,
            )
        }
    }

    private fun enrichComparison(st: ManualDjState): ManualDjState {
        val a = st.deckA
        val b = st.deckB
        val rel = if (a.key.isNotBlank() && b.key.isNotBlank()) HarmonicWheel.harmonicRelation(a.key, b.key) else ""
        val score = if (a.key.isNotBlank() && b.key.isNotBlank()) HarmonicWheel.compatibility(a.key, b.key) else 0.5
        val deltaBpm = if (a.effectiveBpm > 0.0 && b.effectiveBpm > 0.0) {
            val alignedB = HarmonicWheel.alignedBpm(a.effectiveBpm, b.effectiveBpm)
            alignedB - a.effectiveBpm
        } else 0.0

        val now = System.nanoTime()
        val master = if (st.masterDeck == DeckId.A) a else b
        val slave = if (st.masterDeck == DeckId.A) b else a
        val phaseErr = if (master.analyzedBpm > 0.0 && slave.analyzedBpm > 0.0) {
            DjMath.phaseOffsetBeats(
                masterBpm = master.analyzedBpm,
                masterFirstBeatSec = master.firstBeatSec,
                masterPosSec = master.clock.positionAt(now, master.durationMs) / 1000.0,
                slaveBpm = slave.analyzedBpm,
                slaveFirstBeatSec = slave.firstBeatSec,
                slavePosSec = slave.clock.positionAt(now, slave.durationMs) / 1000.0,
            )
        } else 0.0

        return st.copy(
            harmonicRelation = rel,
            harmonicScore = score,
            beatDeltaBpm = deltaBpm,
            phaseErrorBeats = phaseErr,
        )
    }

    private fun attachPlayerListener(deck: DeckId, peer: DjPeerHandle) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (!ManualDjBus.isEngaged) return
                val dur = peer.player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
                val ready = playbackState == Player.STATE_READY
                val ended = playbackState == Player.STATE_ENDED
                val playing = peer.player.playWhenReady && !ended
                val pos = peer.player.currentPosition.coerceAtLeast(0L)
                updateDeck(deck) {
                    it.copy(
                        isLoading = playbackState == Player.STATE_BUFFERING,
                        isReady = ready,
                        isPlaying = playing,
                        durationMs = dur ?: it.durationMs,
                        clock = DeckClock(pos, System.nanoTime(), effectiveSpeedOf(deck, it), playing),
                    )
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!ManualDjBus.isEngaged) return
                if (deck in scrubWasPlaying) return
                val playing = playWhenReady && peer.player.playbackState != Player.STATE_ENDED
                val pos = peer.player.currentPosition.coerceAtLeast(0L)
                updateDeck(deck) {
                    it.copy(
                        isPlaying = playing,
                        clock = DeckClock(pos, System.nanoTime(), effectiveSpeedOf(deck, it), playing),
                    )
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (!ManualDjBus.isEngaged) return
                Log.w(TAG, "Deck ${deck.name} playback error: ${error.errorCodeName}", error)
                updateDeck(deck) {
                    it.copy(
                        isLoading = false,
                        isPlaying = false,
                        errorMessage = error.cause?.message?.take(60) ?: "Couldn't load track on Deck ${deck.name}",
                    )
                }
            }
        }
        peer.player.addListener(listener)
        if (deck == DeckId.A) leftListener = listener else rightListener = listener
    }

    private fun detachPlayerListeners() {
        leftListener?.let { leftPeer?.player?.removeListener(it) }
        rightListener?.let { rightPeer?.player?.removeListener(it) }
        leftListener = null
        rightListener = null
    }

    private fun snapshotQueueTail(player: ExoPlayer): List<MediaItem> {
        val cur = player.currentMediaItemIndex
        if (cur == C.INDEX_UNSET || player.mediaItemCount <= cur + 1) return emptyList()
        return (cur + 1 until player.mediaItemCount).map { player.getMediaItemAt(it) }
    }

    private fun preferredAutoCueMs(analysis: TrackAnalysis, durationMs: Long): Long {
        val sec = when {
            analysis.audibleStartTime != null && analysis.audibleStartTime!! > 0.1 -> analysis.audibleStartTime!!
            analysis.firstBeat > 0.0 -> analysis.firstBeat
            analysis.downbeats.isNotEmpty() -> analysis.downbeats.first()
            else -> 0.0
        }
        val maxMs = if (durationMs > 2_000L) durationMs - 2_000L else durationMs
        return (sec * 1000.0).roundToLong().coerceIn(0L, max(0L, maxMs))
    }

    private fun resolveDurationMs(player: ExoPlayer, track: Track?): Long =
        player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
            ?: track?.durationMs?.takeIf { it > 0L }
            ?: 0L

    private fun effectiveSpeedOf(deck: DeckId, st: DeckState): Float =
        (1f + (st.pitchPercent + (nudgePercent[deck] ?: 0f)) / 100f)
            .coerceIn(DjMath.MIN_PITCH_SPEED - 0.08f, DjMath.MAX_PITCH_SPEED + 0.08f)

    private fun peerFor(deck: DeckId): DjPeerHandle? = if (deck == DeckId.A) leftPeer else rightPeer

    private fun deckState(deck: DeckId): DeckState =
        if (deck == DeckId.A) ManualDjBus._state.value.deckA else ManualDjBus._state.value.deckB

    private fun updateDeck(deck: DeckId, transform: (DeckState) -> DeckState) {
        updateState { st ->
            if (deck == DeckId.A) st.copy(deckA = transform(st.deckA)) else st.copy(deckB = transform(st.deckB))
        }
    }

    private fun DeckState.withAnalysis(analysis: TrackAnalysis): DeckState {
        if (!analysis.isUsable) {
            return if (analysis.status == TrackAnalysis.STATUS_READY) copy(isAnalysing = false) else this
        }
        val beats = analysis.tailBeats?.beats?.ifEmpty { null }
            ?: analysis.headBeats?.beats.orEmpty()
        return copy(
            analyzedBpm = analysis.bpm,
            beatConfidence = analysis.beatConfidence,
            key = analysis.key,
            camelot = HarmonicWheel.toCamelot(analysis.key),
            beatGrid = beats,
            downbeats = analysis.downbeats,
            phrases = analysis.phraseBoundaries,
            firstBeatSec = analysis.firstBeat,
            isAnalysing = false,
        )
    }

    private fun updateState(transform: (ManualDjState) -> ManualDjState) {
        ManualDjBus._state.value = transform(ManualDjBus._state.value)
    }

    companion object {
        private const val TAG = "AetherManualDj"
        private const val TICK_MS = 40L
        private const val ANALYSIS_RETRY_MS = 650L
        private const val MAX_WAVEFORM_ATTEMPTS = 12
        private const val WAVEFORM_RETRY_DELAY_MS = 1_000L
        private const val LOOP_WRAP_GUARD_MS = 18L
        private const val LOOP_DEBOUNCE_MS = 90L
        private const val CLOCK_DRIFT_RESYNC_MS = 70L
        private const val SCRUB_SEEK_INTERVAL_MS = 32L
        private const val CUE_MATCH_TOLERANCE_MS = 120L
        private const val BINS_PER_SECOND = 28.0
        private const val MIN_WAVEFORM_BINS = 512
        private const val MAX_WAVEFORM_BINS = 5_600
        private const val MAX_WAVEFORM_CACHE = 8
    }
}
