package app.calm.maps.data.offline

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Database version 3 adds the city download registry ([CityDownloadEntity], [CityPartEntity]) and nothing else, so
 * it can sit beside other tables' migrations. The statements are Room's own `createSql` for the two tables (see
 * `schemas/.../3.json`); `CityDownloadsSchemaTest` checks they still match.
 */
object CityDownloadsSchema {
    const val VERSION = 3

    val CREATE_STATEMENTS = listOf(
        "CREATE TABLE IF NOT EXISTS `city_download` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
            "`west` REAL NOT NULL, `south` REAL NOT NULL, `east` REAL NOT NULL, `north` REAL NOT NULL, " +
            "`maxZoom` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `city_part` (`cityId` TEXT NOT NULL, `part` TEXT NOT NULL, `state` TEXT NOT NULL, " +
            "`sizeBytes` INTEGER NOT NULL, `version` TEXT, `doneBytes` INTEGER NOT NULL, `totalBytes` INTEGER NOT NULL, " +
            "`error` TEXT, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`cityId`, `part`), " +
            "FOREIGN KEY(`cityId`) REFERENCES `city_download`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )

    /** Version 2 (places and trips) to 3: adds the two registry tables. */
    val MIGRATION_2_3 = object : Migration(VERSION - 1, VERSION) {
        override fun migrate(db: SupportSQLiteDatabase) {
            CREATE_STATEMENTS.forEach(db::execSQL)
        }
    }
}
