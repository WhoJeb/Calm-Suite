package app.calm.maps.service.speech

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import app.calm.maps.core.speech.ClauseCache
import app.calm.maps.core.speech.SpeechText
import app.calm.maps.core.speech.VoicePack
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Calm voice (ADR 0010): a Piper voice run by sherpa-onnx on the phone's CPU, played through a streaming float
 * [AudioTrack] with the navigation-guidance [attributes].
 *
 * Two threads, never the main one: **synth** loads the model and makes each line clause by clause (`:core`
 * [SpeechText.clauses]), checking [ClauseCache] first; **play** writes the clauses to the track as they come, so a
 * line's first clause plays while the rest is made. [prepare] makes a line into the cache when synth is idle.
 *
 * [busy] is told true just before native work (loading, making a clause) and false after: [app.calm.maps.service.VoiceGuide]
 * keeps a marker file meanwhile, so a native crash (an MTE fault can't be caught) is noticed on the next start.
 */
class NeuralSpeechEngine(
    private val dir: File,
    private val pack: VoicePack,
    private val attributes: AudioAttributes,
    private val listener: SpeechEngine.Listener,
    private val busy: (Boolean) -> Unit,
) : SpeechEngine {
    private val synth = Executors.newSingleThreadExecutor { r -> Thread(r, "calm-voice-synth") }
    private val chunks = LinkedBlockingQueue<Chunk>()
    private val generation = AtomicInteger()
    private val waiting = AtomicInteger()
    private val inFlight = LinkedHashSet<String>()
    private val cache = ClauseCache(maxEntries = CACHE_ENTRIES, maxSamples = CACHE_SAMPLES)
    @Volatile private var tts: OfflineTts? = null
    @Volatile private var track: AudioTrack? = null
    @Volatile private var sampleRate = 22_050
    @Volatile private var closed = false
    private var player: Thread? = null
    private var lastPrepared: String? = null

    /** One clause to play, of line [id]; [last] ends the line. Made under [generation] [gen]. */
    private class Chunk(val gen: Int, val id: String, val audio: FloatArray, val first: Boolean, val last: Boolean)

    init {
        synth.execute { load() }
    }

    private fun load() {
        val ok = try {
            busy(true)
            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = File(dir, pack.model).path,
                        tokens = File(dir, "tokens.txt").path,
                        dataDir = File(dir, "espeak-ng-data").path,
                    ),
                    numThreads = THREADS,
                    debug = false,
                    provider = "cpu",
                ),
                maxNumSentences = 1,
            )
            val engine = OfflineTts(assetManager = null, config = config)
            val rate = engine.sampleRate()
            val minBuffer = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
            val t = AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(minBuffer, rate / 4 * Float.SIZE_BYTES)) // about 250 ms
                .build()
            // Start as soon as anything is written: a short line may be smaller than the buffer.
            runCatching { t.setStartThresholdInFrames(1) }
            tts = engine
            sampleRate = rate
            track = t
            player = Thread(::playLoop, "calm-voice-play").also { it.start() }
            true
        } catch (e: Throwable) {
            Log.w(TAG, "Calm voice didn't load", e)
            false
        } finally {
            busy(false)
        }
        if (!closed) listener.onReady(ok)
    }

    override fun speak(id: String, text: String, rate: Float, queue: Boolean) {
        if (closed) return listener.onDone(id)
        if (!queue) stop()
        synchronized(inFlight) { inFlight += id }
        val gen = generation.get()
        waiting.incrementAndGet()
        synth.execute {
            waiting.decrementAndGet()
            make(gen, id, text, rate)
        }
    }

    private fun make(gen: Int, id: String, text: String, rate: Float) {
        val clauses = SpeechText.clauses(text)
        if (clauses.isEmpty()) return finish(id)
        clauses.forEachIndexed { i, clause ->
            if (gen != generation.get() || closed) return
            val audio = clip(clause, rate) ?: return listener.onFailed()
            chunks.put(Chunk(gen, id, audio, first = i == 0, last = i == clauses.lastIndex))
        }
    }

    /** One clause's samples, from the cache or made now; null if the engine failed. */
    private fun clip(clause: String, rate: Float): FloatArray? {
        cache.get(clause, rate)?.let { return it }
        val engine = tts ?: return null
        return try {
            busy(true)
            engine.generate(clause, sid = 0, speed = rate).samples.also { cache.put(clause, rate, it) }
        } catch (e: Throwable) {
            Log.w(TAG, "Calm voice couldn't make \"$clause\"", e)
            null
        } finally {
            busy(false)
        }
    }

    override fun prepare(text: String, rate: Float) {
        if (closed || text == lastPrepared) return
        lastPrepared = text
        synth.execute {
            // Only when idle: a line that is due always comes first.
            for (clause in SpeechText.clauses(text)) {
                if (waiting.get() > 0 || closed) return@execute
                clip(clause, rate)
            }
        }
    }

    private fun playLoop() {
        var written = 0L
        try {
            while (!closed) {
                val chunk = chunks.poll(POLL_MILLIS, TimeUnit.MILLISECONDS) ?: continue
                val t = track ?: continue
                if (chunk.gen != generation.get()) continue
                if (chunk.first) {
                    if (t.playState != AudioTrack.PLAYSTATE_PLAYING) {
                        t.flush()
                        written = 0
                        t.play()
                    }
                    listener.onStart(chunk.id)
                }
                var at = 0
                while (at < chunk.audio.size && chunk.gen == generation.get() && !closed) {
                    val n = t.write(chunk.audio, at, minOf(SLICE, chunk.audio.size - at), AudioTrack.WRITE_BLOCKING)
                    if (n <= 0) break
                    at += n
                    written += n
                }
                if (!chunk.last || chunk.gen != generation.get()) continue
                // Wait for the line to be heard to the end before saying it's done (with a deadline, should the track stall).
                val queued = written - (t.playbackHeadPosition.toLong() and 0xffffffffL)
                val deadline = System.currentTimeMillis() + queued * 1000 / sampleRate + DRAIN_SLACK_MILLIS
                while (chunk.gen == generation.get() && !closed && (t.playbackHeadPosition.toLong() and 0xffffffffL) < written &&
                    System.currentTimeMillis() < deadline
                ) {
                    Thread.sleep(DRAIN_POLL_MILLIS)
                }
                if (chunk.gen == generation.get() && chunks.isEmpty()) {
                    t.pause()
                    t.flush()
                    written = 0
                }
                finish(chunk.id)
            }
        } catch (_: InterruptedException) {
            // shutting down
        }
    }

    private fun finish(id: String) {
        val was = synchronized(inFlight) { inFlight.remove(id) }
        if (was) listener.onDone(id)
    }

    override fun stop() {
        generation.incrementAndGet()
        chunks.clear()
        track?.let { t -> runCatching { t.pause(); t.flush() } }
        val dropped = synchronized(inFlight) { inFlight.toList().also { inFlight.clear() } }
        dropped.forEach(listener::onDone)
    }

    override fun shutdown() {
        stop()
        closed = true
        player?.interrupt()
        synth.execute {
            runCatching { tts?.release() }
            tts = null
            runCatching { track?.release() }
            track = null
            cache.clear()
        }
        synth.shutdown()
    }

    private companion object {
        const val TAG = "CalmVoice"
        const val THREADS = 2
        const val CACHE_ENTRIES = 64
        /** About 60 s of 22.05 kHz audio, ~5 MB. */
        const val CACHE_SAMPLES = 22_050 * 60
        const val SLICE = 2_048
        const val POLL_MILLIS = 250L
        const val DRAIN_POLL_MILLIS = 15L
        const val DRAIN_SLACK_MILLIS = 1_000L
    }
}
