package app.calm.calendar.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs

class SkyTest {
    private fun local(i: java.time.Instant, zone: String) = i.atZone(ZoneId.of(zone)).toLocalTime()

    private fun assertNear(expected: String, actual: LocalTime, minutes: Int = 3) {
        val diff = abs(Duration.between(LocalTime.parse(expected), actual).toMinutes())
        assertTrue("expected ~$expected, got $actual", diff <= minutes)
    }

    // Reference times from the NOAA solar calculator / timeanddate.com.

    @Test fun londonMidsummer() {
        val (rise, set) = Sun.riseSet(LocalDate.of(2024, 6, 21), 51.5074, -0.1278)!!
        assertNear("04:43", local(rise, "Europe/London"))
        assertNear("21:21", local(set, "Europe/London"))
    }

    @Test fun londonMidwinter() {
        val (rise, set) = Sun.riseSet(LocalDate.of(2024, 12, 21), 51.5074, -0.1278)!!
        assertNear("08:04", local(rise, "Europe/London"))
        assertNear("15:53", local(set, "Europe/London"))
    }

    @Test fun sydneyInDecemberAcrossTheUtcDateLine() {
        // Sydney's sunrise is on the previous UTC day: the local date must still be honoured.
        val (rise, set) = Sun.riseSet(LocalDate.of(2026, 12, 11), -33.87, 151.21)!!
        assertEquals(LocalDate.of(2026, 12, 11), rise.atZone(ZoneId.of("Australia/Sydney")).toLocalDate())
        assertNear("05:37", local(rise, "Australia/Sydney"))
        assertNear("19:58", local(set, "Australia/Sydney"))
    }

    @Test fun losAngelesWestOfGreenwich() {
        val (rise, set) = Sun.riseSet(LocalDate.of(2024, 3, 20), 34.05, -118.24)!!
        assertNear("06:58", local(rise, "America/Los_Angeles"))
        assertNear("19:07", local(set, "America/Los_Angeles"))
    }

    @Test fun equatorEquinoxIsAboutTwelveHours() {
        val (rise, set) = Sun.riseSet(LocalDate.of(2025, 3, 20), 0.0, 0.0)!!
        val len = Duration.between(rise, set).toMinutes()
        assertTrue("day length $len", len in 724..730) // 12 h + refraction/limb ≈ 12 h 07 m
    }

    @Test fun polarDayAndNight() {
        assertEquals(SunTimes.AlwaysDay, Sun.times(LocalDate.of(2025, 6, 21), 69.65, 18.96)) // Tromsø
        assertEquals(SunTimes.AlwaysNight, Sun.times(LocalDate.of(2025, 12, 21), 69.65, 18.96))
        assertNull(Sun.riseSet(LocalDate.of(2025, 12, 21), 69.65, 18.96))
        assertEquals(SunTimes.AlwaysNight, Sun.times(LocalDate.of(2025, 6, 21), -77.85, 166.67)) // McMurdo
    }

    @Test fun placeFromTimeZone() {
        val syd = SkyPlaces.forZone(ZoneId.of("Australia/Sydney"))
        assertEquals("Sydney", syd.city)
        assertTrue(syd.latitude < -33 && syd.longitude > 151)
        assertTrue("table should cover ~50+ zones", SkyPlaces.size >= 50)
        for (id in listOf("Pacific/Auckland", "Asia/Tokyo", "Europe/Berlin", "America/New_York", "Asia/Kolkata")) {
            assertTrue(id, SkyPlaces.forZone(ZoneId.of(id)).city != null)
        }
    }

    @Test fun unknownZoneFallsBackToEquatorAtItsOffset() {
        val p = SkyPlaces.forZone(ZoneId.of("Etc/GMT-3")) // UTC+3
        assertNull(p.city)
        assertEquals(0.0, p.latitude, 0.0)
        assertEquals(45.0, p.longitude, 0.001)
        assertEquals(-75.0, SkyPlaces.forZone(ZoneId.of("Etc/GMT+5")).longitude, 0.001)
    }

    @Test fun stopsFollowTheDay() {
        val rise = 6 * 60.0
        val set = 20 * 60.0
        val s = Sky.stops(rise, set)
        // Ordered, covering the whole day.
        assertTrue(s.zipWithNext().all { (a, b) -> a.minute <= b.minute })
        assertTrue(s.first().minute <= 0 && s.last().minute >= Sky.DAY_MINUTES)
        fun phase(min: Double) = Sky.at(s, min)
        assertEquals(SkyPhase.NIGHT, phase(3 * 60.0).first)
        assertEquals(SkyPhase.NIGHT, phase(rise - 45).second) // still night 45 min before sunrise
        assertEquals(SkyPhase.DAWN, phase(rise).second) // dawn at sunrise
        assertEquals(SkyPhase.DAY, phase(rise + 60).second) // day an hour after
        assertEquals(SkyPhase.DAY to SkyPhase.DAY, phase(13 * 60.0).let { it.first to it.second })
        assertEquals(SkyPhase.GOLDEN, phase(set - 90).second) // golden 1.5 h before sunset
        assertEquals(SkyPhase.DUSK, phase(set).second)
        assertEquals(SkyPhase.NIGHT, phase(set + 45).second)
        assertEquals(SkyPhase.NIGHT to SkyPhase.NIGHT, phase(23 * 60.0).let { it.first to it.second })
        // Blends between phases: halfway between sunrise and an hour after is half dawn, half day.
        val (a, b, f) = phase(rise + 30)
        assertEquals(SkyPhase.DAWN, a); assertEquals(SkyPhase.DAY, b); assertEquals(0.5, f, 1e-9)
    }

    @Test fun shortWinterDayKeepsStopsInOrder() {
        val s = Sky.stops(10 * 60.0, 13 * 60.0) // a three-hour day
        assertTrue(s.zipWithNext().all { (a, b) -> a.minute <= b.minute })
        assertEquals(listOf(SkyPhase.NIGHT, SkyPhase.NIGHT, SkyPhase.DAWN, SkyPhase.DAY, SkyPhase.DAY, SkyPhase.GOLDEN, SkyPhase.DUSK, SkyPhase.NIGHT, SkyPhase.NIGHT), s.map { it.phase })
    }

    @Test fun stopsNearMidnightStillCoverTheDay() {
        val s = Sky.stops(20.0, 23 * 60.0 + 50) // sunrise 00:20, sunset 23:50
        assertTrue(s.first().minute <= 0 && s.last().minute >= Sky.DAY_MINUTES)
        assertTrue(s.zipWithNext().all { (a, b) -> a.minute <= b.minute })
    }

    @Test fun forDayUsesTheZonesCity() {
        val d = Sky.forDay(LocalDate.of(2026, 12, 11), ZoneId.of("Australia/Sydney"))
        assertEquals("Sydney", d.place.city)
        assertNear("19:58", d.sunset!!)
        assertNear("05:37", d.sunrise!!)
        val polar = Sky.forDay(LocalDate.of(2025, 6, 21), ZoneId.of("Atlantic/Reykjavik"))
        assertTrue(polar.sunrise != null) // Reykjavík is just south of the Arctic circle
    }
}
