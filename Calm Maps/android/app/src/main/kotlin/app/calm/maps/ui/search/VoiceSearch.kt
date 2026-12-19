package app.calm.maps.ui.search

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.calm.maps.data.voice.Heard
import app.calm.maps.data.voice.ModelOffer
import app.calm.maps.data.voice.ModelState
import app.calm.maps.data.voice.VoiceChoice
import app.calm.maps.data.voice.VoiceInput
import app.calm.maps.data.voice.VoiceProblem
import app.calm.maps.data.voice.VoiceRecognizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** What the voice panel on the search sheet shows. */
sealed interface VoiceUi {
    data object Idle : VoiceUi

    /** The peach ring, "Listening…", and the words so far. */
    data class Listening(val text: String) : VoiceUi

    /** First use with no recogniser on the phone: download the speech model? */
    data class Offer(val offer: ModelOffer) : VoiceUi

    data class Downloading(val fraction: Float, val unpacking: Boolean = false) : VoiceUi

    data class Problem(val message: String) : VoiceUi
}

/**
 * Voice search on the search sheet: picks the recogniser ([VoiceInput.choice]), offers the speech model when the
 * phone has none, listens, and hands the cleaned words ([clean], `VoiceQuery`) to [onHeard], which puts them in the
 * search box so they're searched exactly like typed text. The microphone permission is asked for before [start].
 */
@Stable
class VoiceSearch(
    private val input: VoiceInput,
    private val scope: CoroutineScope,
    private val clean: (String) -> String,
    private val onHeard: (String) -> Unit,
) {
    var ui: VoiceUi by mutableStateOf(VoiceUi.Idle)
        private set

    private var job: Job? = null
    private var recognizer: VoiceRecognizer? = null

    val active: Boolean get() = ui != VoiceUi.Idle

    /** The mic was tapped (with the permission granted). */
    fun start() {
        job?.cancel()
        when (val choice = input.choice()) {
            VoiceChoice.DownloadModel -> when (val state = input.modelState.value) {
                is ModelState.Downloading, ModelState.Unpacking -> followDownload()
                is ModelState.Failed -> ui = VoiceUi.Problem(state.problem.message)
                else -> ui = VoiceUi.Offer(input.model.offer(input.onWifi()))
            }
            else -> listen(choice)
        }
    }

    /** A tap on the listening ring: stop now and search what was heard. Elsewhere it closes the panel. */
    fun tap() {
        if (ui is VoiceUi.Listening) recognizer?.stop() else cancel()
    }

    /** "Download 41 MB": fetch the model, then start listening once it's ready. */
    fun download() {
        input.download()
        followDownload()
    }

    /** The microphone permission was refused. */
    fun refused() {
        cancel()
        ui = VoiceUi.Problem(VoiceProblem.NO_MIC.message)
    }

    /** Closes the panel; a download carries on. */
    fun cancel() {
        job?.cancel()
        job = null
        recognizer = null
        ui = VoiceUi.Idle
    }

    private fun followDownload() {
        job?.cancel()
        job = scope.launch {
            val end = input.modelState.first { state ->
                when (state) {
                    is ModelState.Downloading -> ui = VoiceUi.Downloading(state.fraction)
                    ModelState.Unpacking -> ui = VoiceUi.Downloading(1f, unpacking = true)
                    else -> Unit
                }
                state is ModelState.Failed || state == ModelState.Ready
            }
            if (end is ModelState.Failed) ui = VoiceUi.Problem(end.problem.message) else listen(input.choice())
        }
    }

    private fun listen(choice: VoiceChoice) {
        if (choice == VoiceChoice.DownloadModel) {
            ui = VoiceUi.Offer(input.model.offer(input.onWifi()))
            return
        }
        val r = input.recognizer(choice)
        recognizer = r
        ui = VoiceUi.Listening("")
        job?.cancel()
        job = scope.launch {
            r.listen().collect { heard ->
                when (heard) {
                    is Heard.Partial -> ui = VoiceUi.Listening(heard.text)
                    is Heard.Final -> {
                        val text = clean(heard.text)
                        if (text.isEmpty()) {
                            ui = VoiceUi.Problem(VoiceProblem.NOTHING_HEARD.message)
                        } else {
                            ui = VoiceUi.Idle
                            onHeard(text)
                        }
                    }
                    is Heard.Failed -> ui = VoiceUi.Problem(heard.problem.message)
                }
            }
            recognizer = null
        }
    }
}
