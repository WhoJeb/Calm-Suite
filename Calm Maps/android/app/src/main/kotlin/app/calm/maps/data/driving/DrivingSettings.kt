package app.calm.maps.data.driving

import android.content.SharedPreferences
import app.calm.maps.core.geo.AuState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Which states' camera lists the phone downloads and shows. Only Victoria, the home state, to start with; the
 * Driving data screen adds others. A small store for now; ADR 0004 decision 7 moves settings into Room later,
 * behind this same interface.
 */
interface DrivingSettings {
    val enabledStates: StateFlow<Set<AuState>>

    fun setStateEnabled(state: AuState, enabled: Boolean)

    /** Whether mobile camera sites raise alerts while driving (they draw on the map either way). On by default. */
    val mobileSiteAlerts: StateFlow<Boolean>

    fun setMobileSiteAlerts(on: Boolean)

    companion object {
        val DEFAULT_STATES: Set<AuState> = setOf(AuState.VIC)
    }
}

/** [DrivingSettings] in SharedPreferences: one comma-separated string of state codes. */
class SharedPreferencesDrivingSettings(private val prefs: SharedPreferences) : DrivingSettings {
    private val state = MutableStateFlow(read())
    override val enabledStates: StateFlow<Set<AuState>> = state.asStateFlow()

    override fun setStateEnabled(state: AuState, enabled: Boolean) {
        this.state.update { if (enabled) it + state else it - state }
        prefs.edit().putString(KEY, this.state.value.joinToString(",") { it.code }).apply()
    }

    private val mobile = MutableStateFlow(prefs.getBoolean(KEY_MOBILE_ALERTS, true))
    override val mobileSiteAlerts: StateFlow<Boolean> = mobile.asStateFlow()

    override fun setMobileSiteAlerts(on: Boolean) {
        mobile.value = on
        prefs.edit().putBoolean(KEY_MOBILE_ALERTS, on).apply()
    }

    private fun read(): Set<AuState> =
        prefs.getString(KEY, null)?.split(',')?.mapNotNull { AuState.fromCode(it) }?.toSet() ?: DrivingSettings.DEFAULT_STATES

    private companion object {
        const val KEY = "cameraStates"
        const val KEY_MOBILE_ALERTS = "mobileSiteAlerts"
    }
}

/** [DrivingSettings] for previews and tests. */
class InMemoryDrivingSettings(initial: Set<AuState> = DrivingSettings.DEFAULT_STATES) : DrivingSettings {
    private val state = MutableStateFlow(initial)
    override val enabledStates: StateFlow<Set<AuState>> = state.asStateFlow()

    override fun setStateEnabled(state: AuState, enabled: Boolean) =
        this.state.update { if (enabled) it + state else it - state }

    private val mobile = MutableStateFlow(true)
    override val mobileSiteAlerts: StateFlow<Boolean> = mobile.asStateFlow()

    override fun setMobileSiteAlerts(on: Boolean) {
        mobile.value = on
    }
}
