package app.calm.calendar.ui

import app.calm.calendar.core.Occurrence
import app.calm.calendar.core.Reminder
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.IsoFields
import java.time.temporal.TemporalAdjusters

/** Words for dates, times and reminders, in Meridian's style (English, 24-hour). Pure. */
object Fmt {
    private val MONTHS = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

    fun month(d: LocalDate) = MONTHS[d.monthValue - 1]
    fun mon(d: LocalDate) = month(d).take(3)
    fun dow(d: DayOfWeek) = d.name.take(3).lowercase().replaceFirstChar { it.uppercase() }
    fun dow(d: LocalDate) = dow(d.dayOfWeek)

    fun hm(t: LocalTime) = "%02d:%02d".format(t.hour, t.minute)
    fun hm(t: LocalDateTime) = hm(t.toLocalTime())

    /** "FRI 25 DEC", with the year when it isn't [today]'s ("SUN 26 DEC 2027"). */
    fun eyebrow(d: LocalDate, today: LocalDate) =
        "${dow(d)} ${d.dayOfMonth} ${mon(d)}".uppercase() + if (d.year != today.year) " ${d.year}" else ""

    /** "Tue 1 Dec" (+ year when not this year). */
    fun short(d: LocalDate, today: LocalDate) = "${dow(d)} ${d.dayOfMonth} ${mon(d)}" + if (d.year != today.year) " ${d.year}" else ""

    /** "Sat, 19 Dec 2026" (editor rows). */
    fun long(d: LocalDate) = "${dow(d)}, ${d.dayOfMonth} ${mon(d)} ${d.year}"

    /** "19 Dec 2026". */
    fun date(d: LocalDate) = "${d.dayOfMonth} ${mon(d)} ${d.year}"

    /**
     * When an occurrence happens on [day], for list rows: "All day", "09:00 – 10:00",
     * "Until 10:00" / "From 22:00" / "All day" for the middle of a multi-day timed event.
     */
    fun rowTime(o: Occurrence, day: LocalDate, zone: ZoneId): String {
        if (o.allDay) return "All day"
        val s = o.startLocal(zone)
        val e = o.endLocal(zone)
        val startsToday = s.toLocalDate() == day
        val endsToday = e.toLocalDate() == day || (e.toLocalDate() == day.plusDays(1) && e.toLocalTime() == LocalTime.MIDNIGHT)
        return when {
            startsToday && endsToday -> if (s == e) hm(s) else "${hm(s)} – ${hm(e)}"
            startsToday -> "From ${hm(s)}"
            endsToday -> "Until ${hm(e)}"
            else -> "All day"
        }
    }

    /**
     * The detail page's line under the title: "Tue 1 Dec · All day", "Sat 19 Dec · 09:00 – 10:00",
     * "Fri 25 Dec – Sun 27 Dec · All day", "Sat 19 Dec 22:00 – Sun 20 Dec 02:00".
     */
    fun span(allDay: Boolean, start: LocalDateTime, end: LocalDateTime, today: LocalDate): String {
        if (allDay) {
            val last = end.toLocalDate().minusDays(1).let { if (it.isBefore(start.toLocalDate())) start.toLocalDate() else it }
            return if (last == start.toLocalDate()) "${short(start.toLocalDate(), today)} · All day"
            else "${short(start.toLocalDate(), today)} – ${short(last, today)} · All day"
        }
        return if (start.toLocalDate() == end.toLocalDate() || (end.toLocalTime() == LocalTime.MIDNIGHT && end.toLocalDate() == start.toLocalDate().plusDays(1)))
            "${short(start.toLocalDate(), today)} · ${hm(start)} – ${hm(end)}"
        else "${short(start.toLocalDate(), today)} ${hm(start)} – ${short(end.toLocalDate(), today)} ${hm(end)}"
    }

    /** 15 → "15 minutes", 60 → "1 hour", 1440 → "1 day", 10080 → "1 week". */
    fun minutes(m: Int): String = when {
        m % 10080 == 0 && m > 0 -> plural(m / 10080, "week")
        m % 1440 == 0 && m > 0 -> plural(m / 1440, "day")
        m % 60 == 0 && m > 0 -> plural(m / 60, "hour")
        else -> plural(m, "minute")
    }

    private fun plural(n: Int, unit: String) = "$n $unit" + if (n == 1) "" else "s"

    /** "10 minutes before", "At start time", "1 day before at 09:00", "On the day at 09:00". */
    fun reminder(r: Reminder): String = when {
        r.minutesBefore != null -> if (r.minutesBefore == 0) "At start time" else "${minutes(r.minutesBefore)} before"
        r.daysBefore != null -> {
            val at = r.at ?: "09:00"
            when (r.daysBefore) {
                0 -> "On the day at $at"
                7 -> "1 week before at $at"
                else -> "${plural(r.daysBefore, "day")} before at $at"
            }
        }
        else -> "Reminder"
    }

    /** Reminder choices offered for a timed or an all-day event. */
    fun reminderChoices(allDay: Boolean): List<Reminder> =
        if (allDay) listOf(0, 1, 2, 7).map { Reminder(daysBefore = it, at = "09:00") }
        else listOf(0, 5, 10, 15, 30, 60, 120, 1440, 2880, 10080).map { Reminder(minutesBefore = it) }

    /** Event length words for Settings: 60 → "1 hour", 90 → "1 hour 30 minutes". */
    fun length(m: Int): String = when {
        m % 60 == 0 -> plural(m / 60, "hour")
        m > 60 -> "${plural(m / 60, "hour")} ${plural(m % 60, "minute")}"
        else -> plural(m, "minute")
    }

    fun isoWeek(d: LocalDate): Int = d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)

    fun weekStart(d: LocalDate, monday: Boolean): LocalDate =
        d.with(TemporalAdjusters.previousOrSame(if (monday) DayOfWeek.MONDAY else DayOfWeek.SUNDAY))

    /** "Melbourne" from "Australia/Melbourne", "Buenos Aires" from "America/Argentina/Buenos_Aires". */
    fun city(zone: String) = zone.substringAfterLast('/').replace('_', ' ')
}
