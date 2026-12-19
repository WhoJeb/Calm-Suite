package app.calm.maps.data.driving

import app.calm.maps.core.driving.AlertShape
import app.calm.maps.core.driving.AlertSource
import app.calm.maps.core.driving.AlertType
import app.calm.maps.core.geo.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class RbtMarkerRepositoryTest {
    @get:Rule val folder = TemporaryFolder()

    private var now = Instant.parse("2026-12-19T09:00:00Z")
    private val clock = object : Clock() {
        override fun instant(): Instant = now
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
    }
    private val file get() = File(folder.root, "rbt.json")
    private val here = LatLng(-37.8136, 144.9631)

    @Test
    fun oneTapMarksAnRbtFromYouHere() {
        val repo = RbtMarkerRepository(file, clock)
        repo.add(here)
        val marker = repo.markers.value.single()
        assertEquals(AlertType.RBT_MARKER, marker.type)
        assertEquals(AlertSource.YOU, marker.source)
        assertEquals(AlertShape.Point(here), marker.shape)
    }

    @Test
    fun markersAreKeptAcrossRestartsUntilTheyFadeOut() {
        RbtMarkerRepository(file, clock).add(here)
        now += Duration.ofHours(3)
        assertEquals(1, RbtMarkerRepository(file, clock).markers.value.size)
        now += Duration.ofHours(1) // four hours: faded out
        assertTrue(RbtMarkerRepository(file, clock).markers.value.isEmpty())
    }

    @Test
    fun pruneDropsFadedMarkers() {
        val repo = RbtMarkerRepository(file, clock)
        repo.add(here)
        now += Duration.ofHours(2)
        repo.add(LatLng(-37.9, 145.0))
        now += Duration.ofHours(2)
        repo.prune()
        assertEquals(1, repo.markers.value.size)
    }

    @Test
    fun aMarkerCanBeRemoved() {
        val repo = RbtMarkerRepository(file, clock)
        val marker = repo.add(here)
        repo.remove(marker.id)
        assertTrue(RbtMarkerRepository(file, clock).markers.value.isEmpty())
    }
}
