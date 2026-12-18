package app.calm.maps.core.trip

import app.calm.maps.core.geo.LatLng

/**
 * What the router returns for a [Trip]: one leg per stop, plus the whole route's shape.
 *
 * Plain data with no Valhalla or Ferrostar types; an adapter maps their OSRM-format output into it
 * (ADR 0007 decisions 2–3). Shapes are full precision and never simplified: Driver mode reads
 * corners from them.
 */
data class Route(
    val legs: List<Leg>,
    val geometry: List<LatLng>,
) {
    /** Every manoeuvre of every leg, in driving order. Guidance indexes into this list. */
    val maneuvers: List<Maneuver> get() = legs.flatMap { it.maneuvers }
    val distanceMetres: Double get() = legs.sumOf { it.distanceMetres }
    val durationSeconds: Double get() = legs.sumOf { it.durationSeconds }
}

/** The path between two neighbouring stops; it ends with an [ManeuverType.ARRIVE]. */
data class Leg(
    val maneuvers: List<Maneuver>,
    val distanceMetres: Double,
    val durationSeconds: Double,
    val geometry: List<LatLng>,
)

data class Maneuver(
    val type: ManeuverType,
    /** Which way it goes; null where the router gives none (depart, arrive). */
    val modifier: ManeuverModifier?,
    /** The street the manoeuvre puts you on, as the map data names it (may be abbreviated). */
    val streetName: String?,
    /** Distance from this manoeuvre to the next one. */
    val distanceToNextMetres: Double,
    /** Where it starts, as distance from the start of the route. */
    val distanceAlongRouteMetres: Double,
    /** Where it happens on the map. */
    val location: LatLng,
    /** Lanes at this manoeuvre, left to right; empty where the map has none. */
    val lanes: List<Lane> = emptyList(),
    /** Roundabout or motorway exit number, where there is one. */
    val exitNumber: Int? = null,
    /** For [ManeuverType.ARRIVE]: the stop's name ("Mum's"), if it has one. */
    val stopName: String? = null,
)

enum class ManeuverType {
    DEPART,
    ARRIVE,
    TURN,
    /** Carry on in the same direction; a turn only if [Maneuver.modifier] isn't straight. */
    CONTINUE,
    /** The road changes name; never a turn. */
    NEW_NAME,
    MERGE,
    ON_RAMP,
    OFF_RAMP,
    FORK,
    END_OF_ROAD,
    ROUNDABOUT,
    EXIT_ROUNDABOUT,
    FERRY,
}

enum class ManeuverModifier { UTURN, SHARP_RIGHT, RIGHT, SLIGHT_RIGHT, STRAIGHT, SLIGHT_LEFT, LEFT, SHARP_LEFT }

/** One lane: the directions it allows, whether it suits this manoeuvre and which arrow is the one to take. */
data class Lane(
    val directions: Set<ManeuverModifier>,
    val valid: Boolean,
    val active: ManeuverModifier? = null,
)
