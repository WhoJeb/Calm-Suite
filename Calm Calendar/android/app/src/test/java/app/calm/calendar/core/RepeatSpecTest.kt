package app.calm.calendar.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class RepeatSpecTest {
    private val sat = LocalDate.of(2026, 12, 19) // 3rd Saturday
    private val lastFri = LocalDate.of(2027, 1, 29) // last (5th) Friday

    @Test fun presetsMatchMeridiansMenu() {
        assertEquals(
            listOf(
                "Does not repeat", "Daily", "Every weekday (Mon–Fri)", "Weekly on Sat", "Monthly on day 19",
                "Monthly on the 3rd Saturday", "Yearly on 19 December",
            ),
            RepeatSpec.presets(sat).map { it.label },
        )
        assertEquals(
            listOf(null, "FREQ=DAILY", "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR", "FREQ=WEEKLY", "FREQ=MONTHLY", "FREQ=MONTHLY;BYDAY=3SA", "FREQ=YEARLY"),
            RepeatSpec.presets(sat).map { it.rule },
        )
        // A 5th weekday has no "nth" preset, only "last".
        val labels = RepeatSpec.presets(lastFri).map { it.label }
        assertEquals(true, "Monthly on the last Friday" in labels)
        assertEquals(false, labels.any { it.contains("5th") })
    }

    @Test fun customRepeatsRoundTrip() {
        val cases = listOf(
            "FREQ=DAILY;INTERVAL=3",
            "FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,TH;COUNT=10",
            "FREQ=MONTHLY;BYDAY=3SA;UNTIL=20271231",
            "FREQ=MONTHLY;INTERVAL=2",
            "FREQ=YEARLY;COUNT=1",
        )
        for (rule in cases) assertEquals(rule, RepeatSpec.parse(rule, sat)!!.toRrule(sat))
        assertEquals("FREQ=MONTHLY;BYDAY=-1FR", RepeatSpec.parse("FREQ=MONTHLY;BYDAY=-1FR", lastFri)!!.toRrule(lastFri))
    }

    @Test fun describesInMeridiansWords() {
        fun d(rule: String?, start: LocalDate = sat) = RepeatSpec.describeRule(rule, start)
        assertEquals("Does not repeat", d(null))
        assertEquals("Daily", d("FREQ=DAILY"))
        assertEquals("Every 3 days", d("FREQ=DAILY;INTERVAL=3"))
        assertEquals("Weekly on Sat", d("FREQ=WEEKLY"))
        assertEquals("Every 2 weeks on Mon, Thu, 10 times", d("FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,TH;COUNT=10"))
        assertEquals("Every weekday (Mon–Fri)", d("FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR"))
        assertEquals("Monthly on the 3rd Saturday, until 31 Dec 2027", d("FREQ=MONTHLY;BYDAY=3SA;UNTIL=20271231"))
        assertEquals("Monthly on the last Friday", d("FREQ=MONTHLY;BYDAY=-1FR", lastFri))
        assertEquals("Yearly on 19 December, once", d("FREQ=YEARLY;COUNT=1"))
        assertEquals("Custom rule", d("FREQ=MONTHLY;BYSETPOS=-1;BYDAY=MO,TU,WE,TH,FR"))
    }

    @Test fun strictParseRefusesWhatItCannotShow() {
        assertNull(RepeatSpec.parse("FREQ=HOURLY", sat))
        assertNull(RepeatSpec.parse("FREQ=MONTHLY;BYDAY=2SA", sat)) // not the start's own week
        assertNull(RepeatSpec.parse("FREQ=MONTHLY;BYDAY=-1SA", sat)) // 19 Dec is not the last Saturday
        assertNull(RepeatSpec.parse("FREQ=WEEKLY;BYHOUR=9", sat))
        assertEquals(RepeatSpec(), RepeatSpec.parse(null, sat))
        assertEquals(setOf(DayOfWeek.SATURDAY), RepeatSpec.parse("FREQ=WEEKLY", sat)!!.weekdays)
    }

    @Test fun newEventsRuleFollowsItsStart() {
        val sun = sat.plusDays(1)
        assertEquals("FREQ=WEEKLY", RepeatSpec.followStart("FREQ=WEEKLY", sat, sun))
        assertEquals("FREQ=WEEKLY;BYDAY=MO,SU", RepeatSpec.followStart("FREQ=WEEKLY;BYDAY=MO,SA", sat, sun))
        assertEquals("FREQ=MONTHLY;BYDAY=3SU", RepeatSpec.followStart("FREQ=MONTHLY;BYDAY=3SA", sat, sun))
        assertEquals("FREQ=MONTHLY;BYDAY=-1SA", RepeatSpec.followStart("FREQ=MONTHLY;BYDAY=3SA", sat, LocalDate.of(2027, 1, 30)))
        assertEquals("FREQ=MONTHLY;BYSETPOS=1", RepeatSpec.followStart("FREQ=MONTHLY;BYSETPOS=1", sat, sun))
        assertNull(RepeatSpec.followStart(null, sat, sun))
    }
}
