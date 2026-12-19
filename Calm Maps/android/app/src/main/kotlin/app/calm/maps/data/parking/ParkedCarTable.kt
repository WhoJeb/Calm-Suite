package app.calm.maps.data.parking

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/**
 * The one parked car (spec "Remember where I parked"): a single row, so a new save replaces the old one. Kept in its
 * own table rather than as a stored place, so it never shows up in recents, saved lists or search, and is never
 * pruned. [photo] is a file name under the app's `files/parking/` folder; [savedAt] is epoch milliseconds.
 */
@Entity(tableName = "parked_car")
data class ParkedCarEntity(
    @PrimaryKey val id: Int = ONLY,
    val lat: Double,
    val lon: Double,
    val note: String?,
    val photo: String?,
    /** A [ParkedBy] name. */
    val savedBy: String,
    val savedAt: Long,
) {
    companion object {
        const val ONLY = 1
    }
}

@Dao
interface ParkedCarDao {
    @Query("SELECT * FROM parked_car WHERE id = 1")
    fun observe(): Flow<ParkedCarEntity?>

    @Query("SELECT * FROM parked_car WHERE id = 1")
    suspend fun get(): ParkedCarEntity?

    @Upsert
    suspend fun upsert(car: ParkedCarEntity)

    @Query("DELETE FROM parked_car")
    suspend fun clear()
}

/**
 * Database version 4 adds the parked car's table ([ParkedCarEntity]) and nothing else, so it can sit beside other
 * tables' migrations. The statement is Room's own `createSql` (see `schemas/.../4.json`); `ParkedCarSchemaTest`
 * checks it still matches.
 */
object ParkedCarSchema {
    const val VERSION = 4

    val CREATE_STATEMENTS = listOf(
        "CREATE TABLE IF NOT EXISTS `parked_car` (`id` INTEGER NOT NULL, `lat` REAL NOT NULL, `lon` REAL NOT NULL, " +
            "`note` TEXT, `photo` TEXT, `savedBy` TEXT NOT NULL, `savedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
    )

    /** Version 3 (places, trips, city downloads) to 4: adds the parked car's table. */
    val MIGRATION_3_4 = object : Migration(VERSION - 1, VERSION) {
        override fun migrate(db: SupportSQLiteDatabase) {
            CREATE_STATEMENTS.forEach(db::execSQL)
        }
    }
}
