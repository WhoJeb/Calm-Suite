package app.calm.maps.data.voice

/** What can turn speech into text on this phone right now. */
data class VoiceAbilities(
    /** A system recogniser that promises to stay on the phone (`SpeechRecognizer.isOnDeviceRecognitionAvailable`). */
    val systemOnDevice: Boolean,
    /** Any system recogniser (`SpeechRecognizer.isRecognitionAvailable`); it may send audio to its maker. */
    val system: Boolean,
    /** Calm Maps' own speech model ([VoiceModel]) is downloaded and unpacked. */
    val offlineModelReady: Boolean,
)

/**
 * Which recogniser voice search uses. Everything should run on the phone, so a recogniser that promises to is
 * first, then Calm Maps' own model once it's downloaded, then any other system recogniser; with none of them the
 * model is offered for download. On GrapheneOS there's usually no system recogniser at all.
 */
enum class VoiceChoice {
    SystemOnDevice, OfflineModel, System, DownloadModel;

    companion object {
        fun of(a: VoiceAbilities): VoiceChoice = when {
            a.systemOnDevice -> SystemOnDevice
            a.offlineModelReady -> OfflineModel
            a.system -> System
            else -> DownloadModel
        }
    }
}
