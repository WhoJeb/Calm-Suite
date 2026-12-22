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
    fun victorian2028TermsAndHolidaysAreKnown() {
        assertEquals(ACTIVE, vic("2028-03-01T08:30")) // Wednesday, Term 1
        assertEquals(INACTIVE, vic("2028-03-13T08:30")) // Labour Day
        assertEquals(INACTIVE, vic("2028-04-25T08:30")) // ANZAC Day, in Term 2
        assertEquals(INACTIVE, vic("2028-11-07T08:30")) // Melbourne Cup
        assertEquals(ACTIVE, vic("2028-12-21T15:00")) // last day of Term 4, a Thursday
        assertEquals(INACTIVE, vic("2028-04-10T08:30")) // between Terms 1 and 2
    }

    @Test
    fun aYearWithoutTermDatesIsUnsureDuringZoneHoursOnly() {
        assertEquals(UNSURE, vic("2029-03-07T08:30"))
        assertEquals(INACTIVE, vic("2029-03-07T12:00"))
        assertEquals(INACTIVE, vic("2029-03-10T08:30")) // Saturday
    }

    @Test
    fun aSchoolZoneRoadWithNoReadableLimitIsUnsure() {
        assertEquals(UNSURE, vic("2026-02-11T12:00", limit = null))
    }

    private fun at(state: AuState, text: String) = schoolZoneStatus(state, LocalDateTime.parse(text), 40)

    @Test
    fun nswQldAndWaUseTheirOwnHours() {
        // Wednesday 11 February 2026: term in all three.
        assertEquals(ACTIVE, at(AuState.NSW, "2026-02-11T08:15"))
        assertEquals(INACTIVE, at(AuState.NSW, "2026-02-11T07:45"))
        assertEquals(ACTIVE, at(AuState.QLD, "2026-02-11T07:15"))
        assertEquals(INACTIVE, at(AuState.QLD, "2026-02-11T09:15"))
        assertEquals(ACTIVE, at(AuState.WA, "2026-02-11T07:45"))
        assertEquals(INACTIVE, at(AuState.WA, "2026-02-11T07:15"))
    }

    @Test
    fun nswTermsIncludeDevelopmentDays() {
        assertEquals(ACTIVE, at(AuState.NSW, "2026-01-28T08:30")) // staff in, Eastern students start 2 February
        assertEquals(INACTIVE, at(AuState.NSW, "2026-04-14T08:30")) // autumn holidays
        assertEquals(ACTIVE, at(AuState.NSW, "2027-12-20T08:30")) // development day after students finish
        assertEquals(INACTIVE, at(AuState.NSW, "2027-12-21T08:30")) // summer holidays
    }

    @Test
    fun queenslandTermsFrom2026To2028() {
        assertEquals(INACTIVE, at(AuState.QLD, "2026-10-05T07:30")) // Monday before Term 4 (King's Birthday)
        assertEquals(ACTIVE, at(AuState.QLD, "2026-10-06T07:30"))
        assertEquals(INACTIVE, at(AuState.QLD, "2026-12-14T07:30")) // after Term 4
        assertEquals(ACTIVE, at(AuState.QLD, "2027-03-25T15:00"))
        assertEquals(INACTIVE, at(AuState.QLD, "2027-03-29T07:30"))
        assertEquals(ACTIVE, at(AuState.QLD, "2028-01-24T07:30"))
    }

    @Test
    fun westernAustraliaTermsFrom2026To2028() {
        assertEquals(INACTIVE, at(AuState.WA, "2026-01-28T08:00")) // WA starts a week after the east
        assertEquals(ACTIVE, at(AuState.WA, "2026-02-02T08:00"))
        assertEquals(ACTIVE, at(AuState.WA, "2027-04-27T08:00")) // Term 2 starts on a Tuesday
        assertEquals(INACTIVE, at(AuState.WA, "2027-04-26T08:00"))
        assertEquals(ACTIVE, at(AuState.WA, "2028-12-14T15:00"))
        assertEquals(UNSURE, at(AuState.WA, "2029-02-07T08:00"))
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
