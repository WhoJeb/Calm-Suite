package app.calm.maps.service.speech

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * The phone's own voice: Android's [TextToSpeech] in Australian English (falling back to British, then any English).
 * The fallback for Calm voice, and the "Phone's voice" choice (ADR 0010 decisions 5, 6 and 9).
 */
class SystemSpeechEngine(
    context: Context,
    private val attributes: AudioAttributes,
    private val listener: SpeechEngine.Listener,
) : SpeechEngine {
    @Volatile private var ready = false
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status -> onInit(status) }

    private fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            listener.onReady(false)
            return
        }
        pickVoice()
        tts.setAudioAttributes(attributes)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) { utteranceId?.let(listener::onStart) }
            override fun onDone(utteranceId: String?) { utteranceId?.let(listener::onDone) }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { utteranceId?.let(listener::onDone) }
            override fun onStop(utteranceId: String?, interrupted: Boolean) { utteranceId?.let(listener::onDone) }
        })
        ready = true
        listener.onReady(true)
    }

    override fun speak(id: String, text: String, rate: Float, queue: Boolean) {
        if (!ready) {
            listener.onDone(id)
            return
        }
        // The rate is taken with each line, so pace calls can go faster than the turn prompts around them.
        tts.setSpeechRate(rate)
        val result = tts.speak(text, if (queue) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH, null, id)
        if (result != TextToSpeech.SUCCESS) listener.onDone(id)
    }

    override fun stop() {
        if (ready) tts.stop()
    }

    override fun shutdown() {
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
