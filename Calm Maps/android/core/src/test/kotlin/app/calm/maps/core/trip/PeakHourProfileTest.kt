package app.calm.maps.core.trip

import java.time.DayOfWeek
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.SUNDAY
import java.time.DayOfWeek.THURSDAY
import java.time.DayOfWeek.WEDNESDAY
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PeakHourProfileTest {
    private fun factor(road: RoadClass, area: AreaKind, day: DayOfWeek, time: String) =
        PeakHourProfile.speedFactor(road, area, day, LocalTime.parse(time))

    @Test
    fun cbdRoadsAreSlowestInTheWeekdayPeaks() {
        val cbdMorning = factor(RoadClass.LOCAL, AreaKind.CBD, MONDAY, "08:00")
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
