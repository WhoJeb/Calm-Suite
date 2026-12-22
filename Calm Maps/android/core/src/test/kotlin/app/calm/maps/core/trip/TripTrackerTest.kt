package app.calm.maps.core.trip

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.geo.METRES_PER_DEGREE
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Following a GPS fix along a route: snapping, progress, the next manoeuvre, going off route and arriving.
 *
 * Routes are drawn on a grid of metres east (x) and north (y) of a corner in Melbourne's CBD, so expected distances
 * can be read straight off the drawing.
 */
class TripTrackerTest {

    /** East 300 m on Flinders St, right (south) 200 m on Elizabeth St, arrive at "Servo". */
    private val oneTurn = route(
        leg(
            "Servo",
            0.0 to 0.0, 300.0 to 0.0, 300.0 to -200.0,
            streets = listOf("Flinders St", "Elizabeth St"),
            turns = listOf(ManeuverModifier.RIGHT),
            seconds = 60.0,
        ),
    )

    @Test
    fun `a fix on the route gives the distance along it and the next manoeuvre`() {
        val tracker = TripTracker(oneTurn)
        val p = tracker.update(tracker.start, fix(120.0, 0.0, t = 1))
        assertEquals(TrackingStatus.ON_ROUTE, p.status)
        assertEquals(120.0, p.alongMetres, 1.0)
        assertEquals(ManeuverType.TURN, oneTurn.maneuvers[p.maneuverIndex].type)
        assertEquals("Elizabeth St", oneTurn.maneuvers[p.maneuverIndex].streetName)
        assertEquals(180.0, p.distanceToManeuverMetres, 1.0)
        assertEquals(380.0, p.remainingMetres, 1.0)
    }

    @Test
    fun `progress is also given along the drawn shape, for matching alerts to it`() {
        // The router says 1 km where the shape measures 500 m: router metres are doubled, shape metres aren't.
        val stretched = oneTurn.copy(legs = oneTurn.legs.map { leg ->
            leg.copy(
                distanceMetres = 1000.0,
                maneuvers = leg.maneuvers.map { it.copy(distanceAlongRouteMetres = it.distanceAlongRouteMetres * 2) },
            )
        })
        val tracker = TripTracker(stretched)
        val p = tracker.update(tracker.start, fix(100.0, 0.0, t = 1))
        assertEquals(200.0, p.alongMetres, 2.0)
        assertEquals(100.0, p.alongShapeMetres, 1.0)
        assertEquals(500.0, tracker.shapeLengthMetres, 1.0)
    }

    @Test
    fun `a fix beside the road snaps onto it and stays on route`() {
        val tracker = TripTracker(oneTurn)
        val p = tracker.update(tracker.start, fix(200.0, 15.0, t = 1))
        assertEquals(TrackingStatus.ON_ROUTE, p.status)
        assertEquals(200.0, p.alongMetres, 1.0)
        assertEquals(15.0, p.offsetMetres, 1.0)
    }

    @Test
    fun `more than 40 m off the route for more than 5 s is off route`() {
        val tracker = TripTracker(oneTurn)
        var p = tracker.update(tracker.start, fix(100.0, 0.0, t = 0))
        p = tracker.update(p, fix(110.0, 60.0, t = 1))
        assertEquals(TrackingStatus.ON_ROUTE, p.status, "just left the road")
        p = tracker.update(p, fix(115.0, 70.0, t = 5))
        assertEquals(TrackingStatus.ON_ROUTE, p.status, "4 s off")
        p = tracker.update(p, fix(120.0, 80.0, t = 7))
        assertEquals(TrackingStatus.OFF_ROUTE, p.status, "6 s off")
    }

    @Test
    fun `coming back to the route before the time is up resets the clock`() {
        val tracker = TripTracker(oneTurn)
        var p = tracker.update(tracker.start, fix(100.0, 60.0, t = 0))
        p = tracker.update(p, fix(110.0, 60.0, t = 4))
        p = tracker.update(p, fix(120.0, 5.0, t = 5))
        p = tracker.update(p, fix(130.0, 60.0, t = 6))
        p = tracker.update(p, fix(140.0, 60.0, t = 10))
        assertEquals(TrackingStatus.ON_ROUTE, p.status)
    }

    @Test
    fun `the off-route distance and time can be tuned`() {
        val tracker = TripTracker(oneTurn, TrackingRules(offRouteMetres = 20.0, offRouteSeconds = 2.0))
        var p = tracker.update(tracker.start, fix(100.0, 25.0, t = 0))
        p = tracker.update(p, fix(110.0, 25.0, t = 3))
        assertEquals(TrackingStatus.OFF_ROUTE, p.status)
    }

