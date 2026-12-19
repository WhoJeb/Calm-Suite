package app.calm.maps.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * The drive's voice: Android's own [TextToSpeech] in Australian English (falling back to British, then any English),
 * as navigation guidance, so music and podcasts dip while it speaks. What it says comes from `:core`
 * (GuidanceText.spokenLine); when, from [DriveSession]. Driver mode speaks its pace notes through it a little faster
 * ([speechRate], ADR 0009 decision 7). With pace notes on a road route, each line carries a tag (what kind it is), so
 * the drive can tell what is being said and queue rather than cut in (ADR 0009 amendment 2026-12-19).
 */
class VoiceGuide(context: Context, private val speechRate: Float = 1f) {
    private val appContext = context.applicationContext
    private val audio = appContext.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .build()
    private val ids = AtomicInteger()
    @Volatile private var ready = false
    @Volatile private var pending: Pending? = null
    /** Lines handed to the engine and not yet finished, by utterance id, with their tags. */
    private val outstanding = ConcurrentHashMap<String, String>()
    @Volatile private var current: String? = null

    private data class Pending(val line: String, val rate: Float, val tag: String?)

    /**
     * The tag of the line being said now (or just handed over and about to start); null when quiet or the line had
     * none.
     */
    val speakingTag: String?
        get() {
            val id = current ?: outstanding.keys.maxByOrNull { it.removePrefix("calm-").toIntOrNull() ?: 0 } ?: return null
            return outstanding[id]?.takeIf { it.isNotEmpty() }
        }

    private lateinit var tts: TextToSpeech

    init {
        tts = TextToSpeech(appContext) { status -> onReady(status) }
    }

    private fun onReady(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        pickVoice()
        tts.setSpeechRate(speechRate)
        tts.setAudioAttributes(attributes)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) { current = utteranceId }
            override fun onDone(utteranceId: String?) { finished(utteranceId) }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { finished(utteranceId) }
            override fun onStop(utteranceId: String?, interrupted: Boolean) { finished(utteranceId) }
        })
        ready = true
        pending?.let { pending = null; say(it.line, it.rate, it.tag) }
    }

    /**
     * Says [line] at [rate] (the voice's own rate unless given): now, cutting off anything still being said, or with
     * [queue] after it. [tag] marks what kind of line it is, for [speakingTag].
     */
    fun say(line: String, rate: Float = speechRate, tag: String? = null, queue: Boolean = false) {
        if (!ready) {
            pending = Pending(line, rate, tag)
            return
        }
        audio.requestAudioFocus(focus)
        val id = "calm-" + ids.incrementAndGet()
        outstanding[id] = tag.orEmpty()
        // The rate is taken with each line, so pace calls can go faster than the turn prompts around them.
        tts.setSpeechRate(rate)
        tts.speak(line, if (queue) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH, null, id)
    }

    private fun finished(utteranceId: String?) {
        utteranceId?.let { outstanding.remove(it) }
        if (current == utteranceId) current = null
        if (outstanding.isEmpty()) audio.abandonAudioFocusRequest(focus)
    }

    /** Stops mid-sentence (mute). */
    fun stop() {
        pending = null
        if (ready) tts.stop()
        outstanding.clear()
        current = null
        audio.abandonAudioFocusRequest(focus)
    }

    fun shutdown() {
        stop()
        tts.shutdown()
    }

    private fun pickVoice() {
        for (tag in listOf("en-AU", "en-GB", "en")) {
            val result = tts.setLanguage(Locale.forLanguageTag(tag))
            if (result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED) return
        }
    }
}
