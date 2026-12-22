package app.calm.maps.data.trips

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** Reads and writes of the trip tables, small and plain so [InMemoryTripsDao] can stand in for Room in tests. */
@Dao
interface TripsDao {
    @Query("SELECT * FROM saved_trip ORDER BY updatedAt DESC")
    fun observeSaved(): Flow<List<SavedTripEntity>>

    @Upsert
    suspend fun upsertSaved(row: SavedTripEntity)

    @Query("DELETE FROM saved_trip WHERE id = :id")
    suspend fun deleteSaved(id: String)

    @Query("SELECT * FROM active_trip WHERE id = 0")
    suspend fun active(): ActiveTripEntity?

    @Upsert
    suspend fun upsertActive(row: ActiveTripEntity)

    @Query("DELETE FROM active_trip")
    suspend fun clearActive()
}