    @Test
    fun `a vague fix neither starts nor finishes the off-route clock`() {
        val tracker = TripTracker(oneTurn)
        var p = tracker.update(tracker.start, fix(100.0, 0.0, t = 0))
        p = tracker.update(p, fix(110.0, 80.0, t = 1, accuracy = 120.0))
        p = tracker.update(p, fix(120.0, 80.0, t = 9, accuracy = 120.0))
        assertEquals(TrackingStatus.ON_ROUTE, p.status)
    }

    @Test
    fun `within 30 m of the destination along the route is arrived, and stays arrived`() {
        val tracker = TripTracker(oneTurn)
        var p = tracker.update(tracker.start, fix(300.0, -150.0, t = 1))
        assertEquals(TrackingStatus.ON_ROUTE, p.status)
        p = tracker.update(p, fix(300.0, -175.0, t = 3))
        assertEquals(TrackingStatus.ARRIVED, p.status)
        assertEquals(ManeuverType.ARRIVE, oneTurn.maneuvers[p.maneuverIndex].type)
        p = tracker.update(p, fix(380.0, -260.0, t = 30))
        assertEquals(TrackingStatus.ARRIVED, p.status, "parking around the corner")
    }

    @Test
    fun `pulling in beside the destination off the road is arrived too`() {
        val tracker = TripTracker(oneTurn)
        var p = tracker.update(tracker.start, fix(300.0, -150.0, t = 1))
        p = tracker.update(p, fix(320.0, -195.0, t = 3))
        assertEquals(TrackingStatus.ARRIVED, p.status)
    }

    /** Two stops: "Servo" at the end of Flinders St, then "Mum's" 200 m south. */
    private val twoStops = route(
        leg("Servo", 0.0 to 0.0, 300.0 to 0.0, streets = listOf("Flinders St"), turns = emptyList(), seconds = 30.0),
        leg("Mum's", 300.0 to 0.0, 300.0 to -200.0, streets = listOf("Elizabeth St"), turns = emptyList(), seconds = 40.0),
    )

    @Test
    fun `passing a stop moves on to the next leg without arriving`() {
        val tracker = TripTracker(twoStops)
        var p = tracker.update(tracker.start, fix(150.0, 0.0, t = 1))
        assertEquals(0, p.legIndex)
        assertEquals("Servo", twoStops.maneuvers[p.maneuverIndex].stopName)
        assertEquals(15.0 + 40.0, p.remainingSeconds, 0.5)
        p = tracker.update(p, fix(300.0, -100.0, t = 20))
        assertEquals(TrackingStatus.ON_ROUTE, p.status)
        assertEquals(1, p.legIndex)
        assertEquals("Mum's", twoStops.maneuvers[p.maneuverIndex].stopName)
        assertEquals(100.0, p.distanceToManeuverMetres, 1.0)
        assertEquals(20.0, p.remainingSeconds, 0.5)
    }

    /** Out along Swanston St and back on the other side of the same road, 10 m apart. */
    private val outAndBack = route(
        leg(
            "Home",
            0.0 to 0.0, 400.0 to 0.0, 400.0 to -10.0, 0.0 to -10.0,
            streets = listOf("Swanston St", "Little St", "Swanston St"),
            turns = listOf(ManeuverModifier.RIGHT, ManeuverModifier.RIGHT),
            seconds = 120.0,
        ),
    )

    @Test
    fun `where the route passes a spot twice, progress follows the drive so far`() {
        val tracker = TripTracker(outAndBack)
        var p = tracker.update(tracker.start, fix(100.0, -4.0, t = 1))
        assertEquals(100.0, p.alongMetres, 2.0, "on the way out")
        p = tracker.update(p, fix(200.0, -6.0, t = 9))
        assertEquals(200.0, p.alongMetres, 2.0, "still on the way out, nearer the far side")
        p = tracker.update(p, fix(395.0, -5.0, t = 25))
        p = tracker.update(p, fix(300.0, -6.0, t = 33))
        assertEquals(510.0, p.alongMetres, 2.0, "on the way back")
    }

    @Test
    fun `progress doesn't slide backwards when the fix jitters`() {
        val tracker = TripTracker(oneTurn)
        var p = tracker.update(tracker.start, fix(150.0, 0.0, t = 1))
        p = tracker.update(p, fix(146.0, 3.0, t = 2, speed = 0.0))
        assertEquals(150.0, p.alongMetres, 0.5)
    }

    @Test
    fun `with no speed from the receiver, speed comes from the last two fixes`() {
        val tracker = TripTracker(oneTurn)
        var p = tracker.update(tracker.start, fix(100.0, 0.0, t = 10, speed = null))
        p = tracker.update(p, fix(115.0, 0.0, t = 11, speed = null))
        assertEquals(15.0, p.speedMps, 0.5)
    }

