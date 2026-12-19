package app.calm.maps.data.offline

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Upsert
import app.calm.maps.core.offline.Bbox
import kotlinx.coroutines.flow.Flow

/*
 * The city download registry (GLOSSARY "City download", ADR 0005): one row per download, and one row per part of it.
 * The files themselves live in `noBackupFilesDir/cities/<id>/` ([OfflineFiles]); these rows say what's there and how
 * far each part has got. Times are epoch milliseconds.
 */

/** One city download: its name and area. [updatedAt] is when its map last finished downloading (0 before then). */
@Entity(tableName = "city_download")
data class CityDownloadEntity(
    @PrimaryKey val id: String,
    val name: String,
    /** `listed` (a preset or a searched place) or `drawn` (what was on screen), as ADR 0005's manifest says. */
    val kind: String,
    val west: Double,
    val south: Double,
    val east: Double,
    val north: Double,
    /** The deepest zoom of the map part (15: the Protomaps build's own deepest). */
    val maxZoom: Int,
    val createdAt: Long,
    val updatedAt: Long,
) {
    val area: Bbox get() = Bbox(west, south, east, north)
}

/** The parts a city download holds (ADR 0005 decision 1). Search and addresses come from the index builder. */
enum class CityPart { MAP, SEARCH, ADDRESSES, ROUTES }

/** Where one part of one download is. */
enum class PartState {
    /** Nothing built yet, and nothing will be until a builder for it exists. */
    NOT_STARTED,

    /** Waiting for Wi-Fi (or any network, with mobile data allowed) and storage. */
    QUEUED,
    RUNNING,
    READY,
    FAILED,
}

/**
 * One part of a download: its state, size on the phone and version (for the map, the Protomaps build date it was cut
 * from). [doneBytes] of [totalBytes] is the progress while it runs; [sizeBytes] is the finished size.
 */
@Entity(
    tableName = "city_part",
    primaryKeys = ["cityId", "part"],
    foreignKeys = [
        ForeignKey(entity = CityDownloadEntity::class, parentColumns = ["id"], childColumns = ["cityId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class CityPartEntity(
    val cityId: String,
    val part: CityPart,
    val state: PartState,
    val sizeBytes: Long,
    val version: String?,
    val doneBytes: Long,
    val totalBytes: Long,
    /** Why it failed, in words for the downloads screen. */
    val error: String?,
    val updatedAt: Long,
)

/** A download with all its parts. */
data class CityWithParts(
    @Embedded val city: CityDownloadEntity,
    @Relation(parentColumn = "id", entityColumn = "cityId") val parts: List<CityPartEntity>,
) {
    fun part(part: CityPart): CityPartEntity? = parts.firstOrNull { it.part == part }
    val totalSize: Long get() = parts.sumOf { it.sizeBytes }
}

@Dao
interface CityDownloadsDao {
    @Transaction
    @Query("SELECT * FROM city_download ORDER BY createdAt")
    fun observeCities(): Flow<List<CityWithParts>>

    @Transaction
    @Query("SELECT * FROM city_download ORDER BY createdAt")
    suspend fun allCities(): List<CityWithParts>

    @Transaction
    @Query("SELECT * FROM city_download WHERE id = :id")
    suspend fun city(id: String): CityWithParts?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCity(city: CityDownloadEntity)

    @Query("UPDATE city_download SET updatedAt = :updatedAt WHERE id = :id")
    suspend fun setUpdatedAt(id: String, updatedAt: Long)

    @Query("DELETE FROM city_download WHERE id = :id")
    suspend fun deleteCity(id: String)

    @Upsert
    suspend fun upsertPart(part: CityPartEntity)

    @Query(
        "UPDATE city_part SET state = :state, doneBytes = :doneBytes, totalBytes = :totalBytes, error = :error, " +
            "updatedAt = :now WHERE cityId = :cityId AND part = :part",
    )
    suspend fun setProgress(cityId: String, part: CityPart, state: PartState, doneBytes: Long, totalBytes: Long, error: String?, now: Long)
}
