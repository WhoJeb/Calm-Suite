package app.calm.maps.data.trips

import android.content.Context
import app.calm.maps.CalmMapsApplication
import app.calm.maps.core.trip.ActiveTrip
import app.calm.maps.core.trip.Trip
import app.calm.maps.data.places.CalmMapsDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.time.Clock
import java.util.UUID

/**
 * Saved trips and the one trip in progress (ADR 0007 decision 3), stored in Room. A saved trip keeps its stops, mode
 * and options, never its route: the route is asked for fresh when it is opened, because the map changes monthly.
 */
interface TripRepository {
    /** Saved trips, most recently saved first. */
    val saved: Flow<List<SavedTrip>>

    /** Saves [plan] as a new trip called [name] and returns it. */
    suspend fun save(name: String, plan: Trip): SavedTrip

    suspend fun delete(id: String)

    /** The trip in progress, if one was kept. */
    suspend fun active(): ActiveTrip?

    /** Keeps [active] as the trip in progress, or forgets it (null). */
    suspend fun setActive(active: ActiveTrip?)

    companion object {
        @Volatile private var shared: TripRepository? = null

        /** The process-wide repository over the app's Room database. */
        fun get(context: Context): TripRepository = shared ?: synchronized(this) {
            shared ?: run {
                val container = (context.applicationContext as CalmMapsApplication).container
                container.database.trips(container.clock)
            }.also { shared = it }
        }
    }
}

/** The trip repository over Room. */
fun CalmMapsDatabase.trips(clock: Clock): TripRepository = StoredTripRepository(trips(), clock)

/** [TripRepository] over a [TripsDao]: Room's in the app, [InMemoryTripsDao] in tests. */
class StoredTripRepository(private val dao: TripsDao, private val clock: Clock) : TripRepository {
    override val saved: Flow<List<SavedTrip>> = dao.observeSaved().map { rows -> rows.mapNotNull(TripRows::toSavedTrip) }

    override suspend fun save(name: String, plan: Trip): SavedTrip {
        val trimmed = name.trim().ifEmpty { "Trip" }
        val trip = SavedTrip(UUID.randomUUID().toString(), trimmed, plan.copy(name = trimmed, departure = null))
        dao.upsertSaved(TripRows.toEntity(trip, clock.instant()))
        return trip
    }

    override suspend fun delete(id: String) = dao.deleteSaved(id)

    override suspend fun active(): ActiveTrip? = dao.active()?.let(TripRows::toActiveTrip)

    override suspend fun setActive(active: ActiveTrip?) {
        if (active == null) dao.clearActive() else dao.upsertActive(TripRows.toEntity(active, clock.instant()))
    }
}

/** The trip tables kept in memory, for tests and previews. */
class InMemoryTripsDao : TripsDao {
    private val savedRows = MutableStateFlow<List<SavedTripEntity>>(emptyList())
    private var activeRow: ActiveTripEntity? = null

    override fun observeSaved(): Flow<List<SavedTripEntity>> = savedRows.map { rows -> rows.sortedByDescending { it.updatedAt } }

    override suspend fun upsertSaved(row: SavedTripEntity) = savedRows.update { rows -> rows.filterNot { it.id == row.id } + row }

    override suspend fun deleteSaved(id: String) = savedRows.update { rows -> rows.filterNot { it.id == id } }

    override suspend fun active(): ActiveTripEntity? = activeRow

    override suspend fun upsertActive(row: ActiveTripEntity) {
        activeRow = row
    }

    override suspend fun clearActive() {
        activeRow = null
    }
}
