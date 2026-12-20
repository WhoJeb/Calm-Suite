package app.calm.maps.data.routing

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.trip.Route
import app.calm.maps.core.trip.TravelMode
import app.calm.maps.core.trip.Trip
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** Drive times on Home's chips: one route request, then the kept answer (ADR 0007 amendment 2026-12-20 (2)). */
class DriveTimesTest {
    private val clock = Clock.fixed(Instant.parse("2026-12-20T08:00:00Z"), ZoneId.of("Australia/Adelaide"))
    private val home = Place(LatLng(-34.9285, 138.6007), source = PlaceSource.GNAF, label = "Home")
    private val here = LatLng(-34.9000, 138.6000)

    private class Counting(private val fail: Boolean = false) : RouteProvider {
        val asked = mutableListOf<Pair<Trip, Boolean>>()
        override suspend fun routes(start: LatLng, trip: Trip, departure: LocalDateTime, choices: Boolean): List<Route> {
            asked += trip to choices
            if (fail) throw RoutingException("No signal")
            return FakeRouteProvider().routes(start, trip, departure, choices)
        }
    }

    @Test
    fun `one driving route is asked for, then the answer is kept`() = runTest {
        val router = Counting()
        val times = DriveTimes(router, clock)
        assertEquals(4, times.minutes(home, here))
        assertEquals(4, times.minutes(home, here))
        assertEquals(1, router.asked.size)
        val (trip, choices) = router.asked.single()
        assertEquals(home, trip.destination?.place)
        assertEquals(TravelMode.DRIVING, trip.mode)
        assertFalse(choices)
    }

    @Test
    fun `a failed route shows no time and isn't asked again straight away`() = runTest {
        val router = Counting(fail = true)
        val times = DriveTimes(router, clock)
        assertNull(times.minutes(home, here))
        assertNull(times.minutes(home, here))
        assertEquals(1, router.asked.size)
    }

    @Test
    fun `nothing is asked when you're almost there`() = runTest {
        val router = Counting()
        assertNull(DriveTimes(router, clock).minutes(home, LatLng(-34.9290, 138.6010)))
        assertEquals(0, router.asked.size)
    }
}
