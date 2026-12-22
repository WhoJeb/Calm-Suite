package app.calm.maps.core.drivermode

import app.calm.maps.core.trip.GpsFix
import app.calm.maps.core.trip.ManeuverModifier.LEFT
import app.calm.maps.core.trip.ManeuverModifier.RIGHT
import app.calm.maps.core.trip.ManeuverType.TURN
import app.calm.maps.core.trip.Route
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pace notes alongside a drive on a road route: when each call is said, and carrying on after a reroute. */
class RoutePaceTest {
    private val six = GradeScale.ONE_TO_SIX

    /** Square left at 400 m, a 3 right at about 820 m, square right at about 1290 m. */
    private fun roads() = Roads().straight(400.0).junction(TURN, LEFT, 90.0).straight(400.0).bend(45.0, -90.0)
        .straight(400.0).junction(TURN, RIGHT, -90.0).straight(400.0)

    /** Drives [route] from [from] to [to] metres along at [speed], a fix a second; every step taken. */
    private fun drive(
        pace: RoutePace, state: RoutePaceState, route: Route, speed: Double, from: Double = 0.0, to: Double = Double.MAX_VALUE, startMillis: Long = 0,
    ): List<Pair<Double, RoutePaceStep>> {
        val path = CoursePath.of(route.geometry, closed = false)
        var s = from
        var t = startMillis
        var st = state
        val out = mutableListOf<Pair<Double, RoutePaceStep>>()
        while (s <= minOf(to, path.lengthMetres)) {
            val i = path.indexAt(s)
            val step = pace.step(st, GpsFix(path.toLatLng(path.xs[i], path.ys[i]), t, speedMps = speed))
            st = step.state
            out += s to step
            s += speed
            t += 1_000
        }
        return out
    }

    @Test
    fun `along a route each call is said once, seconds before it, never late`() {
        val route = roads().route()
        val pace = RoutePace(route, six)
        assertEquals(listOf("square left", "3 right", "square right"), pace.notes.map { PaceNotes.text(it, six) })
        for (speed in listOf(12.0, 25.0)) {
            val said = drive(pace, pace.start, route, speed).filter { it.second.say != null }
            assertEquals(3, said.sumOf { it.second.said.size }, "at $speed: ${said.map { it.second.say }}")
            said.forEach { (at, step) ->
                val due = step.said.first().distanceMetres
                assertTrue(due > 0 && due <= maxOf(speed * 4, 40.0) + speed, "at $at: ${step.say} ($due m)")
            }
        }
    }

    @Test
    fun `the screen shows the next two calls with how far they are`() {
        val route = roads().route()
        val pace = RoutePace(route, six)
        val first = drive(pace, pace.start, route, 20.0, to = 100.0).last().second
        assertEquals(listOf("square left", "3 right"), first.next.map { it.text })
        assertEquals(300.0, first.next.first().distanceMetres, 5.0)
    }

    @Test
    fun `after a reroute the notes come from the new route and nothing already said is said again`() {
        val route = roads().route()
        val pace = RoutePace(route, six)
        // Up to 30 m short of the square left: its call has been said.
        val before = drive(pace, pace.start, route, 15.0, to = 370.0)
        assertEquals("square left", before.mapNotNull { it.second.say }.single())
        // The router's new route starts where the car is and happens to follow the same roads.
        val path = CoursePath.of(route.geometry, closed = false)
        val here = before.last().first
        val fresh = Roads(path.toLatLng(path.xs[path.indexAt(here)], path.ys[path.indexAt(here)])).straight(400.0 - here)
            .junction(TURN, LEFT, 90.0).straight(400.0).bend(45.0, -90.0).straight(400.0).junction(TURN, RIGHT, -90.0).straight(400.0)
            .route()
        val (next, state) = pace.rerouted(fresh, before.last().second.state)
        assertEquals(listOf("square left", "3 right", "square right"), next.notes.map { PaceNotes.text(it, six) })
        assertEquals(0.0, state.progress.alongMetres, 5.0)
        val after = drive(next, state, fresh, 15.0, startMillis = 30_000)
        assertEquals(listOf("3 right", "square right"), after.flatMap { it.second.said }.map { PaceNotes.text(it.note, six) })
    }

    @Test
    fun `a reroute onto other roads calls the new roads from where the car is`() {
        val route = roads().route()
        val pace = RoutePace(route, six)
        val before = drive(pace, pace.start, route, 15.0, to = 200.0)
        val path = CoursePath.of(route.geometry, closed = false)
        val here = before.last().first
        val fresh = Roads(path.toLatLng(path.xs[path.indexAt(here)], path.ys[path.indexAt(here)])).straight(100.0)
            .junction(TURN, RIGHT, -90.0).straight(400.0).route()
        val (next, state) = pace.rerouted(fresh, before.last().second.state)
        val said = drive(next, state, fresh, 15.0, startMillis = 20_000).mapNotNull { it.second.say }
        assertEquals(listOf("square right"), said)
    }

    @Test
    fun `off the route nothing is said`() {
        val route = roads().route()
        val pace = RoutePace(route, six)
        val path = CoursePath.of(route.geometry, closed = false)
        var state = pace.start
        var said = 0
        // Driving a parallel road 80 m to the side.
        for (k in 0..25) {
            val i = path.indexAt(k * 15.0)
            val step = pace.step(state, GpsFix(path.toLatLng(path.xs[i], path.ys[i] + 80), k * 1_000L, speedMps = 15.0))
            state = step.state
            if (step.say != null) said++
        }
        assertEquals(0, said)
    }
}
