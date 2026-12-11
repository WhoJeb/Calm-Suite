package app.calm.calendar.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.temporal.TemporalAdjusters

/**
 * On-device quick-add parsing: "Lunch with Sam fri 1pm #personal".
 *
 * Understood (case-insensitive, anywhere in the text):
 * - dates: today, tonight, tomorrow/tmr, mon…sun (next such day, today counts),
 *   "next fri" (the one after), "14 dec", "dec 14", "2027-01-04", "in 3 days"
 * - times: 1pm, 1:30pm, 13:00, noon, midnight, "at 9", ranges "1-2pm", "9am-10:30am"
 * - duration: "for 2h", "for 30m", "for 90 min", "for 1.5 hours"
 * - repeat: daily, weekly, monthly, yearly, "every day/week/month/year", "every tue"
 * - calendar or label: "#personal" (calendar name prefix first, then label)
 * - location: "@ Cafe Nero" (until the next # or end)
 * Whatever remains is the title. No time → all-day.
 */
object QuickAdd {
    data class Result(
        val title: String,
        val date: LocalDate,
        val start: LocalTime?,
        val end: LocalTime?,
        val endDate: LocalDate,
        val calendarId: String?,
        val labelIds: List<String>,
        val location: String,
        val rrule: String?,
    ) {
        val allDay get() = start == null
    }

    data class Tag(val id: String, val name: String)

    private val WEEKDAYS = mapOf(
        "mon" to DayOfWeek.MONDAY, "monday" to DayOfWeek.MONDAY, "tue" to DayOfWeek.TUESDAY, "tues" to DayOfWeek.TUESDAY,
        "tuesday" to DayOfWeek.TUESDAY, "wed" to DayOfWeek.WEDNESDAY, "weds" to DayOfWeek.WEDNESDAY,
        "wednesday" to DayOfWeek.WEDNESDAY, "thu" to DayOfWeek.THURSDAY, "thur" to DayOfWeek.THURSDAY,
        "thurs" to DayOfWeek.THURSDAY, "thursday" to DayOfWeek.THURSDAY, "fri" to DayOfWeek.FRIDAY,
        "friday" to DayOfWeek.FRIDAY, "sat" to DayOfWeek.SATURDAY, "saturday" to DayOfWeek.SATURDAY,
        "sun" to DayOfWeek.SUNDAY, "sunday" to DayOfWeek.SUNDAY,
    )
    private val MONTHS = Month.entries.flatMap { m ->
        val full = m.name.lowercase()
        listOf(full to m, full.take(3) to m) + (if (m == Month.SEPTEMBER) listOf("sept" to m) else emptyList())
    }.toMap()

    private const val WD = "(mon|monday|tue|tues|tuesday|wed|weds|wednesday|thu|thur|thurs|thursday|fri|friday|sat|saturday|sun|sunday)"
    private const val MON = "(jan|january|feb|february|mar|march|apr|april|may|jun|june|jul|july|aug|august|sep|sept|september|oct|october|nov|november|dec|december)"
    private const val T = "(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?"

    fun parse(
        input: String,
        today: LocalDate,
        calendars: List<Tag> = emptyList(),
        labels: List<Tag> = emptyList(),
        defaultDate: LocalDate? = null,
        defaultMinutes: Long = 60,
    ): Result {
        var text = " " + input.trim() + " "
        var date: LocalDate? = null
        var start: LocalTime? = null
        var end: LocalTime? = null
        var minutes: Long? = null
        var rrule: String? = null
        var calendarId: String? = null
        val labelIds = ArrayList<String>()
        var location = ""

        fun take(regex: Regex, onMatch: (MatchResult) -> Boolean) {
            val m = regex.find(text) ?: return
            if (onMatch(m)) text = text.removeRange(m.range).let { " " + it.trim() + " " }.replace(Regex("\\s{2,}"), " ")
        }
        fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)

