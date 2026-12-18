package app.calm.calendar.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class IcsTest {
    private val now = Instant.parse("2026-12-19T02:00:00Z")

    private fun detail(allDay: Boolean, start: String, end: String, tz: String?) = OccurrenceDetail(
        eventId = "e1", recurrenceId = null, calendarId = "c1", title = "Lunch, with Sam; maybe",
        description = "Line one\nLine two", location = "Cafe Rosa", allDay = allDay, start = start, end = end,
        timezone = tz, rrule = null, labelIds = emptyList(), attendees = listOf(Attendee("Sam Lee", "sam@example.com")),
        reminders = emptyList(), isRecurring = false, isFirst = true, overridden = false,
    )

    @Test fun timedEventWithZone() {
        val ics = Ics.event(detail(false, "2026-12-20T12:30:00", "2026-12-20T13:30:00", "Australia/Melbourne"), "u1", now)
        val lines = ics.split("\r\n")
        assertTrue(lines.contains("DTSTART;TZID=Australia/Melbourne:20261220T123000"))
        assertTrue(lines.contains("DTEND;TZID=Australia/Melbourne:20261220T133000"))
        assertTrue(lines.contains("SUMMARY:Lunch\\, with Sam\\; maybe"))
        assertTrue(lines.contains("DESCRIPTION:Line one\\nLine two"))
        assertTrue(lines.contains("ATTENDEE;CN=Sam Lee:mailto:sam@example.com"))
        assertTrue(lines.contains("DTSTAMP:20261219T020000Z"))
        assertEquals("BEGIN:VCALENDAR", lines.first())
        assertTrue(ics.endsWith("END:VCALENDAR\r\n"))
    }

    @Test fun allDayUsesDates() {
        val lines = Ics.event(detail(true, "2026-12-25", "2026-12-26", null), "u1", now).split("\r\n")
        assertTrue(lines.contains("DTSTART;VALUE=DATE:20261225"))
        assertTrue(lines.contains("DTEND;VALUE=DATE:20261226"))
    }

    @Test fun longLinesFoldAt75Octets() {
        val folded = Ics.fold("DESCRIPTION:" + "x".repeat(200))
        val parts = folded.split("\r\n")
        assertTrue(parts.all { it.toByteArray().size <= 75 })
        assertEquals("DESCRIPTION:" + "x".repeat(200), parts.joinToString("") { it.removePrefix(" ") })
    }
}
