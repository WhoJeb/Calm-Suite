package app.calm.maps.data.trips

import android.content.Context
import app.calm.maps.core.trip.ActiveTrip
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.Trip
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The trip in progress for the whole app: the plan on the route preview, then the drive. It lives outside the screens
 * so the plan survives Search opening on top to pick a stop, and every change is written to Room ([TripRepository])
 * so backing out by accident or the app being closed can bring it back with "Resume trip?" (ADR 0007 decision 3).
 *
 * One writer: whatever the latest state is gets written, so the stored trip never lags behind or goes back in time.
 */
class TripPlanner(
    private val repository: TripRepository,
    scope: CoroutineScope,
    io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val activeFlow = MutableStateFlow<ActiveTrip?>(null)

    /** The trip in progress, planned or driven; null when there is none. */
    val active: StateFlow<ActiveTrip?> = activeFlow.asStateFlow()

    /** The trip Home offers back with "Resume trip?" ([ActiveTrip.worthResuming]). */
    val resumable: StateFlow<ActiveTrip?> = activeFlow.map { it?.takeIf(ActiveTrip::worthResuming) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** Which route preview the plan belongs to: the same one coming back keeps it; another starts afresh. */
    private var owner: Any? = null

    init {
        scope.launch(io) {
            // What was kept last time, unless something has started since.
            val stored = runCatching { repository.active() }.getOrNull()
            activeFlow.update { it ?: stored }
            activeFlow.collectLatest { latest -> runCatching { repository.setActive(latest) } }
        }
    }

    /**
     * The plan for the route preview [owner]: the one it was editing if it is coming back (from picking a stop),
     * else [initial] begun afresh, replacing any other trip in progress.
     */
    fun open(owner: Any, initial: () -> Trip): Trip {
        val current = activeFlow.value
        if (owner === this.owner && current != null && !current.driving) return current.trip
        this.owner = owner
        val plan = initial()
        activeFlow.value = ActiveTrip(plan, driving = false)
        return plan
    }

    /** Changes the plan being edited (reorder, reverse, mode, a new fix). Nothing happens while driving. */
    fun edit(change: (Trip) -> Trip) = activeFlow.update { active ->
        if (active == null || active.driving) active else active.copy(trip = change(active.trip))
    }

    /** "+ Stop" in search: [stop] joins the plan just before the destination. */
    fun addStop(stop: Stop) = edit { it.addStop(stop) }

    /** A drive of [trip] (the stops after the start) has begun. Starting the same drive again keeps its progress. */
    fun driving(trip: Trip) = activeFlow.update { active ->
        if (active != null && active.driving && active.trip == trip) active else ActiveTrip(trip, driving = true)
    }

    /** The drive passed one of its stops along the way. */
    fun reachedStop() = activeFlow.update { active ->
        if (active == null || !active.driving) active else active.copy(reached = active.reached + 1)
    }

    /** The trip is over (arrived) or turned down ("Resume trip?" closed): nothing is offered back. */
    fun finish() {
        owner = null
        activeFlow.value = null
    }

    companion object {
        @Volatile private var shared: TripPlanner? = null

        fun get(context: Context): TripPlanner = shared ?: synchronized(this) {
            shared ?: TripPlanner(TripRepository.get(context), CoroutineScope(SupervisorJob() + Dispatchers.Default))
                .also { shared = it }
        }
    }
}
