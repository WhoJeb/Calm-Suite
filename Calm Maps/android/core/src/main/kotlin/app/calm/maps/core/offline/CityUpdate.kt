package app.calm.maps.core.offline

import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/**
 * What Update does for one city download (ADR 0005 amendment 2026-12-20 (2)). Each part's version is compared with
 * the newest its source offers:
 * - a **map** build at least [MAP_MIN_GAP_DAYS] later (or no recorded build) means a whole new version of the city,
 *   as a first download builds it;
 * - otherwise the map is kept, and only the parts whose source is known to be newer are rebuilt. Camera lists are
 *   checked either way (that is the caller's, not a part).
 */
object CityUpdate {
    /** The parts after the map that come from a source of their own. */
    enum class Part { SEARCH, ADDRESSES, ROUTES }

    /**
     * One part's version on the phone ([have], null when there isn't one) and its source's newest ([newest], null when
     * it couldn't be learnt). Versions are dates in their source's own form: `20261219`, `2026-12-19` or `2026-11`.
     */
    data class Source(val have: String?, val newest: String?)

    /** The map, and the parts that apply to this city (a part left out doesn't: addresses in the home state, say). */
    data class Check(val map: Source, val parts: Map<Part, Source>)

    sealed interface Decision {
        /** Download the city again from map build [build]. */
        data class NewMap(val build: String) : Decision

        /** Keep the map (it is up to date, though a slightly newer build may exist); rebuild just [parts] (maybe none). */
        data class Refresh(val parts: Set<Part>) : Decision
    }

    /**
     * Days the search index's version may trail its extract's file date and still be the same extract: the index
     * records the data's timestamp, the server's `Last-Modified` is when BBBike wrote the file (weekly).
     */
    const val EXTRACT_SLACK_DAYS = 2L

    /**
     * How much later a map build must be to download the city again: Protomaps builds daily, and a few days of map
     * edits aren't worth about 100 MB. A city with no recorded build (or one that can't be read) is always updated.
     */
    const val MAP_MIN_GAP_DAYS = 30L

    fun decide(check: Check): Decision {
        // At least MAP_MIN_GAP_DAYS later: "newer by more than one day less than that".
        if (isNewer(check.map.have, check.map.newest, slackDays = MAP_MIN_GAP_DAYS - 1)) return Decision.NewMap(check.map.newest!!)
        val parts = check.parts.filter { (part, s) -> isNewer(s.have, s.newest, slackFor(part)) }.keys
        return Decision.Refresh(parts.toSet())
    }

    private fun slackFor(part: Part) = when (part) {
        Part.SEARCH, Part.ROUTES -> EXTRACT_SLACK_DAYS
        Part.ADDRESSES -> 0L
    }

    /**
     * True when [newest] is known and later than [have] by more than [slackDays]. Nothing on the phone (or a version
     * that can't be read) counts as older than any known newest; an unknown newest is never newer.
     */
    fun isNewer(have: String?, newest: String?, slackDays: Long = 0): Boolean {
        val n = newest?.let(::date) ?: return false
        val h = have?.let(::date) ?: return true
        return n.isAfter(h.plusDays(slackDays))
    }

    /** A source version as a day: `20261219`, `2026-12-19`, or a month, `2026-11`, as its first day. Null otherwise. */
    fun date(version: String): LocalDate? {
        val v = version.trim()
        return runCatching { LocalDate.parse(v, DateTimeFormatter.BASIC_ISO_DATE) }.getOrNull()
            ?: runCatching { LocalDate.parse(v) }.getOrNull()
            ?: runCatching { YearMonth.parse(v).atDay(1) }.getOrNull()
    }
}
