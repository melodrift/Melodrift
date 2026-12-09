// After PODIUM's AudioMeter (player/service, D-82, GPL-3.0): only its loudness of the whole signal,
// which is what lines a carried copy up with its song (SoundAlignment, D-96).
package app.aether.player

import app.aether.player.automix.AudioBlock
import app.aether.player.automix.FloatAudioProcessor
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.sqrt

/**
 * Process-local bridge allowing UI render loops to subscribe to and poll real-time audio spectrum
 * readings from the active playback engine without IPC allocations.
 */
internal object LiveAudioMeter {
    @Volatile var listenFn: (() -> AutoCloseable)? = null
    @Volatile var readAtFn: ((Long, FloatArray) -> Boolean)? = null
}

/**
 * How loud the music is, 10 ms at a time, stamped with where in the song each 10 ms is: the last step
 * of the sound path, which changes nothing and measures only while something [listen]s, which is only
 * while two copies of a song are being lined up.
 *
 * - Mixed to mono and measured as RMS over 10 ms blocks.
 * - Each block is stamped with its place in the song: the sink says where each stream starts
 *   ([onStreamStart], what Media3 hands its own processors as `positionOffsetUs`), and the blocks count
 *   on from there, so a reader asks by song position ([levelAt]) and the reading lines up with the sound.
 * - A flush (a seek, a new stream) starts the record afresh.
 * - Written on the playback thread, read on the main thread, without locks: blocks are published by the
 *   volatile counter, and a reading from before a flush is refused by its generation.
 */
internal class AudioMeter : FloatAudioProcessor {
    private val starts = LongArray(CAPACITY)
    private val levels = FloatArray(CAPACITY)
    private val bassLevels = FloatArray(CAPACITY)
    private val highLevels = FloatArray(CAPACITY)
    @Volatile private var written = 0L
    @Volatile private var generation = 0
    @Volatile private var blockUs = BLOCK_MS * 1000L
    private val listeners = AtomicInteger(0)

    private var sampleRate = 0
    private var channels = 0
    private var blockFrames = 0
    private var offsetUs = 0L
    private var frames = 0L
    private var inBlock = 0
    private var sum = 0.0
    private var bassSum = 0.0
    private var highSum = 0.0
    private var lpBass = 0f
    private var lpMid = 0f
    private var bassAlpha = 0.02f
    private var highAlpha = 0.25f

    /** Measures for as long as this is open. */
    fun listen(): AutoCloseable {
        listeners.incrementAndGet()
        var open = true
        return AutoCloseable {
            if (open) {
                open = false
                listeners.decrementAndGet()
            }
        }
    }

    override fun configure(sampleRate: Int, channelCount: Int) {
        forget()
        this.sampleRate = sampleRate
        channels = channelCount
        val safeRate = sampleRate.coerceAtLeast(8_000)
        blockFrames = (sampleRate * BLOCK_MS / 1000).coerceAtLeast(1)
        blockUs = blockFrames * 1_000_000L / sampleRate.coerceAtLeast(1)
        bassAlpha = (2.0 * PI * 150.0 / safeRate).toFloat().coerceIn(0.002f, 0.45f)
        highAlpha = (2.0 * PI * 2200.0 / safeRate).toFloat().coerceIn(0.02f, 0.72f)
    }

    /** The stream starts afresh at [positionOffsetUs] in the song: a seek, or a new song. */
    fun onStreamStart(positionOffsetUs: Long) {
        forget()
        offsetUs = positionOffsetUs
    }

    override fun process(block: AudioBlock) {
        val count = block.frameCount
        if (count == 0 || channels <= 0 || sampleRate <= 0) return
        if (listeners.get() > 0) {
            measure(block)
        } else {
            // Nobody listening: only the song position counts on, so listening can start mid-stream.
            frames += count
            inBlock = 0
            sum = 0.0
        }
    }

