package app.calm.maps.drivermode

import android.content.Context
import app.calm.maps.core.drivermode.GradeScale
import app.calm.maps.core.drivermode.RoutePace
import app.calm.maps.core.drivermode.RoutePaceState
import app.calm.maps.core.drivermode.ShownCall
import app.calm.maps.core.trip.GpsFix
import app.calm.maps.core.trip.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext

/**
 * Pace notes on a road route (ADR 0009 amendment 2026-12-19): an extra voice layer over the normal drive
 * ([app.calm.maps.service.ActiveDrive]), which keeps rerouting, the speed ring, camera alerts and arrival. Switched
 * on from the route preview, the navigation screen or Driver mode's "Your route to …"; it stays on until the drive
 * ends. The drive runs [follow] for as long as it lasts and speaks what it hands back, merged with its own turn
 * prompts by `:core`'s VoiceMerge.
 *
 * Main thread only.
 */
object RoutePacing {
    private val onFlow = MutableStateFlow(false)
    val on: StateFlow<Boolean> = onFlow.asStateFlow()

    private val nextFlow = MutableStateFlow<List<ShownCall>>(emptyList())
    /** The next two calls while on, for the navigation screen. */
    val next: StateFlow<List<ShownCall>> = nextFlow.asStateFlow()

    fun set(on: Boolean) {
        onFlow.value = on
        if (!on) nextFlow.value = emptyList()
    }

    /** Whether the one-time road note ("calls describe the road's shape, not a safe speed") has been shown. */
    fun roadNoteSeen(context: Context): Boolean = prefs(context).getBoolean(KEY_ROAD_NOTE, false)

    fun markRoadNoteSeen(context: Context) {
        prefs(context).edit().putBoolean(KEY_ROAD_NOTE, true).apply()
    }

    /**
     * Follows the drive's [routes] (the current one, changing on a reroute) and [fixes] while pace notes are on,
     * handing each line to [say]. A reroute carries on from where the car is, without repeating a call already said.
     * Runs until cancelled.
     */
    suspend fun follow(routes: StateFlow<Route>, fixes: Flow<GpsFix>, scale: () -> GradeScale, say: (String) -> Unit) {
        var pace: RoutePace? = null
        var state: RoutePaceState? = null
        combine(onFlow, routes, ::Pair).collectLatest { (on, route) ->
            if (!on) {
                pace = null
                state = null
                nextFlow.value = emptyList()
                return@collectLatest
            }
            val old = pace
            val oldState = state
            // Finding the corners of a long route takes a moment; not on the main thread.
            val (fresh, freshState) = withContext(Dispatchers.Default) {
                when {
                    old != null && oldState != null && old.route === route -> old to oldState
                    old != null && oldState != null -> old.rerouted(route, oldState)
                    else -> RoutePace(route, scale()).let { it to it.start }
                }
            }
            pace = fresh
            state = freshState
            fixes.collect { fix ->
                val step = fresh.step(state ?: fresh.start, fix)
                state = step.state
                nextFlow.value = step.next
                step.say?.let(say)
            }
        }
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("drivermode", Context.MODE_PRIVATE)

    private const val KEY_ROAD_NOTE = "roadNoteSeen"
}
