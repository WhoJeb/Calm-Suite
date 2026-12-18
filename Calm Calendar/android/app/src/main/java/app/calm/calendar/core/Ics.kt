package app.calm.calendar.core

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * One occurrence as an iCalendar file (RFC 5545), for Share. The occurrence is written as a
 * single event (no repeat rule), with its own start and end, place, notes and guests.
 */
object Ics {
    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
    private val WALL = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private val DATE = DateTimeFormatter.BASIC_ISO_DATE

    fun escape(s: String): String = s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,")
        .replace("\r\n", "\\n").replace("\n", "\\n")

    /** Fold a content line at 75 octets (continuation lines start with a space). */
    fun fold(line: String): String {
        val bytes = line.toByteArray(Charsets.UTF_8)
        if (bytes.size <= 75) return line
        val out = StringBuilder()
        var count = 0
        var limit = 75
        for (ch in line) {
            val n = ch.toString().toByteArray(Charsets.UTF_8).size
            if (count + n > limit) { out.append("\r\n "); count = 0; limit = 74 }
            out.append(ch); count += n
        }
        return out.toString()
    }

    fun event(d: OccurrenceDetail, uid: String, now: Instant = Instant.now()): String {
        val lines = mutableListOf(
            "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//Calm//Calm Calendar//EN", "CALSCALE:GREGORIAN",
            "BEGIN:VEVENT", "UID:$uid", "DTSTAMP:" + now.atZone(ZoneOffset.UTC).format(STAMP),
        )
        val s = Time.parseLocal(d.start)
        val e = Time.parseLocal(d.end)
        if (d.allDay) {
            lines += "DTSTART;VALUE=DATE:" + s.toLocalDate().format(DATE)
            lines += "DTEND;VALUE=DATE:" + Time.exclusiveAllDayEnd(s.toLocalDate(), e.toLocalDate()).format(DATE)
        } else {
            val tz = d.timezone ?: "UTC"
            if (tz == "UTC") {
                lines += "DTSTART:" + s.format(WALL) + "Z"
                lines += "DTEND:" + e.format(WALL) + "Z"
            } else {
                lines += "DTSTART;TZID=$tz:" + s.format(WALL)
                lines += "DTEND;TZID=$tz:" + e.format(WALL)
            }
        }
        lines += "SUMMARY:" + escape(d.title)
        if (d.location.isNotBlank()) lines += "LOCATION:" + escape(d.location)
        if (d.description.isNotBlank()) lines += "DESCRIPTION:" + escape(d.description)
        for (a in d.attendees) {
            val cn = if (a.name.isNotBlank()) ";CN=" + quoteParam(a.name) else ""
            if (a.email.isNotBlank()) lines += "ATTENDEE$cn:mailto:${a.email}"
        }
        lines += listOf("END:VEVENT", "END:VCALENDAR")
        return lines.joinToString("") { fold(it) + "\r\n" }
    }

    private fun quoteParam(s: String): String {
        val clean = s.replace("\"", "'")
        return if (clean.any { it == ':' || it == ';' || it == ',' }) "\"$clean\"" else clean
    }
}
