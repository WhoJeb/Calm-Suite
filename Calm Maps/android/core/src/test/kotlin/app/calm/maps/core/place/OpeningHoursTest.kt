package app.calm.maps.core.place

import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OpeningHoursTest {
    // 2026-12-18 is a Friday.
    private fun fri(h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, 18, h, m)
    private fun sat(h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, 19, h, m)
    private fun sun(h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, 20, h, m)

    @Test
    fun allDayEveryDay() {
        assertEquals(true, OpeningHours.isOpen("24/7", sun(3)))
    }

    @Test
    fun weekdayHours() {
        val hours = "Mo-Fr 07:00-15:00; Sa 08:00-12:00"
        assertEquals(true, OpeningHours.isOpen(hours, fri(7)))
        assertEquals(false, OpeningHours.isOpen(hours, fri(15)))
        assertEquals(true, OpeningHours.isOpen(hours, sat(11, 59)))
        assertEquals(false, OpeningHours.isOpen(hours, sun(10)))
    }

    @Test
    fun splitHoursAndDayLists() {
        val hours = "Mo,We,Fr 09:00-12:00,13:00-17:00"
        assertEquals(true, OpeningHours.isOpen(hours, fri(9, 30)))
        assertEquals(false, OpeningHours.isOpen(hours, fri(12, 30)))
        assertEquals(false, OpeningHours.isOpen(hours, sat(10)))
    }

    @Test
    fun timesWithNoDaysMeanEveryDay() {
        assertEquals(true, OpeningHours.isOpen("06:00-22:00", sun(21)))
    }

    @Test
    fun aLaterRuleOverridesTheDaysItNames() {
        val hours = "Mo-Su 08:00-20:00; Su off"
        assertEquals(false, OpeningHours.isOpen(hours, sun(10)))
        assertEquals(true, OpeningHours.isOpen(hours, sat(10)))
    }

    @Test
    fun hoursPastMidnightSpillIntoTheNextDay() {
        val hours = "Fr-Sa 18:00-02:00"
        assertEquals(true, OpeningHours.isOpen(hours, fri(23)))
        assertEquals(true, OpeningHours.isOpen(hours, sat(1, 30)))
        assertEquals(false, OpeningHours.isOpen(hours, sat(2)))
        assertEquals(true, OpeningHours.isOpen(hours, sun(1)))
        assertEquals(true, OpeningHours.isOpen("Mo-Su 10:00-24:00", sat(23, 59)))
    }

    @Test
    fun dayRangesWrapRoundTheWeek() {
        assertEquals(true, OpeningHours.isOpen("Fr-Mo 10:00-16:00", sun(12)))
    }

    @Test
    fun publicHolidayRulesAreLeftOut() {
        assertEquals(true, OpeningHours.isOpen("Mo-Fr 09:00-17:00; PH off", fri(10)))
    }

    @Test
    fun hoursThatCantBeParsedAreUnknownNeverGuessed() {
        assertNull(OpeningHours.isOpen("sunrise-sunset", fri(10)))
        assertNull(OpeningHours.isOpen("Jan-Mar Mo-Fr 09:00-17:00", fri(10)))
        assertNull(OpeningHours.isOpen("by appointment", fri(10)))
        assertNull(OpeningHours.isOpen("", fri(10)))
    }
}
