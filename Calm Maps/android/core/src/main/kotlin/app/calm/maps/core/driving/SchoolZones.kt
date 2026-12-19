package app.calm.maps.core.driving

import app.calm.maps.core.geo.AuState
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Whether a school zone's lower limit applies right now. */
enum class SchoolZoneStatus { ACTIVE, INACTIVE, UNSURE }

/** A daily window when time-based school zones apply; [start] inclusive, [end] exclusive. */
data class SchoolZoneWindow(val start: LocalTime, val end: LocalTime) {
    operator fun contains(time: LocalTime): Boolean = !time.isBefore(start) && time.isBefore(end)
}

/** A school term, both days inclusive. */
data class SchoolTerm(val first: LocalDate, val last: LocalDate) {
    operator fun contains(date: LocalDate): Boolean = !date.isBefore(first) && !date.isAfter(last)
}

/**
 * One state's entry in the bundled school-zone calendar (ADR 0008 point 5).
 *
 * @property terms term dates by year. A year missing here is unknown: zone hours on a weekday are then "unsure".
 * @property publicHolidays public holidays by year that can fall in term; zones don't apply on them.
 */
data class SchoolZoneCalendar(
    val windows: List<SchoolZoneWindow>,
    val terms: Map<Int, List<SchoolTerm>> = emptyMap(),
    val publicHolidays: Map<Int, Set<LocalDate>> = emptyMap(),
)

private fun window(start: String, end: String) = SchoolZoneWindow(LocalTime.parse(start), LocalTime.parse(end))
private fun term(first: String, last: String) = SchoolTerm(LocalDate.parse(first), LocalDate.parse(last))
private fun days(vararg dates: String) = dates.map(LocalDate::parse).toSet()

/**
 * The bundled per-state calendar. Needs a yearly data update (term dates and holidays for the next year).
 *
 * States missing here (SA, TAS, ACT, NT) always give "unsure":
 * - SA's school zones apply "when children are present", not by the clock.
 * - TAS, ACT and NT have no entry yet.
 */
