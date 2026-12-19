package app.calm.maps.core.trip

import java.time.DayOfWeek
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.SUNDAY
import java.time.DayOfWeek.THURSDAY
import java.time.DayOfWeek.WEDNESDAY
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PeakHourProfileTest {
    private fun factor(road: RoadClass, area: AreaKind, day: DayOfWeek, time: String) =
        PeakHourProfile.speedFactor(road, area, day, LocalTime.parse(time))

    @Test
    fun cbdRoadsAreSlowestInTheWeekdayPeaks() {
        val cbdMorning = factor(RoadClass.ARTERIAL, AreaKind.CBD, MONDAY, "08:00")
        val arterialMorning = factor(RoadClass.ARTERIAL, AreaKind.OTHER, MONDAY, "08:00")
        assertTrue(cbdMorning < 1.0)
        assertTrue(cbdMorning <= arterialMorning)
        assertTrue(factor(RoadClass.ARTERIAL, AreaKind.CBD, THURSDAY, "17:15") < 1.0)
    }

    @Test
    fun arterialsAreSlowerInBothPeaks() {
        assertTrue(factor(RoadClass.ARTERIAL, AreaKind.OTHER, WEDNESDAY, "08:00") < 1.0)
        assertTrue(factor(RoadClass.ARTERIAL, AreaKind.OTHER, WEDNESDAY, "17:00") < 1.0)
    }

    @Test
    fun motorwaysAreABitSlowerButLessThanArterials() {
        val motorway = factor(RoadClass.MOTORWAY, AreaKind.OTHER, WEDNESDAY, "08:00")
        val arterial = factor(RoadClass.ARTERIAL, AreaKind.OTHER, WEDNESDAY, "08:00")
        assertTrue(motorway < 1.0)
        assertTrue(motorway > arterial)
    }

    @Test
    fun localStreetsInTheCbdAndInnerSuburbsSlowDownLess() {
        val cbdLocal = factor(RoadClass.LOCAL, AreaKind.CBD, MONDAY, "08:00")
        val cbdMain = factor(RoadClass.ARTERIAL, AreaKind.CBD, MONDAY, "08:00")
        val innerLocal = factor(RoadClass.LOCAL, AreaKind.INNER, MONDAY, "17:00")
        assertTrue(cbdLocal < 1.0)
        assertTrue(cbdLocal > cbdMain, "a smaller slowdown than the CBD's main roads")
        assertTrue(innerLocal < 1.0)
        assertTrue(innerLocal > cbdLocal)
    }

    @Test
    fun innerSuburbMainRoadsAreLikeOtherMainRoads() {
        assertEquals(factor(RoadClass.ARTERIAL, AreaKind.OTHER, MONDAY, "08:00"), factor(RoadClass.ARTERIAL, AreaKind.INNER, MONDAY, "08:00"))
        assertEquals(factor(RoadClass.MOTORWAY, AreaKind.OTHER, MONDAY, "08:00"), factor(RoadClass.MOTORWAY, AreaKind.INNER, MONDAY, "08:00"))
    }

    @Test
    fun publicHolidaysHaveNoPeak() {
        // Victorian public holidays on weekdays, from the list the school-zone calendar keeps.
        for (holiday in listOf("2026-03-09", "2026-11-03", "2027-01-26", "2028-06-12")) {
            val date = LocalDate.parse(holiday)
            for (road in RoadClass.entries) for (area in AreaKind.entries) {
                assertEquals(1.0, PeakHourProfile.speedFactor(road, area, date, LocalTime.parse("08:00")), "$holiday $road $area")
            }
        }
        // The Tuesday after Labour Day 2026 is an ordinary weekday.
        assertTrue(PeakHourProfile.speedFactor(RoadClass.ARTERIAL, AreaKind.OTHER, LocalDate.parse("2026-03-10"), LocalTime.parse("08:00")) < 1.0)
    }

    @Test
    fun theDateVersionAgreesWithTheWeekdayVersionOnOrdinaryDays() {
        val wednesday = LocalDate.parse("2026-02-11")
        for (road in RoadClass.entries) for (area in AreaKind.entries) {
            assertEquals(factor(road, area, WEDNESDAY, "08:00"), PeakHourProfile.speedFactor(road, area, wednesday, LocalTime.parse("08:00")))
        }
    }

    @Test
    fun suburbanLocalStreetsKeepTheirSpeed() {
        assertEquals(1.0, factor(RoadClass.LOCAL, AreaKind.OTHER, WEDNESDAY, "08:00"))
    }

    @Test
    fun everythingRunsAtFullSpeedAtNight() {
        for (road in RoadClass.entries) for (area in AreaKind.entries) {
            assertEquals(1.0, factor(road, area, WEDNESDAY, "23:00"))
            assertEquals(1.0, factor(road, area, WEDNESDAY, "03:00"))
        }
    }

    @Test
    fun weekendsAndMiddayHaveNoPeak() {
        for (road in RoadClass.entries) for (area in AreaKind.entries) {
            assertEquals(1.0, factor(road, area, SATURDAY, "08:00"))
            assertEquals(1.0, factor(road, area, SUNDAY, "17:00"))
            assertEquals(1.0, factor(road, area, WEDNESDAY, "12:00"))
        }
    }

    @Test
    fun peaksRunFromSevenToHalfPastNineAndFourToHalfPastSix() {
        fun peak(time: String) = factor(RoadClass.ARTERIAL, AreaKind.OTHER, MONDAY, time) < 1.0
        assertEquals(false, peak("06:59"))
        assertEquals(true, peak("07:00"))
        assertEquals(true, peak("09:29"))
        assertEquals(false, peak("09:30"))
        assertEquals(false, peak("15:59"))
        assertEquals(true, peak("16:00"))
        assertEquals(true, peak("18:29"))
        assertEquals(false, peak("18:30"))
    }
}
