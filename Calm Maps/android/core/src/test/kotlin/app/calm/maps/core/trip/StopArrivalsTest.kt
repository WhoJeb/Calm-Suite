package app.calm.maps.core.trip

import app.calm.maps.core.geo.LatLng
import kotlin.test.Test
import kotlin.test.assertEquals

/** A drive through several stops: passing one says so and carries on to the next leg. */
class StopArrivalsTest {
    private val a = LatLng(-37.8180, 144.9650)
    private val b = LatLng(-37.8160, 144.9640)
    private val c = LatLng(-37.8150, 144.9670)
    private val d = LatLng(-37.8100, 144.9700)

    private fun leg(from: LatLng, to: LatLng, alongStart: Double, stop: String?) = Leg(
        maneuvers = listOf(
            Maneuver(ManeuverType.DEPART, null, "Some St", 50.0, alongStart, from),
            Maneuver(ManeuverType.TURN, ManeuverModifier.LEFT, "Other St", 50.0, alongStart + 50.0, from),
            Maneuver(ManeuverType.ARRIVE, null, null, 0.0, alongStart + 100.0, to, stopName = stop),
        ),
        distanceMetres = 100.0,
        durationSeconds = 30.0,
        geometry = listOf(from, to),
    )

    // Manoeuvres 0-2 are the leg to the servo, 3-5 to work, 6-8 to Mum's.
    private val route = Route(listOf(leg(a, b, 0.0, "Servo"), leg(b, c, 100.0, null), leg(c, d, 200.0, "Mum's")), listOf(a, b, c, d))

    @Test
    fun eachManoeuvreBelongsToItsLeg() {
        assertEquals(listOf(0, 0, 0, 1, 1, 1, 2, 2, 2), route.maneuvers.indices.map { route.legOf(it) })
    }

    @Test
    fun nothingIsReachedWithinALeg() {
        assertEquals(emptyList<StopArrival>(), stopsReached(route, fromManeuver = 1, toManeuver = 2))
    }

    @Test
    fun passingAStopNamesItAndTheNextOne() {
        // Past the servo's arrival, the next manoeuvre is the turn on the following leg.
        val reached = stopsReached(route, fromManeuver = 2, toManeuver = 4)
        assertEquals(listOf(StopArrival(stopIndex = 0, name = "Servo", nextName = null)), reached)
        assertEquals("You've reached Servo. On to the next stop.", reached.single().spoken)
    }

    @Test
    fun aStopWithNoNameIsStillAnnounced() {
        val reached = stopsReached(route, fromManeuver = 4, toManeuver = 7).single()
        assertEquals(StopArrival(stopIndex = 1, name = null, nextName = "Mum's"), reached)
        assertEquals("You've reached your stop. Next, Mum's.", reached.spoken)
    }

    @Test
    fun skippingAheadReachesEveryStopPassed() {
        assertEquals(listOf(0, 1), stopsReached(route, fromManeuver = 1, toManeuver = 7).map { it.stopIndex })
    }

    @Test
    fun theDestinationIsNotAStopAlongTheWay() {
        // Arriving at the last stop is the drive's own arrival ("You've arrived"), not this.
        assertEquals(emptyList<StopArrival>(), stopsReached(route, fromManeuver = 7, toManeuver = 8))
        assertEquals(emptyList<StopArrival>(), stopsReached(route, fromManeuver = 8, toManeuver = 8))
    }
}