        // Location: "@ place" up to a # tag or the end.
        take(rx("\\s@\\s*([^#@]+?)(?=\\s#|\\s*$)")) { location = it.groupValues[1].trim(); location.isNotEmpty() }

        // Tags.
        while (true) {
            val m = rx("\\s#([\\p{L}\\p{N}_-]+)").find(text) ?: break
            val tag = m.groupValues[1].lowercase()
            val cal = calendars.firstOrNull { it.name.lowercase() == tag } ?: calendars.firstOrNull { it.name.lowercase().startsWith(tag) }
            val lab = labels.firstOrNull { it.name.lowercase() == tag } ?: labels.firstOrNull { it.name.lowercase().startsWith(tag) }
            when {
                cal != null && calendarId == null -> calendarId = cal.id
                lab != null -> labelIds += lab.id
            }
            text = text.removeRange(m.range).let { " " + it.trim() + " " }
        }

        // Repeat.
        take(rx("\\s(?:every\\s+$WD|every\\s+(day|week|month|year)|(daily|weekly|monthly|yearly|annually))(?=\\s)")) { m ->
            val wd = m.groupValues[1]
            val unit = m.groupValues[2].ifEmpty { m.groupValues[3] }.lowercase()
            if (wd.isNotEmpty()) {
                val d = WEEKDAYS.getValue(wd.lowercase())
                rrule = "FREQ=WEEKLY;BYDAY=" + Recurrence.dayCode(d)
                if (date == null) date = today.with(TemporalAdjusters.nextOrSame(d))
            } else {
                rrule = "FREQ=" + when (unit) {
                    "day", "daily" -> "DAILY"
                    "week", "weekly" -> "WEEKLY"
                    "month", "monthly" -> "MONTHLY"
                    else -> "YEARLY"
                }
            }
            true
        }

        // Duration.
        take(rx("\\sfor\\s+(\\d+(?:\\.\\d+)?)\\s*(h|hr|hrs|hour|hours|m|min|mins|minute|minutes)(?=\\s)")) { m ->
            val n = m.groupValues[1].toDouble()
            minutes = if (m.groupValues[2].lowercase().startsWith("h")) (n * 60).toLong() else n.toLong()
            true
        }

        // Dates.
        take(rx("\\s(\\d{4})-(\\d{2})-(\\d{2})(?=\\s)")) { m ->
            date = runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull()
            date != null
        }
        if (date == null) take(rx("\\s(?:on\\s+)?(\\d{1,2})(?:st|nd|rd|th)?\\s+$MON(?=\\s)")) { m ->
            date = monthDay(today, MONTHS.getValue(m.groupValues[2].lowercase()), m.groupValues[1].toInt()); date != null
        }
        if (date == null) take(rx("\\s(?:on\\s+)?$MON\\s+(\\d{1,2})(?:st|nd|rd|th)?(?=\\s)")) { m ->
            date = monthDay(today, MONTHS.getValue(m.groupValues[1].lowercase()), m.groupValues[2].toInt()); date != null
        }
        if (date == null) take(rx("\\s(today|tonight|tomorrow|tmr|tmrw)(?=\\s)")) { m ->
            date = if (m.groupValues[1].lowercase().startsWith("to") && m.groupValues[1].lowercase() != "tomorrow") today else today.plusDays(1)
            if (m.groupValues[1].equals("tonight", true) && start == null) start = LocalTime.of(19, 0)
            true
        }
        if (date == null) take(rx("\\sin\\s+(\\d+)\\s+(day|days|week|weeks)(?=\\s)")) { m ->
            val n = m.groupValues[1].toLong()
            date = if (m.groupValues[2].startsWith("week", true)) today.plusWeeks(n) else today.plusDays(n); true
        }
        if (date == null) take(rx("\\s(?:on\\s+)?(next\\s+)?$WD(?=\\s)")) { m ->
            val d = WEEKDAYS.getValue(m.groupValues[2].lowercase())
            var x = today.with(TemporalAdjusters.nextOrSame(d))
            if (m.groupValues[1].isNotBlank()) x = today.with(TemporalAdjusters.next(d)).let { if (it == x && x == today) it else it.plusWeeks(if (x == today) 0 else 1) }
            date = x; true
        }

