package app.calm.maps.core.speech

/** The user's choice of voice on the Voice screen (ADR 0010 decision 9). */
enum class VoicePreference {
    /** The phone's own text-to-speech. */
    PHONE,
    /** Calm Maps' own voice, downloaded to the phone. */
    CALM;

    companion object {
        /** A stored choice; with none yet, Calm voice once one is downloaded, the phone's voice until then. */
        fun fromStored(name: String?, calmDownloaded: Boolean): VoicePreference =
            entries.firstOrNull { it.name == name } ?: if (calmDownloaded && name == null) CALM else PHONE
    }
}

/** What actually speaks. */
enum class SpeechEngineKind { CALM, PHONE, NONE }

/**
 * What [EngineChoice] needs to know. [calmBrokenOnVersion] is the app version Calm voice last failed on, if any;
 * [phoneVoiceWorks] is false once the phone's engine has failed to start.
 */
data class EngineFacts(
    val preference: VoicePreference,
    val calmDownloaded: Boolean,
    val calmBrokenOnVersion: Long?,
    val appVersion: Long,
    val phoneVoiceWorks: Boolean,
)

/** Which voice speaks (ADR 0010 decisions 6 and 7). */
object EngineChoice {

    /** Calm voice failed on this very version; an update tries it again. */
    fun calmBroken(f: EngineFacts): Boolean = f.calmBrokenOnVersion == f.appVersion

    fun choose(f: EngineFacts): SpeechEngineKind = when {
        f.preference == VoicePreference.CALM && f.calmDownloaded && !calmBroken(f) -> SpeechEngineKind.CALM
        f.phoneVoiceWorks -> SpeechEngineKind.PHONE
        else -> SpeechEngineKind.NONE
    }

    /** Calm voice was chosen and is there, but can't be used: the Voice screen says the phone's voice is speaking instead. */
    fun calmFellBack(f: EngineFacts): Boolean = f.preference == VoicePreference.CALM && f.calmDownloaded && calmBroken(f)

    /**
     * The version to store as Calm voice's last failure. A load still marked as in progress when the app starts means
     * the process died loading or first speaking (a native crash can't be caught), so it failed on this version.
     */
    fun brokenVersion(interruptedLoad: Boolean, storedBrokenVersion: Long?, appVersion: Long): Long? =
        if (interruptedLoad) appVersion else storedBrokenVersion

    /** Whether to show the one-time "no voice" note: there's no voice, and it hasn't been said since one last worked. */
    fun noteNoVoice(engine: SpeechEngineKind, alreadyNoted: Boolean): Boolean = engine == SpeechEngineKind.NONE && !alreadyNoted
}
