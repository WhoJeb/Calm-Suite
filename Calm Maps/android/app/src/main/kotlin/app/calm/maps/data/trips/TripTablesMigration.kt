package app.calm.maps.data.trips

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Adds the trip tables ([SavedTripEntity], [ActiveTripEntity]) to a database that has none. Self-contained: it only
 * creates these two tables, so it can sit beside other migrations to the same version. The SQL is Room's own, from
 * `app/schemas/.../2.json`.
 */
class TripTablesMigration(from: Int, to: Int) : Migration(from, to) {
    override fun migrate(db: SupportSQLiteDatabase) {
        CREATE.forEach(db::execSQL)
    }

    companion object {
        val CREATE = listOf(
            "CREATE TABLE IF NOT EXISTS `saved_trip` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `stops` TEXT NOT NULL, " +
                "`mode` TEXT NOT NULL, `avoid` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `active_trip` (`id` INTEGER NOT NULL, `stops` TEXT NOT NULL, `mode` TEXT NOT NULL, " +
                "`avoid` TEXT NOT NULL, `departure` TEXT, `name` TEXT, `driving` INTEGER NOT NULL, `reached` INTEGER NOT NULL, " +
                "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
    }
}
