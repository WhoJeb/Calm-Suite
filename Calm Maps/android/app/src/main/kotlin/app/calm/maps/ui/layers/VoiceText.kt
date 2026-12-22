package app.calm.maps.ui.layers

import app.calm.maps.BuildConfig
import app.calm.maps.core.speech.EngineFacts
import app.calm.maps.core.speech.VoiceDownload
import app.calm.maps.core.speech.VoiceLevel
import app.calm.maps.core.speech.VoicePack
import app.calm.maps.core.speech.VoicePackState
import app.calm.maps.core.speech.VoicePreference
import kotlin.math.roundToInt

/** The engine facts the screens show, from the stored [choice] and [broken] version, given whether the chosen voice is [calmReady]. */
fun voiceFacts(choice: String?, broken: Long?, calmReady: Boolean, appVersion: Long = BuildConfig.VERSION_CODE.toLong()) = EngineFacts(
    preference = VoicePreference.fromStored(choice, calmReady),
    calmDownloaded = calmReady,
    calmBrokenOnVersion = broken,
    appVersion = appVersion,
    phoneVoiceWorks = true,
)

/** What "Test voice" says (ADR 0010 decision 9). */
const val TEST_VOICE_LINE = "In 300 metres, turn left onto Brighton Road."

/** The voice button's label for screen readers: the level now, and what a tap does. */
fun voiceButtonDescription(level: VoiceLevel): String = when (level) {
    VoiceLevel.ALL -> "Voice: everything. Tap for important only"
    VoiceLevel.IMPORTANT -> "Voice: important only. Tap to turn off"
    VoiceLevel.OFF -> "Voice off. Tap to turn on"
}

/** The Voice row in Layers: "Calm voice · All", "Phone's voice · Important". */
fun voiceSummary(preference: VoicePreference, calmReady: Boolean, calmFellBack: Boolean, level: VoiceLevel): String {
    val who = when {
        preference == VoicePreference.CALM && calmReady && !calmFellBack -> "Calm voice"
        calmFellBack -> "Phone\u2019s voice (Calm voice couldn\u2019t start)"
        else -> "Phone\u2019s voice"
    }
    return "$who \u00B7 ${level.label}"
}

/** Under "Phone's voice". */
const val PHONE_VOICE_LINE = "The phone\u2019s own text-to-speech"

/** Under "Calm voice": what it is, or where its download is, or why it isn't speaking. */
fun calmVoiceLine(pack: VoicePack, state: VoicePackState, fellBack: Boolean, onWifi: Boolean): String = when {
    fellBack && state == VoicePackState.Ready -> "Couldn\u2019t start on this phone, so the phone\u2019s voice is speaking"
    else -> when (state) {
        VoicePackState.Ready -> "${pack.name}, natural and on the phone"
        is VoicePackState.Downloading -> "Downloading ${pack.name}\u2026 ${(state.fraction * 100).roundToInt()}%"
        VoicePackState.Unpacking -> "Unpacking ${pack.name}\u2026"
        is VoicePackState.Failed -> state.problem.message
        VoicePackState.NotDownloaded ->
            "A natural voice made on the phone: ${VoiceDownload.megabytes(pack)} MB to download first" +
                if (onWifi) "" else " (you’re on mobile data; Wi-Fi is better)"
    }
}

/** Under the voice level chips. */
fun voiceLevelLine(level: VoiceLevel): String = when (level) {
    VoiceLevel.ALL -> "Every prompt, from the first heads-up to the turn"
    VoiceLevel.IMPORTANT -> "Only what matters: the prompt close to each turn, stops, arrival, cameras and pace calls"
    VoiceLevel.OFF -> "Silent, the camera chime too"
}
