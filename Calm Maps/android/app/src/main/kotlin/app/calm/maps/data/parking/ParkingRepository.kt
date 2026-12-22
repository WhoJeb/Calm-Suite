package app.calm.maps.data.parking

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.Clock
import java.time.Instant

/** What saved the spot: a drive ending at its destination, or the phone leaving the car's Bluetooth. */
enum class ParkedBy { DRIVE_END, BLUETOOTH }

/** The parked car: where, the user's note ("Level 3, bay 35"), a photo's file name, and when and how it was saved. */
data class ParkedCar(
    val point: LatLng,
    val note: String?,
    val photo: String?,
    val savedAt: Instant,
    val savedBy: ParkedBy,
) {
    /**
     * The car as a [Place], so it opens in the place card like any other spot (the card draws its car variant for
     * it, [isCar]). It is never stored as a place.
     */
    fun asPlace(): Place = Place(point = point, name = NAME, note = note, source = PlaceSource.USER, sourceId = SOURCE_ID)

    companion object {
        const val NAME = "Parked car"
        const val SOURCE_ID = "parked-car"

        /** Whether [place] is the parked car's card rather than a real place. */
        fun isCar(place: Place): Boolean = place.source == PlaceSource.USER && place.sourceId == SOURCE_ID && place.id == null
    }
}

/**
 * The one parked car, in Room ([ParkedCarDao]); its photo lives in [photos] (the app's `files/parking/`). A new save
 * replaces the old spot, note and photo; clearing forgets them. Writes are serialised.
 */
class ParkingRepository(
    private val dao: ParkedCarDao,
    private val clock: Clock,
    private val photos: File,
) {
    private val writes = Mutex()

    val car: Flow<ParkedCar?> = dao.observe().map { it?.let(::toCar) }.distinctUntilChanged()

    suspend fun current(): ParkedCar? = dao.get()?.let(::toCar)

    /** Parks the car at [point], replacing any spot saved before (and its note and photo). */
    suspend fun save(point: LatLng, by: ParkedBy) = writes.withLock {
        dao.get()?.photo?.let(::deletePhoto)
        dao.upsert(ParkedCarEntity(lat = point.lat, lon = point.lng, note = null, photo = null, savedBy = by.name, savedAt = clock.millis()))
    }

    /** The user's note; blank clears it. Nothing happens with no car parked. */
    suspend fun setNote(note: String?) = writes.withLock {
        val row = dao.get() ?: return@withLock
        dao.upsert(row.copy(note = note?.trim()?.ifEmpty { null }))
    }

    /** A file in [photos] for the camera to write the next photo into (the name is unique). */
    fun newPhotoFile(): File {
        photos.mkdirs()
        return File(photos, "car-${clock.millis()}-${System.nanoTime()}.jpg")
    }

    /** The photo taken into [fileName] (from [newPhotoFile]), replacing any earlier one; null removes it. */
    suspend fun setPhoto(fileName: String?) = writes.withLock {
        val row = dao.get()
        if (row == null) {
            fileName?.let(::deletePhoto)
            return@withLock
        }
        if (row.photo != null && row.photo != fileName) deletePhoto(row.photo)
        dao.upsert(row.copy(photo = fileName))
    }

    /** Deletes [fileName] from [photos] unless it is the car's photo (a photo the camera didn't finish). */
    suspend fun discard(fileName: String) = writes.withLock {
        if (dao.get()?.photo != fileName) deletePhoto(fileName)
    }

    /** The photo's file, if there is one. */
    fun photoFile(car: ParkedCar): File? = car.photo?.let { File(photos, it) }?.takeIf { it.exists() }

    /** Forgets the car and its photo ("Clear", or the next drive starting elsewhere). */
    suspend fun clear() = writes.withLock {
        dao.get()?.photo?.let(::deletePhoto)
        dao.clear()
    }

    private fun deletePhoto(name: String) {
        File(photos, name).takeIf { it.parentFile == photos }?.delete()
    }

    private fun toCar(row: ParkedCarEntity) = ParkedCar(
        point = LatLng(row.lat, row.lon),
        note = row.note,
        photo = row.photo,
        savedAt = Instant.ofEpochMilli(row.savedAt),
        savedBy = ParkedBy.entries.firstOrNull { it.name == row.savedBy } ?: ParkedBy.DRIVE_END,
    )
}
