package app.calm.maps.core.trip

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.geo.METRES_PER_DEGREE
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Home and Work's drive times (ADR 0007 amendment 2026-12-20 (2)): asked once, kept a while. */
class DriveTimeCacheTest {
    private val home = LatLng(-34.9285, 138.6007)
    private val here = LatLng(-34.9000, 138.6000)
    private val t0 = Instant.parse("2026-12-20T08:00:00Z")
    private val cache = DriveTimeCache()

    /** [p] moved [metres] north. */
    private fun north(p: LatLng, metres: Double) = LatLng(p.lat + metres / METRES_PER_DEGREE, p.lng)

    @Test
    fun nothingKnownMeansAsk() {
        assertEquals(DriveTimeLookup.Ask, cache.lookup(home, here, t0))
    }

    @Test
    fun anAnswerIsKeptForTenMinutes() {
        cache.store(home, here, 12, t0)
        assertEquals(DriveTimeLookup.Known(12), cache.lookup(home, here, t0.plus(Duration.ofMinutes(9))))
        assertEquals(DriveTimeLookup.Ask, cache.lookup(home, here, t0.plus(Duration.ofMinutes(11))))
    }

    @Test
    fun movingFarAsksAgainButAShortWayDoesNot() {
        cache.store(home, here, 12, t0)
        assertEquals(DriveTimeLookup.Known(12), cache.lookup(home, north(here, 400.0), t0))
        assertEquals(DriveTimeLookup.Ask, cache.lookup(home, north(here, 600.0), t0))
    }

    @Test
    fun aFailureIsKeptTooSoItIsNotAskedOnEveryVisit() {
        cache.store(home, here, null, t0)
        assertEquals(DriveTimeLookup.Known(null), cache.lookup(home, here, t0.plus(Duration.ofMinutes(5))))
    }

    @Test
    fun eachPlaceHasItsOwnTime() {
        val work = LatLng(-34.95, 138.55)
        cache.store(home, here, 12, t0)
        cache.store(work, here, 25, t0)
        assertEquals(DriveTimeLookup.Known(12), cache.lookup(home, here, t0))
        assertEquals(DriveTimeLookup.Known(25), cache.lookup(work, here, t0))
        // Home moved to another spot: its old time doesn't carry over.
        assertEquals(DriveTimeLookup.Ask, cache.lookup(north(home, 50.0), here, t0))
    }

    @Test
    fun closeToThePlaceThereIsNoTime() {
        assertEquals(DriveTimeLookup.TooClose, cache.lookup(home, north(home, 250.0), t0))
        assertEquals(DriveTimeLookup.Ask, cache.lookup(home, north(home, 350.0), t0))
    }

    @Test
    fun theStartStaysPutUntilThePhoneHasMovedFar() {
        assertNull(cache.startFor(null, null))
        assertEquals(here, cache.startFor(null, here))
        assertEquals(here, cache.startFor(here, north(here, 400.0)))
        assertEquals(north(here, 600.0), cache.startFor(here, north(here, 600.0)))
        // Losing the fix keeps the last start, so the time stays.
        assertEquals(here, cache.startFor(here, null))
    }
}
