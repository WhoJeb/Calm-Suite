package app.calm.maps.data.settings

import android.content.Context
import android.content.SharedPreferences
import app.calm.maps.core.geo.AuState
import app.calm.maps.core.geo.HomeState
import app.calm.maps.core.geo.HomeStateRule
import app.calm.maps.core.geo.HomeStateSource
import app.calm.maps.core.geo.LatLng
import app.calm.maps.data.location.LocationSource
import app.calm.maps.data.offline.AreaStates
import app.calm.maps.data.offline.CityDownloads
import app.calm.maps.data.offline.CityWithParts
import app.calm.maps.data.places.SavedPlacesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch

/**
 * The home state (ADR 0005 amendment 2026-12-20 (2)), worked out by `:core` [HomeStateRule] from the user's choice,
 * Home's saved place, the phone's position and the city downloads, and kept in shared preferences so it holds from
 * one launch to the next. Null while nothing says where home is: nothing is assumed.
 *
 * It reads only fixes the app already has ([LocationSource.latest], and the phone's last known fix at start); it never
 * asks for location itself.
 */
class HomeStates private constructor(private val prefs: SharedPreferences) {
    private val chosenState = MutableStateFlow(AuState.fromCode(prefs.getString(KEY_CHOSEN, null)))

    /** The state the user picked, or null for "work it out". */
    val chosen: StateFlow<AuState?> = chosenState.asStateFlow()

    private val currentState = MutableStateFlow(readStored())

    /** The home state now, and where it came from; null when unknown. */
    val current: StateFlow<HomeState?> = currentState.asStateFlow()

    @Volatile private var inputs = Inputs(null, null, emptyList())
    private var started = false

    /** The user picks a state, or null to go back to working it out. */
    fun choose(state: AuState?) {
        chosenState.value = state
        prefs.edit().putString(KEY_CHOSEN, state?.code).apply()
        decide()
    }

    /** Watches Home, the phone's fixes and the downloads for as long as the process lives. Once is enough. */
    @Synchronized
    fun start(home: Flow<LatLng?>, location: LocationSource, cities: Flow<List<CityWithParts>>) {
        if (started) return
        started = true
        val phone = location.latest
            .map { fix -> fix?.position?.let { stateAt(it) } }
            .onStart { emit(runCatching { location.lastKnown(maxAgeMillis = LAST_KNOWN_MAX_AGE) }.getOrNull()?.position?.let(::stateAt)) }
        // A city's centre says which state it is in (the oldest download first, as the DAO lists them).
        val downloads = cities.map { list -> list.mapNotNull { stateAt(it.city.area.center) } }
        scope.launch {
            combine(home.map { it?.let(::stateAt) }, phone, downloads) { h, p, d -> Inputs(h, p, d) }
                .distinctUntilChanged()
                .collect { inputs = it; decide() }
        }
    }

    @Synchronized
    private fun decide() {
        val next = HomeStateRule.decide(chosenState.value, inputs.homePlace, inputs.phone, inputs.downloads, currentState.value)
        if (next == currentState.value) return
        currentState.value = next
        prefs.edit().putString(KEY_STATE, next?.state?.code).putString(KEY_SOURCE, next?.source?.name).apply()
    }

    private fun readStored(): HomeState? {
        val state = AuState.fromCode(prefs.getString(KEY_STATE, null)) ?: return null
        val source = runCatching { HomeStateSource.valueOf(prefs.getString(KEY_SOURCE, null) ?: "") }.getOrNull() ?: return null
        return HomeState(state, source)
    }

    private data class Inputs(val homePlace: AuState?, val phone: AuState?, val downloads: List<AuState>)

    companion object {
        private const val KEY_CHOSEN = "chosen"
        private const val KEY_STATE = "state"
        private const val KEY_SOURCE = "source"

        /** The phone's own last known fix counts at start if it is under a day old. */
        private const val LAST_KNOWN_MAX_AGE = 24 * 60 * 60_000L

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        private fun stateAt(point: LatLng): AuState? = AreaStates.stateAt(point.lat, point.lng)

        @Volatile private var shared: HomeStates? = null

        fun get(context: Context): HomeStates = shared ?: synchronized(this) {
            shared ?: HomeStates(
                context.applicationContext.getSharedPreferences("calm_maps_home_state", Context.MODE_PRIVATE),
            ).also { shared = it }
        }

        /** Starts [get]'s watchers with the app's own sources: Home, the location source and the city downloads. */
        fun start(context: Context, location: LocationSource) {
            val app = context.applicationContext
            get(app).start(
                home = SavedPlacesRepository.get().home.map { it?.point },
                location = location,
                cities = CityDownloads.get(app).cities,
            )
        }
    }
}
