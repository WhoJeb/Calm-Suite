package app.calm.maps.core.search

import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Categories
import app.calm.maps.core.place.Geo
import app.calm.maps.core.place.LatLon
import app.calm.maps.core.place.OpeningHours
import app.calm.maps.core.place.Place
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt

/** How a piece of a result line is drawn: plain, bold (mockup 02's suburb or street) or teal "Open now". */
enum class Emphasis { NONE, BOLD, OPEN_NOW }

/** A run of text on a result line. When space runs out, [canTruncate] parts (the address) are cut first. */
data class Segment(val text: String, val emphasis: Emphasis = Emphasis.NONE, val canTruncate: Boolean = false)

/**
 * The lines a search result shows (GLOSSARY "Result lines", ADR 0006 decision 6). [line3] is empty for addresses;
 * places put category, open-now and distance there.
 */
data class ResultLines(val line1: String, val line2: List<Segment>, val line3: List<Segment> = emptyList()) {
    val line2Text: String get() = line2.joinToString("") { it.text }
    val line3Text: String get() = line3.joinToString("") { it.text }
}

/** Formats every result row; composables only draw what this returns. */
object ResultLineFormatter {
    private const val DOT = " · "
    private const val NO_DIRECTION_UNDER_M = 50.0

    /**
     * Formats [place]. [from] is the user's location (or the map centre when that's unknown); null leaves the
     * distance out. [now] decides open-now in the place's own time zone ([zoneOf]). [nearestListed] makes this the
     * closest-house row for a typed address that has no exact match (decision 7).
     */
    fun format(
        place: Place,
        from: LatLon?,
        now: Instant?,
        userCountry: String = "AU",
        nearestListed: Place? = null,
        zoneOf: (Place) -> ZoneId = TimeZones::forPlace,
    ): ResultLines {
        val streetLine = streetLine(place.address)
        val line1 = place.label ?: place.name ?: streetLine ?: place.address.locality ?: ""
        val tail = from?.let { distanceAndDirection(it, place.point) }

        if (nearestListed != null) {
            val parts = listOfNotNull(
                streetLine(nearestListed.address)?.let { "Nearest listed: $it" },
                localityLine(place.address, userCountry),
            )
            val segments = parts.mapIndexed { i, p -> Segment(if (i == 0) p else DOT + p, canTruncate = true) }
            return ResultLines(line1, segments + listOfNotNull(tail?.let { Segment(DOT + it) }))
        }

        val showStreet = streetLine != null && line1 != streetLine
        val address = addressSegments(place.address, if (showStreet) streetLine else null, userCountry)

        if (!place.isNamedPlace) {
            val tailSegment = tail?.let { Segment(if (address.isEmpty()) it else DOT + it) }
            return ResultLines(line1, address + listOfNotNull(tailSegment))
        }

        val category = place.category?.let { Categories.displayName(it) }
        val open = place.openingHours?.let { hours ->
            now?.let { OpeningHours.isOpen(hours, it.atZone(zoneOf(place)).toLocalDateTime()) }
        }
        val third = listOfNotNull(
            category?.let { Segment(it) },
            open?.let { if (it) Segment("Open now", Emphasis.OPEN_NOW) else Segment("Closed") },
            tail?.let { Segment(it) },
        )
        val line3 = third.flatMapIndexed { i, s -> if (i == 0) listOf(s) else listOf(Segment(DOT), s) }
        return ResultLines(line1, address, line3)
    }

    /** `850 m` under 1 km (nearest 10 m), `2.4 km` under 10 km, else whole km (`37 km`). */
    fun distance(metres: Double): String {
        val tens = (metres / 10).roundToInt().coerceAtLeast(1) * 10
        if (tens < 1000) return "$tens m"
        val tenths = (metres / 100).roundToInt()
        if (tenths < 100) return "${tenths / 10}.${tenths % 10} km"
        return "${(metres / 1000).roundToInt()} km"
    }

    /** The 8-point compass direction from [from] to [to], or null under 50 m. */
    fun direction(from: LatLon, to: LatLon): String? {
        if (Geo.distanceMetres(from, to) < NO_DIRECTION_UNDER_M) return null
        return Geo.compass8(Geo.bearingDegrees(from, to))
    }

    fun distanceAndDirection(from: LatLon, to: LatLon): String {
        val d = distance(Geo.distanceMetres(from, to))
        return direction(from, to)?.let { "$d $it" } ?: d
    }

    /** `3/12 Smith St`, `12 Smith St`, or `Smith St` for a street with no number; null with no street. */
    fun streetLine(a: Address): String? {
        val street = a.street ?: return null
        val number = when {
            a.houseNumber != null && a.unit != null -> "${a.unit}/${a.houseNumber}"
            a.houseNumber != null -> a.houseNumber
            else -> null
        }
        return listOfNotNull(number, street).joinToString(" ")
    }

    /** The street address (bold) then the locality line; with no street, the suburb itself is bold. */
    private fun addressSegments(a: Address, street: String?, userCountry: String): List<Segment> {
        val locality = localityLine(a, userCountry)
        if (street != null) {
            return listOfNotNull(
                Segment(street, Emphasis.BOLD, canTruncate = true),
                locality?.let { Segment(", $it", canTruncate = true) },
            )
        }
        if (locality == null) return emptyList()
        val name = a.locality
        if (name == null || !locality.startsWith(name)) return listOf(Segment(locality, canTruncate = true))
        val rest = locality.removePrefix(name)
        return listOfNotNull(
            Segment(name, Emphasis.BOLD, canTruncate = true),
            rest.takeIf { it.isNotEmpty() }?.let { Segment(it, canTruncate = true) },
        )
    }

    /**
     * Suburb, state and postcode in the country's usual order: `Newtown NSW 2042` in Australia,
     * `Dallas, TX 75201` elsewhere, plus the country when it isn't the user's own.
     */
    private fun localityLine(a: Address, userCountry: String): String? {
        val core = if (a.country.equals("AU", ignoreCase = true)) {
            listOfNotNull(a.locality, a.state, a.postcode).joinToString(" ")
        } else {
            val regionAndPostcode = listOfNotNull(a.state, a.postcode).joinToString(" ").ifEmpty { null }
            listOfNotNull(a.locality, regionAndPostcode).joinToString(", ")
        }
        val country = if (a.country.equals(userCountry, ignoreCase = true)) null
        else Locale("", a.country.uppercase()).getDisplayCountry(Locale.ENGLISH).ifEmpty { a.country }
        return listOfNotNull(core.ifEmpty { null }, country).joinToString(", ").ifEmpty { null }
    }
}

/** The time zone a place keeps its opening hours in. */
object TimeZones {
    private val australia = mapOf(
        "NSW" to "Australia/Sydney", "ACT" to "Australia/Sydney", "VIC" to "Australia/Melbourne",
        "QLD" to "Australia/Brisbane", "SA" to "Australia/Adelaide", "WA" to "Australia/Perth",
        "TAS" to "Australia/Hobart", "NT" to "Australia/Darwin",
    )

    /** An Australian place's state zone; elsewhere the phone's own zone, since the user is usually there. */
    fun forPlace(place: Place): ZoneId {
        val state = place.address.state?.uppercase()
        if (place.address.country.equals("AU", ignoreCase = true) && state != null) {
            australia[state]?.let { return ZoneId.of(it) }
        }
        return ZoneId.systemDefault()
    }
}
