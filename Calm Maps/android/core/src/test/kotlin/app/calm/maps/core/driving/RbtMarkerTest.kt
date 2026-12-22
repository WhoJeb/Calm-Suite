package app.calm.maps.core.driving

import app.calm.maps.core.geo.LatLng
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RbtMarkerTest {

    private val seenAt = Instant.parse("2026-12-19T09:00:00Z")
    private val place = LatLng(-37.8136, 144.9631)

    @Test
    fun aMarkerIsAnAlertFromYouKeptOnThePhone() {
        val marker = rbtMarker(id = "rbt-1", at = place, seenAt = seenAt)
        assertEquals(AlertType.RBT_MARKER, marker.type)
        assertEquals(AlertShape.Point(place), marker.shape)
        assertEquals(AlertSource.YOU, marker.source)
        assertEquals(Licence.YOURS, marker.licence)
        assertEquals(seenAt, marker.fetchedAt)
    }

    @Test
    fun itLastsFourHoursByDefault() {
        assertEquals(Duration.ofHours(4), RBT_MARKER_LIFETIME)
        val marker = rbtMarker("rbt-1", place, seenAt)
        assertTrue(marker.validity.isValidAt(seenAt + Duration.ofHours(3)))
        assertFalse(marker.validity.isValidAt(seenAt + Duration.ofHours(4)))
        assertFalse(isRbtMarkerExpired(marker, seenAt + Duration.ofHours(3)))
        assertTrue(isRbtMarkerExpired(marker, seenAt + Duration.ofHours(4)))
    }

    @Test
    fun itFadesEvenlyFromFullToNothing() {
        val marker = rbtMarker("rbt-1", place, seenAt)
        assertEquals(1.0, rbtMarkerOpacity(marker, seenAt), 1e-9)
        assertEquals(0.5, rbtMarkerOpacity(marker, seenAt + Duration.ofHours(2)), 1e-9)
        assertEquals(0.25, rbtMarkerOpacity(marker, seenAt + Duration.ofHours(3)), 1e-9)
        assertEquals(0.0, rbtMarkerOpacity(marker, seenAt + Duration.ofHours(5)), 1e-9)
    }

    @Test
    fun aCustomLifetimeIsHonoured() {
        val marker = rbtMarker("rbt-1", place, seenAt, lifetime = Duration.ofHours(2))
        assertEquals(0.5, rbtMarkerOpacity(marker, seenAt + Duration.ofHours(1)), 1e-9)
        assertTrue(isRbtMarkerExpired(marker, seenAt + Duration.ofHours(2)))
    }
}
