package app.calm.maps.data.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn

/**
 * The phone's own speech recogniser (Android's `SpeechRecognizer`): [onDevice] asks for the one that promises to
 * keep audio on the phone. Australian English is asked for; a recogniser without it is asked again in its own
 * language. It ends by itself when the person stops talking.
 */
class SystemVoiceRecognizer(private val context: Context, private val onDevice: Boolean) : VoiceRecognizer {
    @Volatile private var current: SpeechRecognizer? = null

    override fun stop() {
        android.os.Handler(context.mainLooper).post { current?.stopListening() }
    }

    override fun listen(): Flow<Heard> = callbackFlow {
        val recognizer =
            if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context)
        current = recognizer
        var triedOwnLanguage = false

        fun intent(australian: Boolean) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
            if (australian) putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-AU")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }

        fun first(results: Bundle?): String =
            results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onPartialResults(partialResults: Bundle?) {
                trySend(Heard.Partial(first(partialResults)))
            }

            override fun onResults(results: Bundle?) {
                trySend(Heard.Final(first(results)))
                close()
            }

            override fun onError(error: Int) {
                val languageMissing = error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                    error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
                if (languageMissing && !triedOwnLanguage) {
                    triedOwnLanguage = true
                    recognizer.startListening(intent(australian = false))
                    return
                }
                trySend(
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> Heard.Final("")
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> Heard.Failed(VoiceProblem.NO_MIC)
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_AUDIO -> Heard.Failed(VoiceProblem.BUSY)
                        else -> Heard.Failed(VoiceProblem.NOT_WORKING)
                    },
                )
                close()
            }

            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        recognizer.startListening(intent(australian = true))
        awaitClose {
            recognizer.destroy()
            if (current === recognizer) current = null
        }
    }.flowOn(Dispatchers.Main)
}