    private fun measure(block: AudioBlock) {
        val samples = block.samples
        val count = block.channelCount
        val invCount = 1f / count.toFloat()
        var i = 0
        for (frame in 0 until block.frameCount) {
            var mono = 0f
            for (ch in 0 until count) mono += samples[i++]
            mono *= invCount
            lpBass += bassAlpha * (mono - lpBass)
            lpMid += highAlpha * (mono - lpMid)
            val high = mono - lpMid
            sum += (mono * mono).toDouble()
            bassSum += (lpBass * lpBass).toDouble()
            highSum += (high * high).toDouble()
            frames++
            if (++inBlock == blockFrames) {
                val denom = blockFrames.toDouble()
                publish(
                    startUs = offsetUs + (frames - blockFrames) * 1_000_000L / sampleRate,
                    level = sqrt(sum / denom).toFloat(),
                    bass = sqrt(bassSum / denom).toFloat(),
                    high = sqrt(highSum / denom).toFloat(),
                )
                inBlock = 0
                sum = 0.0
                bassSum = 0.0
                highSum = 0.0
            }
        }
    }

    private fun publish(startUs: Long, level: Float, bass: Float, high: Float) {
        val n = written
        val i = (n % CAPACITY).toInt()
        starts[i] = startUs
        levels[i] = level
        bassLevels[i] = bass
        highLevels[i] = high
        written = n + 1
    }

    override fun flush() = forget()

    override fun reset() {
        forget()
        sampleRate = 0
        channels = 0
    }

    private fun forget() {
        generation++
        written = 0
        offsetUs = 0
        frames = 0
        inBlock = 0
        sum = 0.0
        bassSum = 0.0
        highSum = 0.0
        lpBass = 0f
        lpMid = 0f
    }

    /** The ring slot of the block covering [positionMs], or -1. */
    private fun slotAt(positionMs: Long): Int {
        val n = written
        if (n == 0L) return -1
        val us = positionMs * 1000
        var lo = maxOf(0L, n - CAPACITY + 1)
        var hi = n - 1
        if (us < starts[(lo % CAPACITY).toInt()] || us >= starts[(hi % CAPACITY).toInt()] + blockUs) return -1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (starts[(mid % CAPACITY).toInt()] <= us) lo = mid else hi = mid - 1
        }
        return (lo % CAPACITY).toInt()
    }

    /** The loudness at [positionMs] in the song, or -1 when it hasn't been measured (or is gone). */
    fun levelAt(positionMs: Long): Float {
        val gen = generation
        val i = slotAt(positionMs)
        if (i < 0) return -1f
        val level = levels[i]
        return if (generation == gen) level else -1f
    }

    /**
     * Copies `(rms, bass, high)` loudness at [positionMs] into [out] (`size >= 3`) without
     * allocations, bridging brief decode boundaries cleanly. Returns false when unmeasured.
     */
    fun spectrumAt(positionMs: Long, out: FloatArray): Boolean {
        if (out.size < 3) return false
        val gen = generation
        var i = slotAt(positionMs)
        if (i < 0) {
            val n = written
            if (n <= 0L) return false
            val us = positionMs * 1000L
            val loIdx = (maxOf(0L, n - CAPACITY + 1) % CAPACITY).toInt()
            val hiIdx = ((n - 1) % CAPACITY).toInt()
            val firstStart = starts[loIdx]
            val lastStart = starts[hiIdx]
            i = when {
                us in lastStart..(lastStart + blockUs + SPECTRUM_SLACK_US) -> hiIdx
                us in (firstStart - SPECTRUM_SLACK_US)..firstStart -> loIdx
                else -> return false
            }
        }
        val rms = levels[i]
        val bass = bassLevels[i]
        val high = highLevels[i]
        if (generation != gen) return false
        out[0] = rms
        out[1] = bass
        out[2] = high
        return true
    }

    companion object {
        const val BLOCK_MS = 10
        private const val SPECTRUM_SLACK_US = 120_000L

        /** Five seconds of blocks: far more than the player ever decodes ahead. */
        const val CAPACITY = 512
    }
}
