package app.calm.calendar.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class RepeatAndRemindersTest {
    private val tue = LocalDate.of(2027, 1, 12) // 2nd Tuesday

    @Test fun repeatPickerRoundTrips() {
        val cases = mapOf(
            RepeatSpec(RepeatSpec.Freq.DAILY) to "FREQ=DAILY",
            RepeatSpec(RepeatSpec.Freq.WEEKLY, weekdays = setOf(DayOfWeek.TUESDAY)) to "FREQ=WEEKLY",
            RepeatSpec(RepeatSpec.Freq.WEEKLY, weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY)) to "FREQ=WEEKLY;BYDAY=MO,WE",
            RepeatSpec(RepeatSpec.Freq.MONTHLY, monthly = RepeatSpec.Monthly.NTH_WEEKDAY) to "FREQ=MONTHLY;BYDAY=2TU",
            RepeatSpec(RepeatSpec.Freq.MONTHLY, monthly = RepeatSpec.Monthly.LAST_WEEKDAY) to "FREQ=MONTHLY;BYDAY=-1TU",
            RepeatSpec(RepeatSpec.Freq.YEARLY, ends = RepeatSpec.Ends.AFTER, count = 3) to "FREQ=YEARLY;COUNT=3",
            RepeatSpec(RepeatSpec.Freq.DAILY, ends = RepeatSpec.Ends.ON, until = LocalDate.of(2027, 2, 1)) to "FREQ=DAILY;UNTIL=20270201",
        )
        for ((spec, rule) in cases) {
            assertEquals(rule, spec.toRrule(tue))
            assertEquals(rule, RepeatSpec.fromRrule(rule, tue).toRrule(tue))
        }
    }

    @Test fun describesSecondTuesday() =
        assertEquals("Monthly on the 2nd Tuesday", RepeatSpec(RepeatSpec.Freq.MONTHLY, monthly = RepeatSpec.Monthly.NTH_WEEKDAY).describe(tue))

    @Test fun remindersRespectOverridesAndCancellations() {
        val zone = ZoneId.of("Europe/London")
        val e = Event("e1", "c1", "Standup", start = "2027-01-04T10:00:00", end = "2027-01-04T10:15:00", timezone = "Europe/London",
            rrule = "FREQ=DAILY;COUNT=3", reminders = listOf(Reminder(minutesBefore = 10)))
        val ovs = listOf(
            Override("o1", "e1", "2027-01-05T10:00:00", cancelled = true),
            Override("o2", "e1", "2027-01-06T10:00:00", start = "2027-01-06T12:00:00", reminders = listOf(Reminder(minutesBefore = 30))),
        )
        val alarms = ReminderPlan.compute(listOf(e), ovs, Instant.parse("2027-01-04T00:00:00Z"), zone)
        assertEquals(listOf(Instant.parse("2027-01-04T09:50:00Z"), Instant.parse("2027-01-06T11:30:00Z")), alarms.map { it.at })
    }

    @Test fun allDayReminderAtTime() {
        val zone = ZoneId.of("Europe/London")
        val e = Event("e1", "c1", "Birthday", allDay = true, start = "2027-01-10", end = "2027-01-11",
            reminders = listOf(Reminder(daysBefore = 1, at = "09:00")))
        val alarms = ReminderPlan.compute(listOf(e), emptyList(), Instant.parse("2027-01-04T00:00:00Z"), zone)
        assertEquals(listOf(Instant.parse("2027-01-09T09:00:00Z")), alarms.map { it.at })
    }
}
