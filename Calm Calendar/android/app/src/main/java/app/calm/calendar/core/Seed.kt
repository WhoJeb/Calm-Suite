package app.calm.calendar.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.UUID

/**
 * First-run sample data: three calendars and a few events, written as
 * `seeded` rows straight into the store (no outbox). The sync engine's seed
 * rule later deletes or promotes them.
 */
object Seed {
    fun rows(today: LocalDate, zone: ZoneId): List<SyncRow> {
        fun id() = UUID.randomUUID().toString()
        val meta = Meta(version = 1, seeded = true)
        val personal = Calendar(id(), "Personal", "#5E584D", "●", 0, meta = meta)
        val work = Calendar(id(), "Work", "#3F5B73", "■", 1, meta = meta)
        val health = Calendar(id(), "Health", "#4F6B4A", "▲", 2, meta = meta)
        val tz = zone.id
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        fun at(d: LocalDate, h: Int, m: Int = 0) = Time.formatNaive(d.atTime(h, m), false)
        val events = listOf(
            Event(id(), work.id, "Standup", location = "Video call", start = at(monday, 9, 30), end = at(monday, 9, 45),
                timezone = tz, rrule = "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR", reminders = listOf(Reminder(minutesBefore = 5)), meta = meta),
            Event(id(), personal.id, "Lunch with Sam", location = "Corner café", start = at(today, 12, 30), end = at(today, 13, 30),
                timezone = tz, reminders = listOf(Reminder(minutesBefore = 15)), meta = meta),
            Event(id(), health.id, "Morning run", start = at(monday.plusDays(1), 7), end = at(monday.plusDays(1), 7, 45),
                timezone = tz, rrule = "FREQ=WEEKLY;BYDAY=TU,TH,SA", meta = meta),
            Event(id(), work.id, "Design review", location = "Room 4", description = "Paper skin, month view.",
                start = at(today.plusDays(2), 14), end = at(today.plusDays(2), 15), timezone = tz, meta = meta),
            Event(id(), personal.id, "Weekend away", allDay = true, start = today.with(TemporalAdjusters.next(DayOfWeek.SATURDAY)).toString(),
                end = today.with(TemporalAdjusters.next(DayOfWeek.SATURDAY)).plusDays(2).toString(), meta = meta),
            Event(id(), health.id, "Dentist", location = "High Street Dental", start = at(today.plusDays(6), 10), end = at(today.plusDays(6), 10, 30),
                timezone = tz, reminders = listOf(Reminder(minutesBefore = 60)), meta = meta),
        )
        return listOf(personal, work, health) + events
    }

    fun install(store: Store, today: LocalDate, zone: ZoneId) = store.transaction {
        if (store.getValue("seeded") == "1") return@transaction
        rows(today, zone).forEach { store.put(it) }
        store.setValue("seeded", "1")
    }
}
