package app.calm.maps.data.driving

import android.content.SharedPreferences
import app.calm.maps.core.driving.HotspotWindow
import app.calm.maps.core.geo.AuState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Which states' camera lists the phone downloads and shows. Only Victoria, the home state, to start with; the
 * Driving data screen adds others by hand, and a city download adds the states it touches (`DownloadCameras`). A small store for now; ADR 0004 decision 7 moves settings into Room later,
 * behind this same interface.
 */
interface DrivingSettings {
    val enabledStates: StateFlow<Set<AuState>>

    /** The user turns a state on or off (the Driving data screen). Either way it is theirs now, not a download's. */
    fun setStateEnabled(state: AuState, enabled: Boolean)

    /** States a city download turned on ([enableForDownload]), not the user; only these are turned off with it. */
    val autoStates: StateFlow<Set<AuState>>

    /** A city download needs [state]'s cameras: turns it on and marks it a download's, unless it was on already. */
    fun enableForDownload(state: AuState)

    /** The last download that needed [state] went: turns it off, but only if a download turned it on. */
    fun disableForDownload(state: AuState)

    /** Whether mobile camera sites raise alerts while driving (they draw on the map either way). On by default. */
    val mobileSiteAlerts: StateFlow<Boolean>

    fun setMobileSiteAlerts(on: Boolean)

    /**
     * How far back the hotspot layer looks for where mobile cameras were used (SA, ADR 0008 amendment): a site is
     * shaded and alerts only if used in it. 12 months by default.
     */
    val hotspotWindow: StateFlow<HotspotWindow>

    fun setHotspotWindow(window: HotspotWindow)

    /** Brings back every approved site where usage is known (SA), unused ones drawn faint and never alerting. Off by default. */
    val showAllApprovedSites: StateFlow<Boolean>

    fun setShowAllApprovedSites(on: Boolean)

    /** "Chime for cameras": a soft chime when a new camera chip appears (ADR 0008 amendment 2026-12-20 (3)). On by default. */
    val cameraChime: StateFlow<Boolean>

    fun setCameraChime(on: Boolean)

    /** "Say cameras out loud": the voice says "Camera ahead, 60" after the chime. Off by default. */
    val spokenCameraAlerts: StateFlow<Boolean>

    fun setSpokenCameraAlerts(on: Boolean)

    companion object {
        val DEFAULT_STATES: Set<AuState> = setOf(AuState.VIC)
        const val DEFAULT_CAMERA_CHIME = true
        const val DEFAULT_SPOKEN_CAMERA_ALERTS = false
    }
}

/** [DrivingSettings] in SharedPreferences: comma-separated strings of state codes. */
class SharedPreferencesDrivingSettings(private val prefs: SharedPreferences) : DrivingSettings {
    private val state = MutableStateFlow(read(KEY) ?: DrivingSettings.DEFAULT_STATES)
    override val enabledStates: StateFlow<Set<AuState>> = state.asStateFlow()
    private val auto = MutableStateFlow(read(KEY_AUTO).orEmpty())
    override val autoStates: StateFlow<Set<AuState>> = auto.asStateFlow()

    override fun setStateEnabled(state: AuState, enabled: Boolean) {
        StateSwitches.byHand(this.state, auto, state, enabled)
        save()
    }

    override fun enableForDownload(state: AuState) {
        StateSwitches.forDownload(this.state, auto, state)
        save()
    }

    override fun disableForDownload(state: AuState) {
        StateSwitches.downloadGone(this.state, auto, state)
        save()
    }

    private fun save() {
        prefs.edit()
            .putString(KEY, state.value.joinToString(",") { it.code })
            .putString(KEY_AUTO, auto.value.joinToString(",") { it.code })
            .apply()
    }

    private val mobile = MutableStateFlow(prefs.getBoolean(KEY_MOBILE_ALERTS, true))
    override val mobileSiteAlerts: StateFlow<Boolean> = mobile.asStateFlow()

    override fun setMobileSiteAlerts(on: Boolean) {
        mobile.value = on
        prefs.edit().putBoolean(KEY_MOBILE_ALERTS, on).apply()
    }

    private val window = MutableStateFlow(HotspotWindow.fromName(prefs.getString(KEY_WINDOW, null)) ?: HotspotWindow.DEFAULT)
    override val hotspotWindow: StateFlow<HotspotWindow> = window.asStateFlow()

    override fun setHotspotWindow(window: HotspotWindow) {
        this.window.value = window
        prefs.edit().putString(KEY_WINDOW, window.name).apply()
    }

    private val showAll = MutableStateFlow(prefs.getBoolean(KEY_SHOW_ALL, false))
    override val showAllApprovedSites: StateFlow<Boolean> = showAll.asStateFlow()

