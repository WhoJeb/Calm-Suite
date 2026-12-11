package app.calm.calendar.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class QuickAddTest {
    private val today = LocalDate.of(2027, 1, 6) // a Wednesday
    private val cals = listOf(QuickAdd.Tag("p", "Personal"), QuickAdd.Tag("w", "Work"), QuickAdd.Tag("h", "Health"))
    private val labels = listOf(QuickAdd.Tag("l1", "Errands"))
    private fun p(s: String, default: LocalDate? = null) = QuickAdd.parse(s, today, cals, labels, default)

    @Test fun theExample() {
        val r = p("Lunch with Sam fri 1pm #personal")
        assertEquals("Lunch with Sam", r.title)
        assertEquals(LocalDate.of(2027, 1, 8), r.date)
        assertEquals(LocalTime.of(13, 0), r.start)
        assertEquals(LocalTime.of(14, 0), r.end)
        assertEquals("p", r.calendarId)
    }

    @Test fun weekdayTodayCounts() = assertEquals(today, p("Call mum wed 6pm").date)
    @Test fun nextWeekday() = assertEquals(LocalDate.of(2027, 1, 13), p("Retro next wed 10am").date)
    @Test fun tomorrow() = assertEquals(today.plusDays(1), p("Gym tomorrow 7am #health").date)

    @Test fun noTimeIsAllDay() {
        val r = p("Holiday 14 feb")
        assertTrue(r.allDay)
        assertEquals(LocalDate.of(2027, 2, 14), r.date)
        assertEquals(LocalDate.of(2027, 2, 15), r.endDate)
    }

    @Test fun monthDayOrderAndPastDatesRollToNextYear() {
        assertEquals(LocalDate.of(2027, 3, 3), p("Taxes mar 3").date)
        assertEquals(LocalDate.of(2028, 1, 2), p("New year walk jan 2").date)
    }

    @Test fun timeRangeAndMinutes() {
        val r = p("Workshop thu 9:30-11am")
        assertEquals(LocalTime.of(9, 30), r.start)
        assertEquals(LocalTime.of(11, 0), r.end)
        val s = p("Sync 1-2pm")
        assertEquals(LocalTime.of(13, 0), s.start)
        assertEquals(LocalTime.of(14, 0), s.end)
    }

    @Test fun twentyFourHourAndDuration() {
        val r = p("Dentist tue 10:30 for 30m @ High St")
        assertEquals(LocalTime.of(10, 30), r.start)
        assertEquals(LocalTime.of(11, 0), r.end)
        assertEquals("High St", r.location)
        assertEquals("Dentist", r.title)
    }

    @Test fun repeatAndLabel() {
        val r = p("Standup every weekday-ish every mon 9am #work #errands")
        assertEquals("FREQ=WEEKLY;BYDAY=MO", r.rrule)
        assertEquals("w", r.calendarId)
        assertEquals(listOf("l1"), r.labelIds)
        assertEquals(LocalDate.of(2027, 1, 11), r.date)
    }

    @Test fun dailyKeyword() = assertEquals("FREQ=DAILY", p("Meds daily 8am").rrule)

    @Test fun defaultDateFromLongPress() {
        val d = LocalDate.of(2027, 2, 2)
        assertEquals(d, p("Haircut 4pm", d).date)
    }

    @Test fun lateEventCrossesMidnight() {
        val r = p("Night shift 11pm for 2h")
        assertEquals(LocalTime.of(1, 0), r.end)
        assertEquals(today.plusDays(1), r.endDate)
    }

    @Test fun unknownTagStaysInNothing() {
        val r = p("Read #nosuch")
        assertNull(r.calendarId)
        assertEquals("Read", r.title)
    }

    @Test fun emptyTitleFallsBack() = assertEquals("New event", p("tomorrow 9am").title)
}
