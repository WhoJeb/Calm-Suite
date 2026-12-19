package app.calm.maps.data.voice

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** What a recogniser has heard so far. */
sealed interface Heard {
    /** The words so far, while the person is still talking. */
    data class Partial(val text: String) : Heard

    /** Everything said, once they stop (a pause, or a tap). Empty when nothing was understood. */
    data class Final(val text: String) : Heard

    data class Failed(val problem: VoiceProblem) : Heard
}

enum class VoiceProblem(val message: String) {
    NOTHING_HEARD("Didn\u2019t catch that. Tap the mic and try again."),
    NO_MIC("The microphone is off for Calm Maps. Allow it in Settings to search by voice."),
    BUSY("The microphone is busy in another app."),
    NOT_WORKING("Voice search isn\u2019t working right now. Type it instead."),
}

/** Speech to text. */
interface VoiceRecognizer {
    /**
     * Listens until the person pauses, [stop] is called, or the flow's collector is cancelled: [Heard.Partial]s,
     * then one [Heard.Final] or [Heard.Failed], then the flow completes.
     */
    fun listen(): Flow<Heard>

    /** Stop listening now and finish with what was heard. */
    fun stop()
}

/** Voice search's view of the phone: which recogniser to use, and Calm Maps' own model. */
interface VoiceInput {
    val model: VoiceModel
    val modelState: StateFlow<ModelState>
    fun choice(): VoiceChoice
    fun recognizer(choice: VoiceChoice): VoiceRecognizer

    /** Starts fetching [model] (on its own scope, so leaving search doesn't stop it). */
    fun download()
    fun onWifi(): Boolean
}
