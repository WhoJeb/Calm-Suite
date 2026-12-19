package app.calm.maps.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * The drive's voice: Android's own [TextToSpeech] in Australian English (falling back to British, then any English),
 * as navigation guidance, so music and podcasts dip while it speaks. What it says comes from `:core`
 * (GuidanceText.spokenLine); when, from [DriveSession]. Driver mode speaks its pace notes through it a little faster
 * ([speechRate], ADR 0009 decision 7).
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
    @Volatile private var pending: String? = null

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
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { audio.abandonAudioFocusRequest(focus) }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { audio.abandonAudioFocusRequest(focus) }
        })
        ready = true
        pending?.let { pending = null; say(it) }
    }

    /** Says [line] now, cutting off anything still being said. */
    fun say(line: String) {
        if (!ready) {
            pending = line
            return
        }
        audio.requestAudioFocus(focus)
        tts.speak(line, TextToSpeech.QUEUE_FLUSH, null, "calm-" + ids.incrementAndGet())
    }

    /** Stops mid-sentence (mute). */
    fun stop() {
        pending = null
        if (ready) tts.stop()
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
