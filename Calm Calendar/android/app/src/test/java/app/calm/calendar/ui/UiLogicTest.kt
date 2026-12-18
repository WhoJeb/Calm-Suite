package app.calm.calendar.ui

import androidx.compose.ui.graphics.Color
import app.calm.calendar.core.Calendar
import app.calm.calendar.core.Event
import app.calm.calendar.core.Occurrences
import app.calm.calendar.core.Reminder
import app.calm.calendar.data.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class UiLogicTest {
    private val zone = ZoneId.of("Australia/Melbourne")
    private val today = LocalDate.of(2026, 12, 19)

    private fun ev(id: String, start: String, end: String, title: String = id, allDay: Boolean = false) =
        Event(id, "c1", title, start = start, end = end, allDay = allDay, timezone = if (allDay) null else zone.id)

    @Test fun overlappingEventsShareTheColumnSideBySide() {
        val events = listOf(
            ev("a", "2026-12-19T09:00:00", "2026-12-19T10:00:00"),
            ev("b", "2026-12-19T09:30:00", "2026-12-19T11:00:00"),
            ev("c", "2026-12-19T10:00:00", "2026-12-19T10:30:00"),
            ev("d", "2026-12-19T12:00:00", "2026-12-19T13:00:00"),
            ev("late", "2026-12-19T23:00:00", "2026-12-20T01:00:00"),
        )
        val occ = Occurrences.inRange(events, emptyList(), today, today.plusDays(2), zone)
        val placed = layoutDay(occ, today, zone).associateBy { it.o.event.id }
        assertEquals(listOf(0, 1, 0), listOf("a", "b", "c").map { placed.getValue(it).col })
        assertEquals(listOf(2, 2, 2), listOf("a", "b", "c").map { placed.getValue(it).cols })
        assertEquals(1, placed.getValue("d").cols)
        // A late event is clipped at midnight and continues on the next day.
        assertEquals(23 * 60 to 24 * 60, placed.getValue("late").let { it.startMin to it.endMin })
        val next = layoutDay(occ, today.plusDays(1), zone).single()
        assertEquals(0 to 60, next.startMin to next.endMin)
    }

    @Test fun wordsForDatesTimesAndReminders() {
        assertEquals("SAT 19 DEC", Fmt.eyebrow(today, today))
        assertEquals("SUN 26 DEC 2027", Fmt.eyebrow(LocalDate.of(2027, 12, 26), today))
        assertEquals("Sat, 19 Dec 2026", Fmt.long(today))
        assertEquals("Tue 1 Dec · All day", Fmt.span(true, LocalDate.of(2026, 12, 1).atStartOfDay(), LocalDate.of(2026, 12, 2).atStartOfDay(), today))
        assertEquals("Sat 19 Dec · 09:00 – 10:30", Fmt.span(false, today.atTime(9, 0), today.atTime(10, 30), today))
        assertEquals("10 minutes before", Fmt.reminder(Reminder(minutesBefore = 10)))
        assertEquals("At start time", Fmt.reminder(Reminder(minutesBefore = 0)))
        assertEquals("1 hour before", Fmt.reminder(Reminder(minutesBefore = 60)))
        assertEquals("1 day before at 09:00", Fmt.reminder(Reminder(daysBefore = 1, at = "09:00")))
        assertEquals("On the day at 08:30", Fmt.reminder(Reminder(daysBefore = 0, at = "08:30")))
        assertEquals("1 hour 30 minutes", Fmt.length(90))
        assertEquals(51, Fmt.isoWeek(today))
        assertEquals("Buenos Aires", Fmt.city("America/Argentina/Buenos_Aires"))
    }

    @Test fun rowTimesForMultiDayEvents() {
        val e = ev("trip", "2026-12-19T22:00:00", "2026-12-21T08:00:00")
        val o = Occurrences.inRange(listOf(e), emptyList(), today, today.plusDays(3), zone).single()
        assertEquals("From 22:00", Fmt.rowTime(o, today, zone))
        assertEquals("All day", Fmt.rowTime(o, today.plusDays(1), zone))
        assertEquals("Until 08:00", Fmt.rowTime(o, today.plusDays(2), zone))
    }

    @Test fun quickCreateReadsTheTextAndFallsBackToTheTappedSlot() {
        val snap = Snapshot(calendars = listOf(Calendar("c1", "Personal"), Calendar("c2", "Work")), loaded = true)
        val now = LocalTime.of(2, 7)
        val fab = CreateSeed(today, null)
        // Nothing typed: the next full hour today, default length.
        val blank = quickDraft("", fab, today, now, snap, 60)
        assertEquals(today.atTime(3, 0) to today.atTime(4, 0), blank.start to blank.end)
        assertEquals("", blank.title)
        // Text with a day, a time, a calendar and a place.
        val d = quickDraft("Lunch with Sam fri 1pm #work @ Cafe Rosa", fab, today, now, snap, 60)
        assertEquals("Lunch with Sam", d.title)
        assertEquals(LocalDateTime.of(2026, 12, 25, 13, 0), d.start)
        assertEquals("c2", d.calendarId)
        assertEquals("Cafe Rosa", d.location)
        // A tapped slot gives the time when the text has none.
        val slot = quickDraft("Dentist", CreateSeed(today.plusDays(2), LocalTime.of(14, 30)), today, now, snap, 45)
        assertEquals(today.plusDays(2).atTime(14, 30) to today.plusDays(2).atTime(15, 15), slot.start to slot.end)
        // "all day" makes it all-day.
        val all = quickDraft("Holiday all day", fab, today, now, snap, 60)
        assertEquals(true, all.allDay)
        assertEquals("Holiday", all.title)
        assertEquals("Sat 19 Dec · All day", whenText(all, today))
        assertEquals("Sat 19 Dec · 03:00 – 04:00", whenText(blank, today))
    }

    @Test fun inkOnCalendarColours() {
        // Every Meridian swatch is light enough for dark ink.
        assertEquals(Color(0xFF10161F), inkOn(Color(0xFFD9607F)))
        assertEquals(Color(0xFF10161F), inkOn(Color(0xFF7C8591)))
        assertEquals(Color.White, inkOn(Color(0xFF1A1A40)))
    }
}
