package app.calm.maps.core.driving

import app.calm.maps.core.driving.SchoolZoneStatus.ACTIVE
import app.calm.maps.core.driving.SchoolZoneStatus.INACTIVE
import app.calm.maps.core.driving.SchoolZoneStatus.UNSURE
import app.calm.maps.core.geo.AuState
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

class SchoolZonesTest {

    private fun vic(text: String, limit: Int? = 40) =
        schoolZoneStatus(AuState.VIC, LocalDateTime.parse(text), limit)

    @Test
    fun victorianZoneIsActiveInTheMorningAndAfternoonOnASchoolDay() {
        // Wednesday 11 February 2026, Term 1.
        assertEquals(ACTIVE, vic("2026-02-11T08:00"))
        assertEquals(ACTIVE, vic("2026-02-11T09:29"))
        assertEquals(ACTIVE, vic("2026-02-11T14:30"))
        assertEquals(ACTIVE, vic("2026-02-11T15:59"))
    }

    @Test
    fun victorianZoneIsInactiveOutsideItsHours() {
        assertEquals(INACTIVE, vic("2026-02-11T07:59"))
        assertEquals(INACTIVE, vic("2026-02-11T09:30"))
        assertEquals(INACTIVE, vic("2026-02-11T12:00"))
        assertEquals(INACTIVE, vic("2026-02-11T16:00"))
    }

    @Test
    fun victorianZoneIsInactiveOnWeekends() {
        // Saturday 14 February 2026.
        assertEquals(INACTIVE, vic("2026-02-14T08:30"))
    }

    @Test
    fun victorianZoneIsInactiveOnPublicHolidaysInTerm() {
        assertEquals(INACTIVE, vic("2026-03-09T08:30")) // Labour Day
        assertEquals(INACTIVE, vic("2026-06-08T08:30")) // King's Birthday
        assertEquals(INACTIVE, vic("2026-11-03T08:30")) // Melbourne Cup
        assertEquals(INACTIVE, vic("2027-03-08T08:30")) // Labour Day
    }

    @Test
    fun victorianZoneIsInactiveInSchoolHolidays() {
        assertEquals(ACTIVE, vic("2026-04-02T08:30")) // last day of Term 1
        assertEquals(INACTIVE, vic("2026-04-07T08:30")) // Tuesday after Easter
        assertEquals(INACTIVE, vic("2026-12-21T08:30")) // after Term 4
        assertEquals(INACTIVE, vic("2027-01-05T08:30")) // summer holidays
    }

    @Test
    fun victorian2027TermsAreKnown() {
        assertEquals(ACTIVE, vic("2027-01-28T08:30")) // Thursday, Term 1
        assertEquals(INACTIVE, vic("2027-04-01T08:30")) // between Terms 1 and 2
        assertEquals(ACTIVE, vic("2027-12-17T15:00")) // last day of Term 4
    }

    @Test
    fun aYearWithoutTermDatesIsUnsureDuringZoneHoursOnly() {
        assertEquals(UNSURE, vic("2028-03-01T08:30"))
        assertEquals(INACTIVE, vic("2028-03-01T12:00"))
        assertEquals(INACTIVE, vic("2028-03-04T08:30")) // Saturday
    }

    @Test
    fun aSchoolZoneRoadWithNoReadableLimitIsUnsure() {
        assertEquals(UNSURE, vic("2026-02-11T12:00", limit = null))
    }

    @Test
    fun nswQldAndWaUseTheirOwnHoursButHaveNoTermDatesYet() {
        // Wednesday 11 February 2026.
        assertEquals(UNSURE, schoolZoneStatus(AuState.NSW, LocalDateTime.parse("2026-02-11T08:15"), 40))
        assertEquals(INACTIVE, schoolZoneStatus(AuState.NSW, LocalDateTime.parse("2026-02-11T07:45"), 40))
        assertEquals(UNSURE, schoolZoneStatus(AuState.QLD, LocalDateTime.parse("2026-02-11T07:15"), 40))
        assertEquals(INACTIVE, schoolZoneStatus(AuState.QLD, LocalDateTime.parse("2026-02-11T09:15"), 40))
        assertEquals(UNSURE, schoolZoneStatus(AuState.WA, LocalDateTime.parse("2026-02-11T07:45"), 40))
        assertEquals(INACTIVE, schoolZoneStatus(AuState.WA, LocalDateTime.parse("2026-02-11T07:15"), 40))
    }

    @Test
    fun southAustraliaAndStatesWithoutACalendarAreAlwaysUnsure() {
        // SA's zones apply whenever children are present, so no clock can settle them.
        assertEquals(UNSURE, schoolZoneStatus(AuState.SA, LocalDateTime.parse("2026-02-14T12:00"), 25))
        assertEquals(UNSURE, schoolZoneStatus(AuState.TAS, LocalDateTime.parse("2026-02-11T12:00"), 40))
        assertEquals(UNSURE, schoolZoneStatus(AuState.ACT, LocalDateTime.parse("2026-02-11T12:00"), 40))
        assertEquals(UNSURE, schoolZoneStatus(AuState.NT, LocalDateTime.parse("2026-02-11T12:00"), 40))
    }
}
