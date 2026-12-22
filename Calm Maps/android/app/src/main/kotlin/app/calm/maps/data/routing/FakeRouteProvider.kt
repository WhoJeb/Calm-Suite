package app.calm.maps.data.routing

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.geo.METRES_PER_DEGREE
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.trip.Leg
import app.calm.maps.core.trip.Maneuver
import app.calm.maps.core.trip.ManeuverModifier
import app.calm.maps.core.trip.ManeuverModifier.LEFT
import app.calm.maps.core.trip.ManeuverModifier.RIGHT
import app.calm.maps.core.trip.ManeuverType
import app.calm.maps.core.trip.Route
import app.calm.maps.core.trip.TravelMode
import app.calm.maps.core.trip.Trip
import java.time.LocalDateTime
import kotlin.math.cos

/**
 * Canned routes that look like mockup 05 (and drive like mockup 06), for previews and tests only: the app routes with
 * [ValhallaOnlineRouteProvider]. Three choices in Newtown, Sydney, to Marlowe & Finch on Smith St.
 *
 * - 4 min, 1.2 km, via King St (Enmore Rd → right King St → left Church St → right Simmons St → left Smith St);
 * - 5 min, 1.4 km, via Enmore Rd;
 * - 7 min, 1.9 km, via Wilson St, with the fewest turns.
 *
 * Walking and cycling get the first route at walking (15 min) and cycling (5 min) times. The streets are laid out on a
 * made-up grid near the real ones; they won't sit exactly on the map's roads. Whatever the trip and start, the
 * answer is the same.
 */
class FakeRouteProvider : RouteProvider {
    override suspend fun routes(start: LatLng, trip: Trip, departure: LocalDateTime, choices: Boolean): List<Route> {
        val arriveAt = trip.destination?.name ?: DESTINATION.name
        return when (trip.mode) {
            TravelMode.DRIVING -> if (choices && trip.stops.size <= 1) {
                listOf(KING_ST, ENMORE_RD, WILSON_ST).map { it.build(arriveAt) }
            } else {
                listOf(KING_ST.build(arriveAt))
            }
            TravelMode.WALKING -> listOf(KING_ST.copy(seconds = 900.0).build(arriveAt))
            TravelMode.CYCLING -> listOf(KING_ST.copy(seconds = 300.0).build(arriveAt))
        }
    }

    /** A route drawn as stretches of street on a grid of metres east (x) and north (y) of [ORIGIN]. */
    private data class Canned(val seconds: Double, val stretches: List<Stretch>) {
        fun build(arriveAt: String?): Route {
            val points = listOf(0.0 to 0.0) + stretches.map { it.toX to it.toY }
            val geometry = points.map { (x, y) -> at(x, y) }
            val lengths = points.zipWithNext { (x1, y1), (x2, y2) -> Math.hypot(x2 - x1, y2 - y1) }
            var along = 0.0
            val maneuvers = buildList {
                stretches.forEachIndexed { i, stretch ->
                    val type = if (i == 0) ManeuverType.DEPART else ManeuverType.TURN
                    add(Maneuver(type, stretch.turn, stretch.street, lengths[i], along, geometry[i]))
                    along += lengths[i]
                }
                add(Maneuver(ManeuverType.ARRIVE, null, null, 0.0, along, geometry.last(), stopName = arriveAt))
            }
            return Route(listOf(Leg(maneuvers, along, seconds, geometry)), geometry)
        }
    }

    /** A stretch of [street], entered by turning [turn] (null for the first), running to ([toX], [toY]). */
    private data class Stretch(val turn: ManeuverModifier?, val street: String, val toX: Double, val toY: Double)

    companion object {
        /** The start, on Enmore Rd in Newtown (the mockups' suburb). */
        val ORIGIN = LatLng(-33.8986, 151.1760)

        /** Mockup 05's destination. */
        val DESTINATION = Place(
            point = at(540.0, -660.0),
            name = "Marlowe & Finch",
            address = Address(houseNumber = "12", street = "Smith St", locality = "Newtown", state = "NSW", postcode = "2042"),
            category = "cafe",
            source = PlaceSource.USER,
        )

        private val KING_ST = Canned(
            seconds = 240.0,
            stretches = listOf(
                Stretch(null, "Enmore Rd", 300.0, 0.0),
                Stretch(RIGHT, "King St", 300.0, -520.0),
                Stretch(LEFT, "Church St", 390.0, -520.0),
                Stretch(RIGHT, "Simmons St", 390.0, -660.0),
                Stretch(LEFT, "Smith St", 540.0, -660.0),
            ),
        )

        private val ENMORE_RD = Canned(
            seconds = 300.0,
            stretches = listOf(
                Stretch(null, "Enmore Rd", 580.0, 0.0),
                Stretch(RIGHT, "Edgeware Rd", 580.0, -330.0),
                Stretch(LEFT, "Lennox St", 640.0, -330.0),
                Stretch(RIGHT, "Alice St", 640.0, -660.0),
                Stretch(RIGHT, "Smith St", 540.0, -660.0),
            ),
        )

        private val WILSON_ST = Canned(
            seconds = 420.0,
            stretches = listOf(
                Stretch(null, "Enmore Rd", 150.0, 0.0),
                Stretch(RIGHT, "Wilson St", 150.0, -1010.0),
                Stretch(LEFT, "Bray St", 540.0, -1010.0),
                Stretch(LEFT, "Phillip St", 540.0, -660.0),
            ),
        )

        private fun at(x: Double, y: Double): LatLng = LatLng(
            ORIGIN.lat + y / METRES_PER_DEGREE,
            ORIGIN.lng + x / (METRES_PER_DEGREE * cos(Math.toRadians(ORIGIN.lat))),
        )
    }
}