    override fun setShowAllApprovedSites(on: Boolean) {
        showAll.value = on
        prefs.edit().putBoolean(KEY_SHOW_ALL, on).apply()
    }

    private val chime = MutableStateFlow(prefs.getBoolean(KEY_CHIME, DrivingSettings.DEFAULT_CAMERA_CHIME))
    override val cameraChime: StateFlow<Boolean> = chime.asStateFlow()

    override fun setCameraChime(on: Boolean) {
        chime.value = on
        prefs.edit().putBoolean(KEY_CHIME, on).apply()
    }

    private val spoken = MutableStateFlow(prefs.getBoolean(KEY_SPOKEN, DrivingSettings.DEFAULT_SPOKEN_CAMERA_ALERTS))
    override val spokenCameraAlerts: StateFlow<Boolean> = spoken.asStateFlow()

    override fun setSpokenCameraAlerts(on: Boolean) {
        spoken.value = on
        prefs.edit().putBoolean(KEY_SPOKEN, on).apply()
    }

    private fun read(key: String): Set<AuState>? =
        prefs.getString(key, null)?.split(',')?.mapNotNull { AuState.fromCode(it) }?.toSet()

    private companion object {
        const val KEY = "cameraStates"
        const val KEY_AUTO = "cameraStatesFromDownloads"
        const val KEY_MOBILE_ALERTS = "mobileSiteAlerts"
        const val KEY_WINDOW = "hotspotWindow"
        const val KEY_SHOW_ALL = "showAllApprovedSites"
        const val KEY_CHIME = "cameraChime"
        const val KEY_SPOKEN = "spokenCameraAlerts"
    }
}

/** [DrivingSettings] for previews and tests. */
class InMemoryDrivingSettings(initial: Set<AuState> = DrivingSettings.DEFAULT_STATES) : DrivingSettings {
    private val state = MutableStateFlow(initial)
    override val enabledStates: StateFlow<Set<AuState>> = state.asStateFlow()

    private val auto = MutableStateFlow(emptySet<AuState>())
    override val autoStates: StateFlow<Set<AuState>> = auto.asStateFlow()

    override fun setStateEnabled(state: AuState, enabled: Boolean) = StateSwitches.byHand(this.state, auto, state, enabled)

    override fun enableForDownload(state: AuState) = StateSwitches.forDownload(this.state, auto, state)

    override fun disableForDownload(state: AuState) = StateSwitches.downloadGone(this.state, auto, state)

    private val mobile = MutableStateFlow(true)
    override val mobileSiteAlerts: StateFlow<Boolean> = mobile.asStateFlow()

    override fun setMobileSiteAlerts(on: Boolean) {
        mobile.value = on
    }

    private val window = MutableStateFlow(HotspotWindow.DEFAULT)
    override val hotspotWindow: StateFlow<HotspotWindow> = window.asStateFlow()

    override fun setHotspotWindow(window: HotspotWindow) {
        this.window.value = window
    }

    private val showAll = MutableStateFlow(false)
    override val showAllApprovedSites: StateFlow<Boolean> = showAll.asStateFlow()

    override fun setShowAllApprovedSites(on: Boolean) {
        showAll.value = on
    }

    private val chime = MutableStateFlow(DrivingSettings.DEFAULT_CAMERA_CHIME)
    override val cameraChime: StateFlow<Boolean> = chime.asStateFlow()

    override fun setCameraChime(on: Boolean) {
        chime.value = on
    }

    private val spoken = MutableStateFlow(DrivingSettings.DEFAULT_SPOKEN_CAMERA_ALERTS)
    override val spokenCameraAlerts: StateFlow<Boolean> = spoken.asStateFlow()

    override fun setSpokenCameraAlerts(on: Boolean) {
        spoken.value = on
    }
}

/** The rules both stores share for who turned a state on. */
private object StateSwitches {
    fun byHand(on: MutableStateFlow<Set<AuState>>, auto: MutableStateFlow<Set<AuState>>, state: AuState, enabled: Boolean) {
        on.update { if (enabled) it + state else it - state }
        auto.update { it - state }
    }

    fun forDownload(on: MutableStateFlow<Set<AuState>>, auto: MutableStateFlow<Set<AuState>>, state: AuState) {
        if (state in on.value) return
        on.update { it + state }
        auto.update { it + state }
    }

    fun downloadGone(on: MutableStateFlow<Set<AuState>>, auto: MutableStateFlow<Set<AuState>>, state: AuState) {
        if (state !in auto.value) return
        on.update { it - state }
        auto.update { it - state }
    }
}
