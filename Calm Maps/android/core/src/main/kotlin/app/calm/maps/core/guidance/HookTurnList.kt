package app.calm.maps.core.guidance

import app.calm.maps.core.trip.LatLng
import app.calm.maps.core.trip.Maneuver
import app.calm.maps.core.trip.ManeuverModifier
import app.calm.maps.core.trip.ManeuverType
import kotlin.math.cos
import kotlin.math.sqrt

/** One signed hook-turn intersection: where it is and the streets that meet there. */
data class HookTurnSite(val location: LatLng, val streets: Set<String>)

/**
 * The app's own list of hook-turn intersections (ADR 0007 decision 4), since OpenStreetMap has no
 * settled way to tag them. A right turn at a listed intersection becomes a hook turn: keep left,
 * turn right when the lights change.
 */
class HookTurnList(val sites: List<HookTurnSite>) {

    /**
     * True for a right or sharp-right turn within [MATCH_RADIUS_METRES] of a listed intersection,
     * onto one of its streets (abbreviations allowed: "Elizabeth St" matches "Elizabeth Street").
     * A turn with no street name matches on position alone.
     */
    fun isHookTurn(maneuver: Maneuver): Boolean {
        if (maneuver.type != ManeuverType.TURN && maneuver.type != ManeuverType.END_OF_ROAD) return false
        if (maneuver.modifier != ManeuverModifier.RIGHT && maneuver.modifier != ManeuverModifier.SHARP_RIGHT) return false
        val street = maneuver.streetName?.let(::normalise)
        return sites.any { site ->
            metresBetween(site.location, maneuver.location) <= MATCH_RADIUS_METRES &&
                (street == null || site.streets.any { normalise(it) == street })
        }
    }

    private fun normalise(street: String) = Speech.street(street).lowercase()

    /** Flat-earth distance; plenty for tens of metres. */
    private fun metresBetween(a: LatLng, b: LatLng): Double {
        val metresPerDegree = 111_320.0
        val dy = (a.lat - b.lat) * metresPerDegree
        val dx = (a.lng - b.lng) * metresPerDegree * cos(Math.toRadians((a.lat + b.lat) / 2))
        return sqrt(dx * dx + dy * dy)
    }

    companion object {
        /** How close a turn must be to a listed intersection to match. Tune against real routes. */
        const val MATCH_RADIUS_METRES = 30.0

        val NONE = HookTurnList(emptyList())

        /**
         * UNVERIFIED SEEDS: a few Melbourne CBD intersections believed to have signed hook turns,
         * with positions estimated from the street grid, not surveyed. Check each against the signs
         * and OpenStreetMap (and widen or fix the positions) before relying on them; the full list
         * of signed intersections still has to be gathered.
         */
        val MELBOURNE_CBD_SEEDS = HookTurnList(
            listOf(
                HookTurnSite(LatLng(-37.8179, 144.9647), setOf("Flinders Street", "Elizabeth Street")),
                HookTurnSite(LatLng(-37.8179, 144.9584), setOf("Collins Street", "William Street")),
                HookTurnSite(LatLng(-37.8161, 144.9577), setOf("Bourke Street", "William Street")),
            ),
        )
    }
}
