package app.calm.maps.data.parking

import app.calm.maps.core.geo.LatLng
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/** One parked car at a time: a new save replaces the old spot, its note and its photo. */
class ParkingRepositoryTest {
    @get:Rule val folder = TemporaryFolder()

    private class OneRowDao : ParkedCarDao {
        val row = MutableStateFlow<ParkedCarEntity?>(null)
        override fun observe() = row
        override suspend fun get() = row.value
        override suspend fun upsert(car: ParkedCarEntity) { row.value = car }
        override suspend fun clear() { row.value = null }
    }

    private val now = Instant.parse("2026-12-19T03:00:00Z")
    private val clock = Clock.fixed(now, ZoneId.of("UTC"))
    private val level3 = LatLng(-37.8102, 144.9628)
    private val home = LatLng(-37.7700, 144.9600)

    private fun repository() = ParkingRepository(OneRowDao(), clock, folder.root)

    @Test
    fun aSavedSpotKeepsItsNoteAndPhoto() = runTest {
        val parking = repository()
        parking.save(level3, ParkedBy.DRIVE_END)
        parking.setNote("  Level 3, bay 35 ")
        val photo = parking.newPhotoFile().apply { writeText("jpeg") }
        parking.setPhoto(photo.name)
        assertEquals(ParkedCar(level3, "Level 3, bay 35", photo.name, now, ParkedBy.DRIVE_END), parking.car.first())
    }

    @Test
    fun aNewSaveReplacesTheOldSpotAndLetsItsPhotoGo() = runTest {
        val parking = repository()
        parking.save(level3, ParkedBy.DRIVE_END)
        parking.setNote("Level 3, bay 35")
        val photo = parking.newPhotoFile().apply { writeText("jpeg") }
        parking.setPhoto(photo.name)

        parking.save(home, ParkedBy.BLUETOOTH)
        assertEquals(ParkedCar(home, null, null, now, ParkedBy.BLUETOOTH), parking.car.first())
        assertFalse(photo.exists())
    }

    @Test
    fun clearingForgetsTheSpotAndItsPhoto() = runTest {
        val parking = repository()
        parking.save(level3, ParkedBy.DRIVE_END)
        val photo = parking.newPhotoFile().apply { writeText("jpeg") }
        parking.setPhoto(photo.name)
        parking.clear()
        assertNull(parking.car.first())
        assertFalse(photo.exists())
        assertTrue(folder.root.exists())
    }
}
