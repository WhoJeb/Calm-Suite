package app.calm.maps.core.driving

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.search.Normalise

/**
 * The keys street-in-suburb sites and a city download's street lines are compared by. Both sides go through these,
 * so the city search builder stores its street lines under the same keys the camera lists are looked up with.
 */
object SiteNames {
    private val BRACKETS = Regex("""\s*[(\[][^)\]]*[)\]]""")
    private val TURN_OFF = Regex("""\bt/off\b""", RegexOption.IGNORE_CASE)

    /**
     * A street as search normalises it ([Normalise.street]: `Street`/`St` → `st`, `Highway`/`Hwy` → `hwy`), with
     * bracketed notes dropped (`Nepean Hwy (Service Rd)` is Nepean Highway; the service road carries its name in
     * OpenStreetMap) and words that mean the same made one (`Mount`/`Mt`).
     */
    fun street(name: String): String =
        Normalise.words(Normalise.street(name.replace(BRACKETS, " "))).joinToString(" ") { SAME[it] ?: it }

    /** A suburb: `ST KILDA EAST`, `St Kilda East` and `Saint Kilda East` are one key, `st kilda east`. */
    fun suburb(name: String): String = Normalise.words(name).joinToString(" ") { SAME[it] ?: it }

    /**
     * Words written both ways in names. Search's [Normalise.canonicalWord] also folds compass words (`east` → `e`),
     * which would make keys like `e melbourne`; lists and maps both spell those out, so they stay as they are.
     */
    private val SAME = mapOf("mount" to "mt", "saint" to "st")

    /**
     * The suburb keys a site names. SA writes two suburbs a road divides as `GRANGE/SEATON`; a country stretch like
     * `TWO WELLS T/OFF-DUBLIN` stays one name (and matches nothing).
     */
    fun suburbs(published: List<String>): List<String> = published
        .flatMap { it.replace(TURN_OFF, "Turnoff").split('/') }
        .map(::suburb)
        .filter { it.isNotEmpty() }
        .distinct()
}

/**
 * What matching reads (ADR 0008 point 3): the streets of every downloaded city, cut into the suburbs they run through,
 * by [SiteNames] keys. A street along a suburb boundary is in both suburbs.
 */
interface StreetLineLookup {
    /** Whether a downloaded city holds any street in [suburbKey]. */
    fun hasSuburb(suburbKey: String): Boolean

    /** The stretches of [streetKey] inside [suburbKey], each in drawing order; empty when it isn't there. */
    fun lines(streetKey: String, suburbKey: String): List<List<LatLng>>
}

/** Why a street-in-suburb site isn't on the map. */
enum class UnmatchedReason {
    /** The list gives a street but no suburb (some ACT and WA rows), so no street can be picked safely. */
    NO_SUBURB_GIVEN,

    /** None of the site's suburbs is in a city download yet. */
    SUBURB_NOT_DOWNLOADED,

    /** The suburb is downloaded but has no street of that name. */
    NO_SUCH_STREET,
}

data class UnmatchedSite(val alert: Alert, val reason: UnmatchedReason)

/**
 * The result of matching a list's street-in-suburb sites.
 *
 * @property matched one Alert per stretch of road, shaped [AlertShape.RoadSection], with the site's fields and an id of
 *   `<site id>#<n>`; a site can give several (both carriageways, or a street that runs through two of its suburbs).
 * @property unmatched the sites that stay off the map, and why.
 */
data class SiteMatches(val matched: List<Alert>, val unmatched: List<UnmatchedSite>) {
    /** How many sites are drawn. */
    val shownCount: Int get() = matched.map { siteIdOf(it.id) }.distinct().size

    /** How many sites wait for a city download. */
    val needDownloadCount: Int get() = unmatched.count { it.reason == UnmatchedReason.SUBURB_NOT_DOWNLOADED }

    /** How many sites can't be placed even with their suburb downloaded (no such street there, or no suburb given). */
    val notFoundCount: Int get() = unmatched.size - needDownloadCount

    companion object {
        val NONE = SiteMatches(emptyList(), emptyList())

        /** The site a matched stretch came from: `vic-mobile:Adam Street|Golden Square#2` → `vic-mobile:Adam Street|Golden Square`. */
        fun siteIdOf(matchedId: String): String = matchedId.substringBeforeLast('#')
    }
}

/**
 * Matches every street-in-suburb Alert in [alerts] to road stretches (ADR 0008 point 3); other Alerts are ignored. A
 * site naming several suburbs is matched in each, and is shown when any of them has the street. It is never placed
 * by street name alone: with no suburb, or a suburb without that street, it stays unmatched.
 */
fun matchStreetSites(alerts: List<Alert>, lookup: StreetLineLookup): SiteMatches {
    val matched = ArrayList<Alert>()
    val unmatched = ArrayList<UnmatchedSite>()
    for (alert in alerts) {
        val shape = alert.shape as? AlertShape.StreetInSuburb ?: continue
        val suburbs = SiteNames.suburbs(shape.suburbs)
        if (suburbs.isEmpty()) {
            unmatched += UnmatchedSite(alert, UnmatchedReason.NO_SUBURB_GIVEN)
            continue
        }
        val street = SiteNames.street(shape.street)
        val stretches = suburbs.flatMap { lookup.lines(street, it) }.filter { it.size >= 2 }.distinct()
        if (stretches.isNotEmpty()) {
            stretches.forEachIndexed { i, points ->
                matched += alert.copy(id = "${alert.id}#${i + 1}", shape = AlertShape.RoadSection(points))
            }
        } else {
            val reason = if (suburbs.any(lookup::hasSuburb)) UnmatchedReason.NO_SUCH_STREET else UnmatchedReason.SUBURB_NOT_DOWNLOADED
            unmatched += UnmatchedSite(alert, reason)
        }
    }
    return SiteMatches(matched, unmatched)
}
