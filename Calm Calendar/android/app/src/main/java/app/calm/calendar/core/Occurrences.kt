package app.calm.calendar.core

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** One drawn occurrence with its effective fields, in the viewer's zone. */
data class Occurrence(
    val event: Event,
    val override: Override?,
    val recurrenceId: String?,
    val calendarId: String,
    val title: String,
    val location: String,
    val description: String,
    val allDay: Boolean,
    val start: When,
    val end: When,
    val reminders: List<Reminder>,
) {
    val key: String get() = event.id + "|" + (recurrenceId ?: "")
    fun startLocal(zone: ZoneId): LocalDateTime = start.inZone(zone)
    fun endLocal(zone: ZoneId): LocalDateTime = end.inZone(zone)

    /** Viewer-local dates this occurrence touches (all-day end exclusive). */
    fun days(zone: ZoneId): List<LocalDate> {
        val s = startLocal(zone).toLocalDate()
        val e = if (allDay) (end as When.Day).date.minusDays(1) else {
            val el = endLocal(zone)
            if (el.toLocalTime() == Time.MIDNIGHT && el.toLocalDate().isAfter(s)) el.toLocalDate().minusDays(1) else el.toLocalDate()
        }
        val out = ArrayList<LocalDate>()
        var d = s
        while (!d.isAfter(e) && out.size < 62) { out += d; d = d.plusDays(1) }
        if (out.isEmpty()) out += s
        return out
    }
}

object Occurrences {
    /** Expand every live event overlapping `[from, to)` (viewer dates). */
    fun inRange(
        events: List<Event>,
        overrides: List<Override>,
        from: LocalDate,
        to: LocalDate,
        zone: ZoneId,
        hiddenCalendars: Set<String> = emptySet(),
    ): List<Occurrence> {
        val byEvent = overrides.filter { it.isLive() }.groupBy { it.eventId }
        val range = Recurrence.Range(from.atStartOfDay(), to.atStartOfDay(), zone)
        val out = ArrayList<Occurrence>()
        for (e in events) {
            if (!e.isLive()) continue
            val ovs = byEvent[e.id].orEmpty()
            val inputs = ovs.map {
                Recurrence.OverrideInput(it.recurrenceId, it.start, it.end, it.allDay, it.timezone, it.cancelled)
            }
            val instances = try {
                Recurrence.expand(
                    Recurrence.SeriesInput(e.start, e.end, e.timezone, e.allDay, e.rrule, e.exdates), inputs, range,
                )
            } catch (t: Exception) {
                continue // a malformed row never takes the whole view down
            }
            for (i in instances) {
                val ov = if (i.overridden) ovs.firstOrNull { Time.canonical(it.recurrenceId, e.allDay) == i.recurrenceId } else null
                val cal = ov?.calendarId ?: e.calendarId
                if (cal in hiddenCalendars) continue
                out += Occurrence(
                    event = e, override = ov, recurrenceId = i.recurrenceId, calendarId = cal,
                    title = ov?.title ?: e.title, location = ov?.location ?: e.location,
                    description = ov?.description ?: e.description, allDay = i.start.isDate,
                    start = i.start, end = i.end, reminders = ov?.reminders ?: e.reminders,
                )
            }
        }
        out.sortWith(compareBy<Occurrence> { !it.allDay }.thenBy { it.start.epochSeconds() }.thenBy { it.title })
        return out
    }
}
