package app.calm.maps.core.guidance

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.trip.Maneuver
import app.calm.maps.core.trip.ManeuverModifier
import app.calm.maps.core.trip.ManeuverType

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
            Geo.distanceMetres(site.location, maneuver.location) <= MATCH_RADIUS_METRES &&
                (street == null || site.streets.any { normalise(it) == street })
        }
    }

    private fun normalise(street: String) = Speech.street(street).lowercase()

    companion object {
        /** How close a turn must be to a listed intersection to match. Tune against real routes. */
        const val MATCH_RADIUS_METRES = 30.0

        val NONE = HookTurnList(emptyList())

        /**
         * Melbourne CBD intersections with hook turns. There is no published list: the Department of Transport and
         * Planning only says hook turns apply where the "right turn from left only" sign is shown (about 49 sites in
         * the City of Melbourne, RACV), and data.vic.gov.au and City of Melbourne open data have no dataset of them.
         *
         * Positions are the centre of the nodes the two named streets' OSM ways share, read from Overpass on
         * 2026-12-19 (`node(w.a)->.na; node(w.b)->.nb; node.na.nb;` inside the CBD box). The first three were seeds
         * estimated from the street grid, 25–65 m out; they are corrected here. Whether each is signed:
         *
         * - Flinders St / Elizabeth St, Collins St / William St, Bourke St / William St: the original seeds, believed
         *   signed but not confirmed by a source. OSM nodes 2165149751, 8956411083; 2189145381/90/94, 2189145403;
         *   2189145380/97/99, 2189145404.
         * - La Trobe St / William St: a dated, geotagged photo of a bus "waiting to execute a hook turn from La Trobe
         *   Street into William Street" (Wikimedia Commons, 2026-08-14,
         *   https://commons.wikimedia.org/wiki/File:Kinetic_electric_bus_number_3045_operating_a_Route_220_service_to_Sunshine_waiting_to_execute_a_hook_turn_from_La_Trobe_Street_into_William_Street,_Melbourne.jpg).
         *   OSM nodes 2189145385/86/88, 2189145408.
         * - La Trobe St / Exhibition St: OSM `turn:lanes` on La Trobe St ways 1312349166 and 1312349167 list a right
         *   lane before the through lanes inside the intersection, the way the OSM community has settled on for a hook
         *   turn (https://community.openstreetmap.org/t/how-to-tag-hook-turns/133992). Position from those ways.
         * - Elizabeth St / A'Beckett St: the same `turn:lanes` pattern on ways 1458571609 and 1458571610 (the example in
         *   that discussion, December 2025). OSM nodes 9086096503, 9086096504.
         *
         * Volunteer-mapped tags and a photo are not an official list: more sites need a DTP / City of Melbourne list,
         * or street-level imagery of the R2-21 signs, to be added with confidence.
         */
        val MELBOURNE_CBD_SEEDS = HookTurnList(
            listOf(
                HookTurnSite(LatLng(-37.81811, 144.96496), setOf("Flinders Street", "Elizabeth Street")),
                HookTurnSite(LatLng(-37.81764, 144.95911), setOf("Collins Street", "William Street")),
                HookTurnSite(LatLng(-37.81567, 144.95821), setOf("Bourke Street", "William Street")),
                HookTurnSite(LatLng(-37.81175, 144.95642), setOf("La Trobe Street", "William Street")),
                HookTurnSite(LatLng(-37.80810, 144.96869), setOf("La Trobe Street", "Exhibition Street")),
                HookTurnSite(LatLng(-37.80924, 144.96086), setOf("Elizabeth Street", "A'Beckett Street")),
            ),
        )
    }
}
