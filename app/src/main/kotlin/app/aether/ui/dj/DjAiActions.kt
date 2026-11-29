package app.aether.ui.dj

import app.aether.core.model.Track
import app.aether.player.dj.*
import org.json.JSONArray
import org.json.JSONObject

/** Validate the complete batch before dispatching any model-controlled values to the audio engine. */
internal fun prepareDjActions(actions: JSONArray, dj: DjControls, tracks: List<Track>, automix: (Boolean) -> Unit): List<() -> Unit> {
    require(actions.length() <= 16) { "Too many AI actions." }
    return (0 until actions.length()).map { index ->
        val a = actions.getJSONObject(index)
        val op = a.getString("op")
        fun number(key: String = "value", min: Double, max: Double): Double = a.getDouble(key).also {
            require(it.isFinite() && it in min..max) { "Invalid $key for $op" }
        }
        fun value(min: Double, max: Double) = number(min = min, max = max).toFloat()
        fun deck() = DeckId.valueOf(a.getString("deck"))
        fun band() = EqBand.valueOf(a.getString("band"))
        fun slot() = number("slot", 0.0, 3.0).also { require(it % 1.0 == 0.0) }.toInt()
        val run: () -> Unit = when (op) {
            "automix" -> { val on = a.getBoolean("enabled"); { automix(on) } }
            "crossfader" -> { val v = value(-1.0, 1.0); { dj.setCrossfader(v) } }
            "curve" -> { val v = CrossfaderCurve.valueOf(a.getString("value")); { dj.setCrossfaderCurve(v) } }
            "blend" -> { val v = a.getInt("value"); require(v in DjMath.BLEND_BAR_OPTIONS); {
                val s = dj.state.value
                val target = if (s.crossfader < 0) s.deckB else s.deckA
                check(target.isReady && !target.isLoading) { "Incoming deck is not ready." }
                dj.triggerAutoBlend(v)
            } }
            "cancel_blend" -> ({ dj.cancelAutoBlend() })
            else -> {
                val d = deck()
                when (op) {
                    "load" -> { val i = number("track", 0.0, (tracks.size - 1).toDouble()); require(i % 1.0 == 0.0); val t = tracks[i.toInt()]; { dj.loadTrack(d, t) } }
                    "play" -> ({ val s = dj.state.value.let { if (d == DeckId.A) it.deckA else it.deckB }; check(s.isReady && !s.isLoading) { "Deck $d is not ready." }; dj.play(d) })
                    "pause" -> ({ dj.pause(d) })
                    "master" -> ({ dj.setMaster(d) })
                    "seek" -> { val v = number(min = 0.0, max = 86400000.0).toLong(); { dj.seekTo(d, v) } }
                    "cue" -> { val v = a.getBoolean("pressed"); { dj.setCueAction(d, v) } }
                    "jump" -> { val v = number(min = -64.0, max = 64.0); { dj.beatJump(d, v) } }
                    "jog" -> { val v = number(min = -10000.0, max = 10000.0).toLong(); { dj.scrubStart(d); try { dj.scrubDelta(d, v) } finally { dj.scrubEnd(d) } } }
                    "pitch" -> { val v = value(-16.0, 16.0); { dj.setPitchPercent(d, v) } }
                    "reset_pitch" -> ({ dj.resetPitch(d) })
                    "sync" -> { val on = a.getBoolean("enabled"); { val s = dj.state.value.let { if (d == DeckId.A) it.deckA else it.deckB }; if (s.syncEnabled != on) dj.toggleSync(d) } }
                    "align" -> ({ dj.beatAlignPhase(d) })
                    "hotcue" -> { val v = slot(); { dj.triggerHotCue(d, v) } }
                    "clear_hotcue" -> { val v = slot(); { dj.clearHotCue(d, v) } }
                    "loop" -> { val v = a.getDouble("value"); require(v in DjMath.LOOP_BEAT_OPTIONS); { dj.toggleLoop(d, v) } }
                    "scale_loop" -> { val v = a.getDouble("value"); require(v == 0.5 || v == 2.0); { dj.scaleLoop(d, v) } }
                    "exit_loop" -> ({ dj.exitLoop(d) })
                    "eq" -> { val b = band(); val v = value(0.0, 2.0); { dj.setEq(d, b, v) } }
                    "kill" -> { val b = band(); val on = a.getBoolean("enabled"); {
                        val s = dj.state.value.let { if (d == DeckId.A) it.deckA else it.deckB }
                        val killed = when (b) { EqBand.LOW -> s.killLow; EqBand.MID -> s.killMid; EqBand.HIGH -> s.killHigh }
                        if (killed != on) dj.toggleKill(d, b)
                    } }
                    "filter" -> { val v = value(-1.0, 1.0); { dj.setFilter(d, v) } }
                    "echo" -> { val v = value(0.0, 0.75); val b = number("beats", 0.25, 1.0); { dj.setEcho(d, v, b) } }
                    "trim" -> { val v = value(0.0, 2.0); { dj.setTrimGain(d, v) } }
                    "fader" -> { val v = value(0.0, 1.0); { dj.setChannelFader(d, v) } }
                    else -> error("Unsupported AI action: $op")
                }
            }
        }
        run
    }
}

internal fun deckContext(d: DeckState): JSONObject = JSONObject()
    .put("track", d.track?.title).put("ready", d.isReady).put("loading", d.isLoading)
    .put("playing", d.isPlaying).put("positionMs", d.clock.positionAt(System.nanoTime(), d.durationMs))
    .put("durationMs", d.durationMs).put("bpm", d.effectiveBpm).put("key", d.camelot)
    .put("pitch", d.pitchPercent).put("sync", d.syncEnabled).put("loop", d.loop.active)
    .put("loopBeats", d.loop.beats).put("eq", JSONArray(listOf(d.eqLow, d.eqMid, d.eqHigh)))
    .put("kills", JSONArray(listOf(d.killLow, d.killMid, d.killHigh)))
    .put("filter", d.filterPos).put("echo", d.echoWet).put("echoBeats", d.echoBeats)
    .put("trim", d.trimGain).put("fader", d.channelFader).put("cueMs", d.cuePointMs)
    .put("cuePreviewing", d.isCuePreviewing)
    .put("hotcues", JSONObject(d.hotCues.mapKeys { it.key.toString() }.mapValues { it.value.positionMs }))

/** Ignore advancing clocks/meters, but discard replies after manual mixer changes. */
internal fun deckControlSnapshot(d: DeckState): String = deckContext(d).apply {
    remove("positionMs")
    remove("ready")
    remove("loading")
    remove("bpm")
    remove("key")
}.toString()

internal fun deckSeekChanged(before: DeckState, after: DeckState): Boolean {
    val now = System.nanoTime()
    return kotlin.math.abs(before.clock.positionAt(now, before.durationMs) - after.clock.positionAt(now, after.durationMs)) > 1000L
}
