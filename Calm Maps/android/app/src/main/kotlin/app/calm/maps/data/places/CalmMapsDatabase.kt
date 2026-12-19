package app.calm.maps.data.places

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import app.calm.maps.data.trips.ActiveTripEntity
import app.calm.maps.data.trips.SavedTripEntity
import app.calm.maps.data.trips.TripTablesMigration
import app.calm.maps.data.trips.TripsDao

/**
 * The app's one Room database (ADR 0004 decision 7). Places, lists, Home and Work, recents and the user's aliases
 * now; trips since version 2 ([TripTablesMigration]); camera lists and settings join it later as new tables (and a new
 * version with a migration).
 */
@Database(
    entities = [
        PlaceEntity::class, SavedListEntity::class, PlaceListEntity::class, PlaceRoleEntity::class, AliasEntity::class,
        SavedTripEntity::class, ActiveTripEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class CalmMapsDatabase : RoomDatabase() {
    abstract fun places(): PlacesDao

    abstract fun trips(): TripsDao

    companion object {
        private const val FILE = "calm-maps.db"

        fun open(context: Context): CalmMapsDatabase =
            Room.databaseBuilder(context.applicationContext, CalmMapsDatabase::class.java, FILE)
                .addMigrations(TripTablesMigration(1, 2))
                .build()
    }
}

/** The saved-places repository over Room: every write that touches more than one table runs in one transaction. */
fun CalmMapsDatabase.savedPlaces(clock: java.time.Clock): SavedPlacesRepository =
    StoredSavedPlacesRepository(places(), clock, transact = { block -> withTransaction { block() } })
