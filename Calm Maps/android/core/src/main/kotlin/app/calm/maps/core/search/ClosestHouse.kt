package app.calm.maps.core.search

import app.calm.maps.core.place.Place

/**
 * A typed address on one street-in-suburb. When [inexact], [place] is the typed address with the pin placed by
 * [ClosestHouse], and [nearestListed] is the nearest address the index has; the UI says "Nearest listed" and lets
 * the user drag the pin, which saves an address fix.
 */
data class HouseMatch(val place: Place, val inexact: Boolean, val nearestListed: Place?) {
    fun toCandidate(layer: SearchLayer): Candidate = Candidate(place, layer, nearestListed)
}

/** No exact match: the closest house on the street (ADR 0006 decision 7). */
object ClosestHouse {
    private class Numbered(val place: Place, val number: Int)

    /**
     * For each street-in-suburb in [streetAddresses] (the addresses the index has on the matched street), the
     * typed house: the address itself if it exists, else the typed address with its pin placed, in order of
     * preference, between the nearest numbers on the same side (same odd/even, placed by number), at the nearest
     * house on the same side, or at the nearest house on the street.
     */
    fun find(query: ParsedQuery, streetAddresses: List<Place>): List<HouseMatch> {
        val typed = query.houseNumber ?: return emptyList()
        val n = leadingNumber(typed) ?: return emptyList()
        return streetAddresses
            .groupBy { a -> Triple(a.address.street?.let(Normalise::street), a.address.locality?.let(Normalise::text), a.address.postcode) }
            .values
            .mapNotNull { onStreet -> matchOnStreet(query, typed, n, onStreet) }
    }

    private fun matchOnStreet(query: ParsedQuery, typed: String, n: Int, onStreet: List<Place>): HouseMatch? {
        val exact = onStreet.firstOrNull { matchesExactly(it, typed, query.unit) }
        if (exact != null) return HouseMatch(exact, inexact = false, nearestListed = null)

        val numbered = onStreet.mapNotNull { p -> p.address.houseNumber?.let(::leadingNumber)?.let { Numbered(p, it) } }
        if (numbered.isEmpty()) return null
        val sameSide = numbered.filter { it.number % 2 == n % 2 }
        val below = sameSide.filter { it.number < n }.maxByOrNull { it.number }
        val above = sameSide.filter { it.number > n }.minByOrNull { it.number }

        val (lat, lon, nearest) = when {
            below != null && above != null -> {
                val f = (n - below.number).toDouble() / (above.number - below.number)
                val nearest = if (n - below.number <= above.number - n) below else above
                Triple(
                    below.place.lat + f * (above.place.lat - below.place.lat),
                    below.place.lon + f * (above.place.lon - below.place.lon),
                    nearest,
                )
            }
            below != null || above != null -> (below ?: above)!!.let { Triple(it.place.lat, it.place.lon, it) }
            else -> numbered.minWith(compareBy<Numbered> { kotlin.math.abs(it.number - n) }.thenBy { it.number })
                .let { Triple(it.place.lat, it.place.lon, it) }
        }
        val listed = nearest.place
        val typedPlace = Place(
            lat = lat,
            lon = lon,
            address = listed.address.copy(houseNumber = typed, unit = query.unit, unitType = query.unitType, level = null),
            source = listed.source,
            sourceId = null,
        )
        return HouseMatch(typedPlace, inexact = true, nearestListed = listed)
    }

    private fun matchesExactly(p: Place, typed: String, unit: String?): Boolean =
        p.address.houseNumber.equals(typed, ignoreCase = true) && (unit == null || p.address.unit == null || p.address.unit.equals(unit, ignoreCase = true))

    private fun leadingNumber(s: String): Int? = Regex("^\\d+").find(s.trim())?.value?.toIntOrNull()
}