        // Times: a range first, then a single time.
        take(rx("\\s(?:at\\s+|from\\s+)?$T\\s*(?:-|–|to|until)\\s*$T(?=\\s)")) { m ->
            val endAmPm = m.groupValues[6]
            val s = time(m.groupValues[1], m.groupValues[2], m.groupValues[3].ifEmpty { endAmPm })
            val e = time(m.groupValues[4], m.groupValues[5], endAmPm)
            // "9-5" with no am/pm: a plain range only counts if it looks like hours.
            if (s == null || e == null || (m.groupValues[3].isEmpty() && endAmPm.isEmpty() && m.groupValues[2].isEmpty() && m.groupValues[5].isEmpty() && !m.value.trim().startsWith("at") && !m.value.trim().startsWith("from"))) {
                false
            } else {
                start = s; end = e
                if (m.groupValues[3].isEmpty() && endAmPm == "pm" && s.isAfter(e)) start = s.minusHours(12)
                true
            }
        }
        if (start == null || end == null) {
            take(rx("\\s(noon|midday|midnight)(?=\\s)")) { m ->
                start = if (m.groupValues[1].lowercase() == "midnight") LocalTime.MIDNIGHT else LocalTime.NOON; true
            }
            if (start == null) take(rx("\\s(?:at\\s+)?(\\d{1,2}):(\\d{2})\\s*(am|pm)?(?=\\s)")) { m ->
                start = time(m.groupValues[1], m.groupValues[2], m.groupValues[3]); start != null
            }
            if (start == null) take(rx("\\s(?:at\\s+)?(\\d{1,2})\\s*(am|pm)(?=\\s)")) { m ->
                start = time(m.groupValues[1], "", m.groupValues[2]); start != null
            }
            if (start == null) take(rx("\\sat\\s+(\\d{1,2})(?=\\s)")) { m ->
                // "at 9" → 9:00; small numbers mean afternoon (at 3 → 15:00).
                val h = m.groupValues[1].toInt()
                start = if (h in 1..7) LocalTime.of(h + 12, 0) else if (h in 0..23) LocalTime.of(h, 0) else null
                start != null
            }
        }

        val day = date ?: defaultDate ?: today
        var endDate = day
        if (start != null && end == null) {
            val e = start!!.plusMinutes(minutes ?: defaultMinutes)
            end = e
            if (!e.isAfter(start)) endDate = day.plusDays(1)
        } else if (start != null && end != null && !end!!.isAfter(start)) {
            endDate = day.plusDays(1)
        }
        val title = text.trim().replace(Regex("\\s{2,}"), " ").trim(' ', ',', '-').ifEmpty { "New event" }
        return Result(
            title = title.replaceFirstChar { it.uppercaseChar() }, date = day, start = start, end = end,
            endDate = if (start == null) day.plusDays(1) else endDate,
            calendarId = calendarId, labelIds = labelIds, location = location, rrule = rrule,
        )
    }

    private fun monthDay(today: LocalDate, m: Month, d: Int): LocalDate? {
        val thisYear = runCatching { LocalDate.of(today.year, m, d) }.getOrNull() ?: return null
        return if (thisYear.isBefore(today)) runCatching { LocalDate.of(today.year + 1, m, d) }.getOrNull() else thisYear
    }

    private fun time(h: String, min: String, ampm: String): LocalTime? {
        var hour = h.toIntOrNull() ?: return null
        val minute = min.ifEmpty { "0" }.toIntOrNull() ?: return null
        if (minute > 59) return null
        when (ampm.lowercase()) {
            "am" -> { if (hour !in 1..12) return null; if (hour == 12) hour = 0 }
            "pm" -> { if (hour !in 1..12) return null; if (hour != 12) hour += 12 }
            else -> if (hour > 23) return null
        }
        return LocalTime.of(hour, minute)
    }
}
