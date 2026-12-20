package app.calm.maps.data.speech

import android.content.Context
import android.content.SharedPreferences
import app.calm.maps.BuildConfig
import app.calm.maps.core.speech.EngineChoice
import app.calm.maps.core.speech.EngineFacts
import app.calm.maps.core.speech.VoiceLevel
import app.calm.maps.core.speech.VoicePack
import app.calm.maps.core.speech.VoicePacks
import app.calm.maps.core.speech.VoicePreference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * The voice's settings (ADR 0010 decisions 6, 7, 9 and 10), in SharedPreferences: which voice speaks, which Calm voice
 * is chosen, the voice level, and whether Calm voice failed on this app version. One per app.
 */
class VoiceSettings private constructor(private val prefs: SharedPreferences, noBackup: File) {
    private val appVersion = BuildConfig.VERSION_CODE.toLong()

    /** Present while Calm voice does native work; holds the process id that wrote it. */
    private val busyMark = File(noBackup, "voices/calm-voice-busy")

    private val levelFlow = MutableStateFlow(VoiceLevel.fromStored(prefs.getString(KEY_LEVEL, null)))
    /** How much the voice says, for drives and Driver mode alike. */
    val level: StateFlow<VoiceLevel> = levelFlow.asStateFlow()

    private val packFlow = MutableStateFlow(VoicePacks.byId(prefs.getString(KEY_PACK, null)) ?: VoicePacks.DEFAULT)
    /** The Calm voice chosen (downloaded or not). */
    val pack: StateFlow<VoicePack> = packFlow.asStateFlow()

    private val brokenFlow = MutableStateFlow(readBroken())
    /** The app version Calm voice last failed on, if any. */
    val calmBrokenOnVersion: StateFlow<Long?> = brokenFlow.asStateFlow()

    private val storedPreference = MutableStateFlow(prefs.getString(KEY_PREFERENCE, null))
    /** The voice the user chose, as stored (null: never chosen); resolve it with [preferenceFor]. */
    val preferenceChoice: StateFlow<String?> = storedPreference.asStateFlow()

    /** The choice, now that it's known whether the chosen Calm voice is downloaded. */
    fun preferenceFor(calmDownloaded: Boolean): VoicePreference = VoicePreference.fromStored(storedPreference.value, calmDownloaded)

    fun setPreference(preference: VoicePreference) {
        prefs.edit().putString(KEY_PREFERENCE, preference.name).apply()
        storedPreference.value = preference.name
    }

    fun setLevel(level: VoiceLevel) {
        prefs.edit().putString(KEY_LEVEL, level.name).apply()
        levelFlow.value = level
    }

    /** The mute button: All → Important → Off → All. Returns the new level. */
    fun cycleLevel(): VoiceLevel = level.value.next().also(::setLevel)

    fun choosePack(pack: VoicePack) {
        prefs.edit().putString(KEY_PACK, pack.id).apply()
        packFlow.value = pack
    }

    fun facts(calmDownloaded: Boolean, phoneVoiceWorks: Boolean) = EngineFacts(
        preference = preferenceFor(calmDownloaded),
        calmDownloaded = calmDownloaded,
        calmBrokenOnVersion = brokenFlow.value,
        appVersion = appVersion,
        phoneVoiceWorks = phoneVoiceWorks,
    )

    /** Calm voice failed on this version: the phone's voice speaks until the app updates (or "Try again"). */
    fun markCalmBroken() {
        prefs.edit().putLong(KEY_BROKEN, appVersion).apply()
        brokenFlow.value = appVersion
    }

    /** "Try Calm voice again" on the Voice screen. */
    fun clearCalmBroken() {
        prefs.edit().remove(KEY_BROKEN).apply()
        brokenFlow.value = null
    }

    /** Calm voice is starting native work (true) or has finished it (false). */
    fun calmBusy(busy: Boolean) {
        runCatching {
            if (busy) {
                busyMark.parentFile?.mkdirs()
                busyMark.writeText(android.os.Process.myPid().toString())
            } else {
                busyMark.delete()
            }
        }
    }

    var noVoiceNoted: Boolean
        get() = prefs.getBoolean(KEY_NO_VOICE_NOTED, false)
        set(value) {
            if (value != noVoiceNoted) prefs.edit().putBoolean(KEY_NO_VOICE_NOTED, value).apply()
        }

    /** A busy mark left by another process means it died mid-way: Calm voice failed on this version. */
    private fun readBroken(): Long? {
        val stored = if (prefs.contains(KEY_BROKEN)) prefs.getLong(KEY_BROKEN, 0) else null
        val mark = runCatching { busyMark.takeIf { it.exists() }?.readText()?.trim() }.getOrNull()
        val interrupted = mark != null && mark != android.os.Process.myPid().toString()
        val broken = EngineChoice.brokenVersion(interrupted, stored, appVersion)
        if (interrupted) {
            busyMark.delete()
            broken?.let { prefs.edit().putLong(KEY_BROKEN, it).apply() }
        }
        return broken
    }

    companion object {
        private const val PREFS = "calm_maps_voice"
        private const val KEY_LEVEL = "level"
        private const val KEY_PACK = "pack"
        private const val KEY_PREFERENCE = "preference"
        private const val KEY_BROKEN = "calm_broken_on_version"
        private const val KEY_NO_VOICE_NOTED = "no_voice_noted"

        @Volatile private var instance: VoiceSettings? = null

        fun get(context: Context): VoiceSettings = instance ?: synchronized(this) {
            instance ?: context.applicationContext.let { app ->
                VoiceSettings(app.getSharedPreferences(PREFS, Context.MODE_PRIVATE), app.noBackupFilesDir)
            }.also { instance = it }
        }
    }
}
