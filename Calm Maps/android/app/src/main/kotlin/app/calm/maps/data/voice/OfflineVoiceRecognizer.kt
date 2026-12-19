package app.calm.maps.data.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/** Vosk's C API through native/vosk's JNI ([bind] must succeed first). Handles are native pointers. */
internal object VoskNative {
    external fun bind(): Boolean
    external fun modelNew(path: String): Long
    external fun modelFree(model: Long)
    external fun modelHasWord(model: Long, word: String): Boolean
    external fun recognizerNew(model: Long, sampleRate: Float): Long
    external fun recognizerFree(recognizer: Long)

    /** 1 when Vosk hears the end of an utterance (the model's own silence rules), 0 to keep going, -1 on error. */
    external fun acceptWaveform(recognizer: Long, samples: ShortArray, length: Int): Int
    external fun partialResult(recognizer: Long): ByteArray
    external fun result(recognizer: Long): ByteArray
    external fun finalResult(recognizer: Long): ByteArray

    /** Loads libvosk.so and this app's JNI over it; false if either is missing or broken. */
    val loaded: Boolean by lazy {
        runCatching {
            System.loadLibrary("vosk")
            System.loadLibrary("calmvosk")
            bind()
        }.onFailure { Log.e(TAG, "Vosk didn't load", it) }.getOrDefault(false)
    }

    /** One loaded model for the app's life (loading takes a second or two; it's ~70 MB of files, mostly mapped). */
    private var model = 0L
    private var modelPath: String? = null

    @Synchronized
    fun model(dir: File): Long {
        if (!loaded) return 0
        if (model != 0L && modelPath == dir.path) return model
        if (model != 0L) modelFree(model)
        model = modelNew(dir.path)
        modelPath = dir.path.takeIf { model != 0L }
        return model
    }

    const val TAG = "CalmVoice"
}

/**
 * Speech to text on the phone with Vosk and Calm Maps' downloaded model ([VoiceModel.SMALL_ENGLISH]): the
 * microphone at 16 kHz in 0.1 s blocks, partial words as they come, and the end when the model's own silence rules
 * say the person has stopped (about 0.5–1 s after speech; 5 s of silence with nothing said). A tap ([stop]) or
 * 15 seconds ends it too. No audio leaves the phone or is kept.
 */
class OfflineVoiceRecognizer(private val modelDir: File) : VoiceRecognizer {
    @Volatile private var stopRequested = false

    override fun stop() {
        stopRequested = true
    }

    @SuppressLint("MissingPermission") // asked for before voice search starts; a refusal surfaces as NO_MIC
    override fun listen(): Flow<Heard> = flow {
        stopRequested = false
        val model = VoskNative.model(modelDir)
        if (model == 0L) {
            emit(Heard.Failed(VoiceProblem.NOT_WORKING))
            return@flow
        }
        val minBuffer = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer, BLOCK * 2 * 4))
        } catch (e: SecurityException) {
            emit(Heard.Failed(VoiceProblem.NO_MIC))
            return@flow
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            emit(Heard.Failed(VoiceProblem.BUSY))
            return@flow
        }
        val recognizer = VoskNative.recognizerNew(model, RATE.toFloat())
        try {
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                emit(Heard.Failed(VoiceProblem.BUSY))
                return@flow
            }
            val block = ShortArray(BLOCK)
            val started = SystemClock.elapsedRealtime()
            var shown = ""
            while (currentCoroutineContext().isActive) {
                if (stopRequested || SystemClock.elapsedRealtime() - started > MAX_MILLIS) {
                    emit(Heard.Final(text(VoskNative.finalResult(recognizer), "text")))
                    return@flow
                }
                val n = record.read(block, 0, block.size)
                if (n < 0) {
                    emit(Heard.Failed(VoiceProblem.NOT_WORKING))
                    return@flow
                }
                when (VoskNative.acceptWaveform(recognizer, block, n)) {
                    1 -> {
                        emit(Heard.Final(text(VoskNative.result(recognizer), "text")))
                        return@flow
                    }
                    0 -> {
                        val partial = text(VoskNative.partialResult(recognizer), "partial")
                        if (partial != shown) {
                            shown = partial
                            emit(Heard.Partial(partial))
                        }
                    }
                    else -> {
                        emit(Heard.Failed(VoiceProblem.NOT_WORKING))
                        return@flow
                    }
                }
            }
        } finally {
            runCatching { record.stop() }
            record.release()
            VoskNative.recognizerFree(recognizer)
        }
    }.flowOn(Dispatchers.IO)

    private fun text(json: ByteArray, key: String): String = runCatching {
        Json.parseToJsonElement(json.decodeToString()).jsonObject[key]?.jsonPrimitive?.content.orEmpty()
    }.getOrDefault("").trim()

    private companion object {
        const val RATE = 16_000
        const val BLOCK = RATE / 10
        const val MAX_MILLIS = 15_000L
    }
}
