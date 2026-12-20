package app.calm.maps.core.speech

import kotlin.math.roundToLong

/**
 * A Calm voice the phone can download (ADR 0010 decision 2): a sherpa-onnx `tts-models` archive at [url] of exactly
 * [bytes] with this [sha256], holding [folder]/[model] (a Piper VITS voice), its tokens and espeak-ng's data.
 */
data class VoicePack(
    val id: String,
    val name: String,
    val description: String,
    val url: String,
    val bytes: Long,
    val sha256: String,
    val folder: String,
    val model: String,
    /** Who to thank, and the licence: shown on the Voice screen. */
    val credit: String,
)

/** The voices offered, pinned by size and hash. Piper en_GB "medium", fp32 (int8 is slower on phone-class CPUs). */
object VoicePacks {
    private const val BASE = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/"

    val CORI = VoicePack(
        id = "cori",
        name = "Cori",
        description = "English woman, clear and calm",
        url = BASE + "vits-piper-en_GB-cori-medium.tar.bz2",
        bytes = 67_257_412,
        sha256 = "49c9a5361bbdd95d7ca9687c4de11e5908481f65e7c7c368960df79949fdac2b",
        folder = "vits-piper-en_GB-cori-medium",
        model = "en_GB-cori-medium.onnx",
        credit = "Cori Samuel's LibriVox readings (public domain); Piper voice by Bryce Beattie",
    )

    val ALBA = VoicePack(
        id = "alba",
        name = "Alba",
        description = "Scottish woman",
        url = BASE + "vits-piper-en_GB-alba-medium.tar.bz2",
        bytes = 67_212_349,
        sha256 = "fcd45962906933eec4431d3688f7d74aaac8713c87c6717f91fd3b23463aa1a1",
        folder = "vits-piper-en_GB-alba-medium",
        model = "en_GB-alba-medium.onnx",
        credit = "Alba voice data, University of Edinburgh (CC BY 4.0); Piper voice by Rhasspy",
    )

    val NORTHERN_MALE = VoicePack(
        id = "northern-male",
        name = "Northern English man",
        description = "Man from the north of England",
        url = BASE + "vits-piper-en_GB-northern_english_male-medium.tar.bz2",
        bytes = 67_210_490,
        sha256 = "2bb2c1e709f58c11f17c693b3b38f500e110e7f54f2651774ec48b8d41f12c55",
        folder = "vits-piper-en_GB-northern_english_male-medium",
        model = "en_GB-northern_english_male-medium.onnx",
        credit = "OpenSLR 83 English speech (CC BY-SA 4.0); Piper voice by Rhasspy",
    )

    val ALL = listOf(CORI, ALBA, NORTHERN_MALE)
    val DEFAULT = CORI

    fun byId(id: String?): VoicePack? = ALL.firstOrNull { it.id == id }
}

/** Where a voice is in being fetched. */
sealed interface VoicePackState {
    data object NotDownloaded : VoicePackState
    data class Downloading(val bytes: Long, val total: Long) : VoicePackState {
        val fraction: Float get() = if (total <= 0) 0f else (bytes.toFloat() / total).coerceIn(0f, 1f)
    }
    data object Unpacking : VoicePackState
    data object Ready : VoicePackState
    data class Failed(val problem: VoicePackProblem) : VoicePackState
}

enum class VoicePackProblem(val message: String) {
    NO_CONNECTION("The voice didn\u2019t download: no connection. Try again; it carries on where it stopped."),
    DAMAGED("The voice came down damaged. Try again."),
    NO_SPACE("There isn\u2019t room on the phone for the voice."),
}

/** What happens to a download: [Start], [Progress]…, [Downloaded], [Unpacked]; or an [Error]. */
sealed interface VoicePackEvent {
    /** Starting, or carrying on from [resumedFrom] bytes already on the phone. */
    data class Start(val resumedFrom: Long = 0) : VoicePackEvent
    data class Progress(val bytes: Long) : VoicePackEvent
    /** The whole file is on the phone: its size and SHA-256 (hex). */
    data class Downloaded(val bytes: Long, val sha256: String) : VoicePackEvent
    data object Unpacked : VoicePackEvent
    data class Error(val problem: VoicePackProblem) : VoicePackEvent
}

/** What to ask the server for, given what's already on the phone. */
sealed interface DownloadPlan {
    data object Fresh : DownloadPlan
    data class Resume(val from: Long) : DownloadPlan {
        val rangeHeader: String get() = "bytes=$from-"
    }
    /** All of it is already there: just check it. */
    data object Whole : DownloadPlan
    /** More than the voice is there: throw it away and start again. */
    data object Discard : DownloadPlan
}

/** What to do with the server's answer. */
enum class ResponseStep { APPEND, START_OVER, FAIL }

/** Downloading a voice, resumable and checked (ADR 0010 decision 4). */
object VoiceDownload {

    fun plan(partBytes: Long, pack: VoicePack): DownloadPlan = when {
        partBytes <= 0 -> DownloadPlan.Fresh
        partBytes < pack.bytes -> DownloadPlan.Resume(partBytes)
        partBytes == pack.bytes -> DownloadPlan.Whole
        else -> DownloadPlan.Discard
    }

    /**
     * A resumed request answered 206 carries on; 200 means the server sent the whole file instead, and 416 that the
     * range made no sense, so both start over. A fresh request wants 200.
     */
    fun onResponse(plan: DownloadPlan, code: Int): ResponseStep = when {
        plan is DownloadPlan.Resume && code == 206 -> ResponseStep.APPEND
        code == 200 -> ResponseStep.START_OVER
        plan is DownloadPlan.Resume && code == 416 -> ResponseStep.START_OVER
        else -> ResponseStep.FAIL
    }

    fun verified(pack: VoicePack, bytes: Long, sha256: String): Boolean =
        bytes == pack.bytes && sha256.equals(pack.sha256, ignoreCase = true)

    fun hex(digest: ByteArray): String = digest.joinToString("") { "%02x".format(it) }

    /** The download's next state; a [VoicePackEvent.Start] while downloading or once ready changes nothing. */
    fun next(pack: VoicePack, state: VoicePackState, event: VoicePackEvent): VoicePackState = when (event) {
        is VoicePackEvent.Start -> when (state) {
            VoicePackState.NotDownloaded, is VoicePackState.Failed -> VoicePackState.Downloading(event.resumedFrom, pack.bytes)
            else -> state
        }
        is VoicePackEvent.Progress -> if (state is VoicePackState.Downloading) state.copy(bytes = event.bytes) else state
        is VoicePackEvent.Downloaded -> when {
            state !is VoicePackState.Downloading -> state
            !verified(pack, event.bytes, event.sha256) -> VoicePackState.Failed(VoicePackProblem.DAMAGED)
            else -> VoicePackState.Unpacking
        }
        VoicePackEvent.Unpacked -> if (state == VoicePackState.Unpacking) VoicePackState.Ready else state
        is VoicePackEvent.Error -> VoicePackState.Failed(event.problem)
    }

    fun megabytes(pack: VoicePack): Long = (pack.bytes / 1_000_000.0).roundToLong()

    /** The download button: Wi-Fi is the expected way, mobile data is said out loud. */
    fun offer(pack: VoicePack, onWifi: Boolean): String =
        "Download ${megabytes(pack)} MB" + if (onWifi) "" else " on mobile data"
}