val SCHOOL_ZONE_CALENDARS: Map<AuState, SchoolZoneCalendar> = mapOf(
    // Victoria (home state). Time-based zones: 8:00–9:30 and 14:30–16:00 on weekdays in Victorian
    // school terms, not on public holidays. Source: Department of Transport and Planning,
    // https://transport.vic.gov.au/road-rules-and-safety/school-zones (checked 2026-12-19).
    AuState.VIC to SchoolZoneCalendar(
        windows = listOf(window("08:00", "09:30"), window("14:30", "16:00")),
        // Term dates as published (Term 1 starts the teachers' day; students start a day later).
        // Source: https://www.vic.gov.au/school-term-dates-and-holidays-victoria (checked 2026-12-19; the page has
        // 2026–2030). TODO yearly: add 2029.
        terms = mapOf(
            2026 to listOf(
                term("2026-01-27", "2026-04-02"),
                term("2026-04-20", "2026-06-26"),
                term("2026-07-13", "2026-09-18"),
                term("2026-10-05", "2026-12-18"),
            ),
            2027 to listOf(
                term("2027-01-27", "2027-03-25"),
                term("2027-04-12", "2027-06-25"),
                term("2027-07-12", "2027-09-17"),
                term("2027-10-04", "2027-12-17"),
            ),
            2028 to listOf(
                term("2028-01-27", "2028-03-31"),
                term("2028-04-18", "2028-06-30"),
                term("2028-07-17", "2028-09-22"),
                term("2028-10-09", "2028-12-21"),
            ),
        ),
        // Victorian public holidays (Business Victoria, Public Holidays Act 1993). Only weekdays that can
        // fall in term matter. Melbourne Cup is listed as statewide; some country councils swap it for a
        // local day, which this calendar doesn't know about.
        publicHolidays = mapOf(
            2026 to days(
                "2026-01-01", "2026-01-26", "2026-03-09", "2026-04-03", "2026-04-06",
                "2026-06-08", "2026-09-25", "2026-11-03", "2026-12-25", "2026-12-28",
            ),
            2027 to days(
                "2027-01-01", "2027-01-26", "2027-03-08", "2027-03-26", "2027-03-29",
                "2027-06-14", "2027-11-02", "2027-12-27", "2027-12-28",
                // AFL Grand Final eve is listed as Friday 24 September 2027 (TBC); school holidays anyway.
            ),
            // 2028 as Business Victoria lists it (https://business.vic.gov.au/business-information/public-holidays/
            // victorian-public-holidays-2028). That page refuses automated reads, so these were taken from its
            // search-result text on 2026-12-19 and checked against the Public Holidays Act's rules (second Monday
            // in March, first Tuesday in November and so on). Grand Final eve is not set yet; school holidays anyway.
            2028 to days(
                "2028-01-03", "2028-01-26", "2028-03-13", "2028-04-14", "2028-04-17",
                "2028-04-25", "2028-06-12", "2028-11-07", "2028-12-25", "2028-12-26",
            ),
        ),
    ),
    // NSW: 8:00–9:30 and 14:30–16:00 on school days (a few non-standard zones show their own times).
    // Source: https://www.transport.nsw.gov.au/roadsafety/community/schools/school-zones (checked 2026-12-19).
    // Term dates for government schools from the Department of Education calendars,
    // https://education.nsw.gov.au/schooling/calendars/2026 and /2027 (checked 2026-12-19). Each term runs from its
    // first school development day to its last day, so zones read as on when staff are in but students may not be
    // (the safer mistake). Term 1 starts on the Eastern division's date (Western division students start a week
    // later); a few schools near the borders use other dates. NSW public holidays aren't listed yet, so one that
    // falls in term (e.g. King's Birthday) still reads as a school day. TODO yearly: add 2028.
    AuState.NSW to SchoolZoneCalendar(
        windows = listOf(window("08:00", "09:30"), window("14:30", "16:00")),
        terms = mapOf(
            2026 to listOf(
                term("2026-01-27", "2026-04-02"),
                term("2026-04-20", "2026-07-03"),
                term("2026-07-20", "2026-09-25"),
                term("2026-10-12", "2026-12-17"),
            ),
            2027 to listOf(
                term("2027-01-28", "2027-04-09"),
                term("2027-04-27", "2027-07-02"),
                term("2027-07-19", "2027-09-24"),
                term("2027-10-11", "2027-12-20"),
            ),
        ),
    ),
    // QLD: standard 7:00–9:00 and 14:00–16:00; some councils outside South East Queensland use other
    // times (e.g. 7:30–9:30). Source: https://www.qld.gov.au/transport/safety/rules/school-zone-speed-limits-and-signs
    // (checked 2026-12-19). State school term dates, student days, first to last:
    // - 2027 and 2028: https://education.qld.gov.au/about-us/calendar/term-dates and .../future-dates (checked 2026-12-19).
    // - 2026: the department page has moved on to 2027, so these are from a state school's copy of it,
    //   https://brisbaneshs.eq.edu.au/calendar-and-news/term-dates (checked 2026-12-19).
    // QLD public holidays aren't listed yet. TODO yearly: add 2029.
    AuState.QLD to SchoolZoneCalendar(
        windows = listOf(window("07:00", "09:00"), window("14:00", "16:00")),
        terms = mapOf(
            2026 to listOf(
                term("2026-01-27", "2026-04-02"),
                term("2026-04-20", "2026-06-26"),
                term("2026-07-13", "2026-09-18"),
                term("2026-10-06", "2026-12-11"),
            ),
            2027 to listOf(
                term("2027-01-27", "2027-03-25"),
                term("2027-04-12", "2027-06-25"),
                term("2027-07-12", "2027-09-17"),
                term("2027-10-05", "2027-12-10"),
            ),
            2028 to listOf(
                term("2028-01-24", "2028-03-31"),
                term("2028-04-18", "2028-06-23"),
                term("2028-07-10", "2028-09-15"),
                term("2028-10-03", "2028-12-08"),
            ),
        ),
    ),
    // WA: 7:30–9:00 and 14:30–16:00 on school days. Source: CarExpert / Drive summaries of WA rules, 2024
    // (https://www.carexpert.com.au/car-news/school-zone-speed-limits-and-fines-in-australia-everything-you-need-to-know);
    // TODO: confirm against Main Roads WA. Public school term dates for students, from the Department of Education's
    // https://www.education.wa.edu.au/future-term-dates (Government Gazette dates, checked 2026-12-19). WA public
    // holidays aren't listed yet. TODO yearly: add 2029.
    AuState.WA to SchoolZoneCalendar(
        windows = listOf(window("07:30", "09:00"), window("14:30", "16:00")),
        terms = mapOf(
            2026 to listOf(
                term("2026-02-02", "2026-04-02"),
                term("2026-04-20", "2026-07-03"),
                term("2026-07-20", "2026-09-25"),
                term("2026-10-12", "2026-12-17"),
            ),
            2027 to listOf(
                term("2027-02-01", "2027-04-09"),
                term("2027-04-27", "2027-07-02"),
                term("2027-07-19", "2027-09-24"),
                term("2027-10-11", "2027-12-16"),
            ),
            2028 to listOf(
                term("2028-02-02", "2028-04-07"),
                term("2028-04-24", "2028-06-30"),
                term("2028-07-17", "2028-09-22"),
                term("2028-10-09", "2028-12-14"),
            ),
        ),
    ),
)

/**
 * Whether a school zone applies now (ADR 0008 point 5). Pure: the local time is passed in.
 *
 * @param at local date and time in the state the road is in.
 * @param zoneLimitKmh the zone's lower limit; null when it couldn't be read, which makes the answer unsure.
 */
fun schoolZoneStatus(
    state: AuState,
    at: LocalDateTime,
    zoneLimitKmh: Int?,
    calendars: Map<AuState, SchoolZoneCalendar> = SCHOOL_ZONE_CALENDARS,
): SchoolZoneStatus {
    val calendar = calendars[state] ?: return SchoolZoneStatus.UNSURE
    if (zoneLimitKmh == null) return SchoolZoneStatus.UNSURE

    val date = at.toLocalDate()
    if (date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY) return SchoolZoneStatus.INACTIVE
    if (calendar.windows.none { at.toLocalTime() in it }) return SchoolZoneStatus.INACTIVE

    val terms = calendar.terms[date.year] ?: return SchoolZoneStatus.UNSURE
    val holidays = calendar.publicHolidays[date.year].orEmpty()
    val schoolDay = terms.any { date in it } && date !in holidays
    return if (schoolDay) SchoolZoneStatus.ACTIVE else SchoolZoneStatus.INACTIVE
}
