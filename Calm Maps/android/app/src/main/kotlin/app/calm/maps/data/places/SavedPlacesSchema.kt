package app.calm.maps.data.places

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Database version 5 adds `place.kept` ([PlaceEntity.kept], ADR 0006 amendment 2026-12-20): a place taken out of
 * its last list stays saved. The column starts false for every row, because lists, labels and notes keep places as
 * they did before; no row is touched or dropped. `SavedColumnMigrationTest` runs it on a version 4 database and
 * holds the result to Room's `schemas/.../5.json`.
 */
object SavedPlacesSchema {
    const val VERSION = 5

    val STATEMENTS = listOf(
        "ALTER TABLE `place` ADD COLUMN `kept` INTEGER NOT NULL DEFAULT 0",
    )

    /** Version 4 (places, trips, city downloads, the parked car) to 5: adds `place.kept`. */
    val MIGRATION_4_5 = object : Migration(VERSION - 1, VERSION) {
        override fun migrate(db: SupportSQLiteDatabase) {
            STATEMENTS.forEach(db::execSQL)
        }
    }
}
