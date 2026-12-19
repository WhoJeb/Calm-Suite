package app.calm.maps.data.voice

import kotlin.math.roundToLong

/** Where Calm Maps' own speech model is in being fetched. */
sealed interface ModelState {
    data object Missing : ModelState
    data class Downloading(val bytes: Long, val total: Long) : ModelState {
        val fraction: Float get() = if (total <= 0) 0f else (bytes.toFloat() / total).coerceIn(0f, 1f)
    }
    data object Unpacking : ModelState
    data object Ready : ModelState
    data class Failed(val problem: ModelProblem) : ModelState
}

enum class ModelProblem(val message: String) {
    NO_CONNECTION("The speech model didn\u2019t download: no connection. Try again on Wi-Fi."),
    DAMAGED("The speech model came down damaged. Try again."),
    NO_SPACE("There isn\u2019t room on the phone for the speech model."),
}

/** What happens to a download, in order: [Start], [Progress]…, [Downloaded], [Unpacked]; or an [Error]. */
sealed interface ModelEvent {
    data object Start : ModelEvent
    data class Progress(val bytes: Long) : ModelEvent
    /** The whole file is on the phone: its size and SHA-256 (hex). */
    data class Downloaded(val bytes: Long, val sha256: String) : ModelEvent
    data object Unpacked : ModelEvent
    data class Error(val problem: ModelProblem) : ModelEvent
}

/** The first-use question: how big the download is, and whether the phone is off Wi-Fi. */
data class ModelOffer(val download: String, val offWifi: Boolean, val megabytes: Long)

/**
 * A speech model the phone downloads on first use (never shipped in the APK): a zip at [url] of exactly [bytes]
 * with this [sha256], unpacked into [folder] under the app's no-backup files.
 */
data class VoiceModel(val url: String, val bytes: Long, val sha256: String, val folder: String) {

    /** The download's next state; a [ModelEvent.Start] while downloading or once ready changes nothing. */
    fun next(state: ModelState, event: ModelEvent): ModelState = when (event) {
        ModelEvent.Start -> when (state) {
            ModelState.Missing, is ModelState.Failed -> ModelState.Downloading(0, bytes)
            else -> state
        }
        is ModelEvent.Progress -> if (state is ModelState.Downloading) state.copy(bytes = event.bytes) else state
        is ModelEvent.Downloaded -> when {
            state !is ModelState.Downloading -> state
            event.bytes != bytes || !event.sha256.equals(sha256, ignoreCase = true) -> ModelState.Failed(ModelProblem.DAMAGED)
            else -> ModelState.Unpacking
        }
        ModelEvent.Unpacked -> if (state == ModelState.Unpacking) ModelState.Ready else state
        is ModelEvent.Error -> ModelState.Failed(event.problem)
    }

    /** The question asked before the first download: Wi-Fi is the expected way, mobile data is said out loud. */
    fun offer(onWifi: Boolean): ModelOffer {
        val mb = (bytes / 1_000_000.0).roundToLong()
        return ModelOffer(download = if (onWifi) "Download $mb MB" else "Download $mb MB on mobile data", offWifi = !onWifi, megabytes = mb)
    }

    companion object {
        /**
         * Vosk's small US English model (Apache-2.0, Alpha Cephei), 0.15: 41 MB to download, 71 MB unpacked. Its
         * 152,000-word vocabulary has most suburbs and brands but not every Australian name (no Chadstone, Bunnings,
         * Toorak or Frankston), which [app.calm.maps.core.search.VoiceQuery] partly makes up for.
         */
        val SMALL_ENGLISH = VoiceModel(
            url = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip",
            bytes = 41_205_931,
            sha256 = "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498",
            folder = "vosk-model-small-en-us-0.15",
        )
    }
}