    // ------------------------------------------------------------------ helpers

    @Test
    fun `parked, a Wi-Fi fix between GPS fixes doesn't make the speed jump`() {
        val tracker = TripTracker(oneTurn)
        var p = tracker.update(tracker.start, fix(100.0, 0.0, t = 10, speed = 0.0))
        for (i in 0 until 20) {
            val now = 11_000L + i * 1_000L
            p = tracker.update(p, GpsFix(at(100.0, 0.0), now, speedMps = 0.0, accuracyMetres = 12.0))
            // 25 m off and 300 ms later: 83 m/s when divided out.
            p = tracker.update(p, GpsFix(at(125.0, 0.0), now + 300, speedMps = null, accuracyMetres = 11.0))
            assertEquals(0.0, p.speedMps, 0.0)
        }
    }

    @Test
    fun `with GPS gone, fixes that differ by less than their error are standing still`() {
        val tracker = TripTracker(oneTurn)
        var p = tracker.update(tracker.start, fix(100.0, 0.0, t = 0, speed = 0.0))
        p = tracker.update(p, GpsFix(at(100.0, 0.0), 10_000, accuracyMetres = 20.0))
        p = tracker.update(p, GpsFix(at(130.0, 0.0), 11_000, accuracyMetres = 20.0))
        assertEquals(0.0, p.speedMps, 0.0)
    }

    @Test
    fun `stopped beside the road for 10 s is pulled over, at the lights or driving past is not`() {
        val tracker = TripTracker(oneTurn)
        var p = tracker.update(tracker.start, fix(100.0, 25.0, t = 0, speed = 0.0))
        assertTrue(p.besideRoad)
        assertFalse(p.pulledOver)
        p = tracker.update(p, fix(100.0, 25.0, t = 10, speed = 0.0))
        assertTrue(p.pulledOver)
        assertEquals(TrackingStatus.ON_ROUTE, p.status)
        p = tracker.update(p, fix(105.0, 25.0, t = 11, speed = 4.0))
        assertFalse(p.pulledOver)

        p = tracker.update(tracker.start, fix(100.0, 4.0, t = 0, speed = 0.0))
        p = tracker.update(p, fix(100.0, 4.0, t = 60, speed = 0.0))
        assertFalse(p.besideRoad)
        assertFalse(p.pulledOver)
    }

    private fun fix(x: Double, y: Double, t: Long, speed: Double? = 12.0, accuracy: Double? = 5.0, bearing: Double? = null) =
        GpsFix(at(x, y), timeMillis = t * 1000, speedMps = speed, bearingDegrees = bearing, accuracyMetres = accuracy)

    /**
     * A leg through [points] (metres on the grid): it departs onto the first street, turns [turns] onto each next
     * street at each corner, and arrives at [stop].
     */
    private fun leg(
        stop: String,
        vararg points: Pair<Double, Double>,
        streets: List<String>,
        turns: List<ManeuverModifier>,
        seconds: Double,
    ) = Spec(stop, points.toList(), streets, turns, seconds)

    private data class Spec(
        val stop: String,
        val points: List<Pair<Double, Double>>,
        val streets: List<String>,
        val turns: List<ManeuverModifier>,
        val seconds: Double,
    )

    private fun route(vararg specs: Spec): Route {
        var along = 0.0
        val built = specs.map { spec ->
            val lengths = spec.points.zipWithNext { (x1, y1), (x2, y2) -> Math.hypot(x2 - x1, y2 - y1) }
            val geometry = spec.points.map { (x, y) -> at(x, y) }
            val start = along
            val maneuvers = buildList {
                lengths.forEachIndexed { i, length ->
                    val type = if (i == 0) ManeuverType.DEPART else ManeuverType.TURN
                    val modifier = if (i == 0) null else spec.turns[i - 1]
                    add(Maneuver(type, modifier, spec.streets[i], length, along, geometry[i]))
                    along += length
                }
                add(Maneuver(ManeuverType.ARRIVE, null, null, 0.0, along, geometry.last(), stopName = spec.stop))
            }
            Leg(maneuvers, along - start, spec.seconds, geometry)
        }
        val geometry = built.fold(emptyList<LatLng>()) { all, leg ->
            if (all.isNotEmpty() && leg.geometry.first() == all.last()) all + leg.geometry.drop(1) else all + leg.geometry
        }
        return Route(built, geometry)
    }

    private companion object {
        val ORIGIN = LatLng(-37.8180, 144.9600)

        fun at(x: Double, y: Double) = LatLng(
            ORIGIN.lat + y / METRES_PER_DEGREE,
            ORIGIN.lng + x / (METRES_PER_DEGREE * cos(Math.toRadians(ORIGIN.lat))),
        )
    }
}
