package app.calm.maps.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import app.calm.maps.core.speech.EngineChoice
import app.calm.maps.core.speech.SpeechEngineKind
import app.calm.maps.core.speech.SpeechText
import app.calm.maps.data.speech.VoicePackStore
import app.calm.maps.data.speech.VoiceSettings
import app.calm.maps.service.speech.NeuralSpeechEngine
import app.calm.maps.service.speech.SpeechEngine
import app.calm.maps.service.speech.SystemSpeechEngine
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * The drive's voice, as navigation guidance, so music and podcasts dip while it speaks. What it says comes from
 * `:core` (GuidanceText.spokenLine, pace notes, camera lines); when, and whether at this voice level, from its callers.
 * Driver mode speaks its pace notes through it a little faster ([speechRate], ADR 0009 decision 7). With pace notes on
 * a road route, each line carries a tag (what kind it is), so the drive can tell what is being said and queue rather
 * than cut in (ADR 0009 amendment 2026-12-19).
 *
 * Which engine speaks is `:core`'s [EngineChoice] (ADR 0010 decisions 5–7): Calm voice when chosen and downloaded, else
 * the phone's own text-to-speech, else nothing, with a one-time note. It is checked again before each line, so a
 * change on the Voice screen or a finished download takes effect mid-drive. If Calm voice fails to load or to speak,
 * the line is said again with the phone's voice and Calm voice rests until the app updates.
 *
 * Main thread only (engines call back from their own threads; those calls are posted here).
 */
class VoiceGuide(context: Context, private val speechRate: Float = 1f) {
    private val appContext = context.applicationContext
    private val audio = appContext.getSystemService(AudioManager::class.java)
    private val settings = VoiceSettings.get(appContext)
    private val store = VoicePackStore.get(appContext)
    private val main = Handler(Looper.getMainLooper())
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .build()
    private val ids = AtomicInteger()

    /** Lines handed to the engine and not yet finished, by utterance id, with their tags. */
    private val outstanding = ConcurrentHashMap<String, String>()
    @Volatile private var current: String? = null

    private var engine: SpeechEngine? = null
    private var kind = SpeechEngineKind.NONE
    /** Bumped with each new engine, so late calls from an old one are ignored. */
    @Volatile private var engineGeneration = 0
    private var ready = false
    private var phoneFailed = false
    private var pending: Line? = null
    /** The last line handed over, to say again if its engine fails. */
    private var last: Line? = null
    private var shutDown = false

    private data class Line(val text: String, val rate: Float, val tag: String?, val queue: Boolean)

    /** What is speaking now: Calm voice, the phone's voice, or nothing. */
    val engineKind: SpeechEngineKind get() = kind

    /**
     * The tag of the line being said now (or just handed over and about to start); null when quiet or the line had
     * none.
     */
    val speakingTag: String?
        get() {
            val id = current ?: outstanding.keys.maxByOrNull { it.removePrefix("calm-").toIntOrNull() ?: 0 } ?: return null
            return outstanding[id]?.takeIf { it.isNotEmpty() }
        }

    init {
        pickEngine()
    }

    /**
     * Says [line] at [rate] (the voice's own rate unless given): now, cutting off anything still being said, or with
     * [queue] after it. [tag] marks what kind of line it is, for [speakingTag].
     */
    fun say(line: String, rate: Float = speechRate, tag: String? = null, queue: Boolean = false) {
        if (shutDown) return
        val text = SpeechText.normalise(line)
        if (text.isEmpty()) return
        if (wanted() != kind) pickEngine()
        val next = Line(text, rate, tag, queue)
        val e = engine
        if (e == null || !ready) {
            if (kind != SpeechEngineKind.NONE) pending = next
            return
        }
        hand(e, next)
    }

    /** Makes [line] ahead of time (Calm voice only), so it plays at once when it's said. */
    fun prepare(line: String, rate: Float = speechRate) {
        if (shutDown || !ready) return
        engine?.prepare(SpeechText.normalise(line), rate)
    }

    private fun hand(e: SpeechEngine, line: Line) {
        last = line
        audio.requestAudioFocus(focus)
        val id = "calm-" + ids.incrementAndGet()
        outstanding[id] = line.tag.orEmpty()
        e.speak(id, line.text, line.rate, line.queue)
    }

    /** Stops mid-sentence (Off, or ending). */
    fun stop() {
        pending = null
        engine?.stop()
        outstanding.clear()
        current = null
        audio.abandonAudioFocusRequest(focus)
    }

    fun shutdown() {
        stop()
        shutDown = true
        dropEngine()
    }

    private fun wanted(): SpeechEngineKind = EngineChoice.choose(facts())

    private fun facts() = settings.facts(calmDownloaded = store.installed(settings.pack.value), phoneVoiceWorks = !phoneFailed)

    private fun pickEngine() {
        dropEngine()
        kind = wanted()
        val generation = ++engineGeneration
        val listener = Listener(generation)
        engine = when (kind) {
            SpeechEngineKind.CALM -> {
                val pack = settings.pack.value
                NeuralSpeechEngine(store.dir(pack), pack, attributes, listener, settings::calmBusy)
            }
            SpeechEngineKind.PHONE -> SystemSpeechEngine(appContext, attributes, listener)
            SpeechEngineKind.NONE -> {
                noVoice()
                null
            }
        }
    }

    private fun dropEngine() {
        engineGeneration++
        engine?.shutdown()
        engine = null
        ready = false
        outstanding.clear()
        current = null
    }

    /** The engine in use can't speak: Calm voice rests for this version, the phone's voice is marked failed; try the next. */
    private fun failed() {
        val again = pending ?: last
        when (kind) {
            SpeechEngineKind.CALM -> settings.markCalmBroken()
            SpeechEngineKind.PHONE -> phoneFailed = true
            SpeechEngineKind.NONE -> return
        }
        pickEngine()
        pending = again?.copy(queue = false)?.takeIf { kind != SpeechEngineKind.NONE }
    }

    private fun noVoice() {
        if (!EngineChoice.noteNoVoice(SpeechEngineKind.NONE, settings.noVoiceNoted)) return
        settings.noVoiceNoted = true
        Toast.makeText(appContext, NO_VOICE_NOTE, Toast.LENGTH_LONG).show()
    }

    private fun finished(utteranceId: String) {
        outstanding.remove(utteranceId)
        if (current == utteranceId) current = null
        if (outstanding.isEmpty()) audio.abandonAudioFocusRequest(focus)
    }

    private inner class Listener(private val generation: Int) : SpeechEngine.Listener {
        private fun live() = generation == engineGeneration && !shutDown

        override fun onReady(ok: Boolean) {
            main.post {
                if (!live()) return@post
                if (!ok) return@post failed()
                ready = true
                pending?.let { p -> pending = null; engine?.let { hand(it, p) } }
            }
        }

        override fun onStart(id: String) {
            if (generation == engineGeneration) current = id
        }

        override fun onDone(id: String) {
            if (generation != engineGeneration) return
            finished(id)
            settings.noVoiceNoted = false
        }

        override fun onFailed() {
            main.post { if (live()) failed() }
        }
    }

    companion object {
        const val NO_VOICE_NOTE = "No voice for directions on this phone. Download Calm voice in Layers \u203A Voice."
    }
}
