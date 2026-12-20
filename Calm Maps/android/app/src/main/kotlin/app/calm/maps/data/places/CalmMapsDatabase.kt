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
import app.calm.maps.data.offline.CityDownloadEntity
import app.calm.maps.data.offline.CityDownloadsDao
import app.calm.maps.data.offline.CityDownloadsSchema
import app.calm.maps.data.offline.CityPartEntity
import app.calm.maps.data.parking.ParkedCarDao
import app.calm.maps.data.parking.ParkedCarEntity
import app.calm.maps.data.parking.ParkedCarSchema

/**
 * The app's one Room database (ADR 0004 decision 7). Places, lists, Home and Work, recents and the user's aliases
 * now; trips since version 2 ([TripTablesMigration]); the city download registry since version 3
 * ([CityDownloadsSchema]); the parked car since version 4 ([ParkedCarSchema]); `place.kept` since version 5
 * ([SavedPlacesSchema]); camera lists and settings join it later as new tables (and a new version with a migration).
 * Migrations only ever add: there is no destructive fallback, so saved places always survive an update.
 */
@Database(
    entities = [
        PlaceEntity::class, SavedListEntity::class, PlaceListEntity::class, PlaceRoleEntity::class, AliasEntity::class,
        SavedTripEntity::class, ActiveTripEntity::class,
        // Version 3: the city download registry (ADR 0005), migration in CityDownloadsSchema.
        CityDownloadEntity::class, CityPartEntity::class,
        // Version 4: the parked car (spec "Remember where I parked"), migration in ParkedCarSchema.
        ParkedCarEntity::class,
    ],
    // Version 5: `place.kept` (ADR 0006 amendment 2026-12-20), migration in SavedPlacesSchema.
    version = 5,
    exportSchema = true,
)
abstract class CalmMapsDatabase : RoomDatabase() {
    abstract fun places(): PlacesDao

    abstract fun trips(): TripsDao

    abstract fun cityDownloads(): CityDownloadsDao

    abstract fun parkedCar(): ParkedCarDao

    companion object {
        private const val FILE = "calm-maps.db"

        fun open(context: Context): CalmMapsDatabase =
            Room.databaseBuilder(context.applicationContext, CalmMapsDatabase::class.java, FILE)
                .addMigrations(
                    TripTablesMigration(1, 2), CityDownloadsSchema.MIGRATION_2_3, ParkedCarSchema.MIGRATION_3_4,
                    SavedPlacesSchema.MIGRATION_4_5,
                )
                .build()
    }
}

/** The saved-places repository over Room: every write that touches more than one table runs in one transaction. */
fun CalmMapsDatabase.savedPlaces(clock: java.time.Clock): SavedPlacesRepository =
    StoredSavedPlacesRepository(places(), clock, transact = { block -> withTransaction { block() } })
