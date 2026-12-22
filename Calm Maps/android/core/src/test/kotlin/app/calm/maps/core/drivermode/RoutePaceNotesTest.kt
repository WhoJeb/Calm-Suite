package app.calm.maps.core.drivermode

import app.calm.maps.core.trip.ManeuverModifier.LEFT
import app.calm.maps.core.trip.ManeuverModifier.RIGHT
import app.calm.maps.core.trip.ManeuverModifier.SHARP_LEFT
import app.calm.maps.core.trip.ManeuverModifier.SLIGHT_LEFT
import app.calm.maps.core.trip.ManeuverModifier.SLIGHT_RIGHT
import app.calm.maps.core.trip.ManeuverModifier.STRAIGHT
import app.calm.maps.core.trip.ManeuverModifier.UTURN
import app.calm.maps.core.trip.ManeuverType.EXIT_ROUNDABOUT
import app.calm.maps.core.trip.ManeuverType.FORK
import app.calm.maps.core.trip.ManeuverType.NEW_NAME
import app.calm.maps.core.trip.ManeuverType.OFF_RAMP
import app.calm.maps.core.trip.ManeuverType.ROUNDABOUT
import app.calm.maps.core.trip.ManeuverType.TURN
import kotlin.test.Test
import kotlin.test.assertEquals

/** Calls on a road route (ADR 0009 amendment): the road's bends, and the route's junction turns in the same words. */
class RoutePaceNotesTest {
    private val six = GradeScale.ONE_TO_SIX

    private fun texts(roads: Roads) = RoutePaceNotes.build(roads.route()).map { PaceNotes.text(it, six) }

    @Test
    fun `a right-angle turn at a junction is called square`() {
        val roads = Roads().straight(400.0).junction(TURN, LEFT, 90.0).straight(400.0).junction(TURN, RIGHT, -90.0).straight(400.0)
        assertEquals(listOf("square left", "square right"), texts(roads))
    }

    @Test
    fun `junction turns are graded by how far they turn, whatever the router calls them`() {
        val roads = Roads().straight(400.0)
            .junction(TURN, SLIGHT_LEFT, 55.0).straight(400.0)
            .junction(TURN, RIGHT, -130.0).straight(400.0)
            .junction(TURN, SHARP_LEFT, 165.0).straight(400.0)
            .junction(TURN, SLIGHT_RIGHT, -20.0).straight(400.0)
        assertEquals(listOf("easy left", "acute right", "hairpin left", "keep right"), texts(roads))
    }

    @Test
    fun `forks and exits are keeps, roundabouts give the exit, U-turns are U-turns`() {
        val roads = Roads().straight(400.0)
            .junction(FORK, SLIGHT_RIGHT, -8.0).straight(400.0)
            .junction(OFF_RAMP, LEFT, 12.0).straight(400.0)
            .junction(ROUNDABOUT, null, -30.0).bend(15.0, 150.0).junction(EXIT_ROUNDABOUT, null, -30.0).straight(400.0)
            .junction(TURN, UTURN, 180.0).straight(400.0)
        val notes = RoutePaceNotes.build(roads.route())
        assertEquals(listOf("keep right", "keep left", "roundabout", "U-turn"), notes.map { PaceNotes.text(it, six).substringBefore(",") })
        assertEquals("roundabout in 200, exit 2", PaceNotes.spoken(notes[2].copy(corners = listOf(notes[2].corners[0].copy(exit = 2))), six, 210.0))
    }

    @Test
    fun `a road that only changes name, or carries straight on, isn't called`() {
        val roads = Roads().straight(400.0).junction(NEW_NAME, null, 0.0).straight(400.0).junction(FORK, STRAIGHT, 0.0).straight(400.0)
        assertEquals(emptyList(), texts(roads))
    }

    @Test
    fun `bends between junctions are graded as on a course, and a bend at a junction is the junction`() {
        val roads = Roads().straight(400.0).bend(30.0, -90.0).straight(400.0)
            .junction(TURN, LEFT, 45.0).bend(12.0, 45.0).straight(400.0)
        assertEquals(listOf("2 right", "square left"), texts(roads))
    }

    @Test
    fun `junctions chain with bends like corners do`() {
        val roads = Roads().straight(400.0).junction(TURN, LEFT, 90.0).straight(20.0).bend(45.0, -90.0).straight(400.0)
        assertEquals(listOf("square left into 3 right"), texts(roads))
    }

    @Test
    fun `there's no finish call on a route`() {
        val roads = Roads().straight(800.0)
        assertEquals(emptyList(), texts(roads))
    }
}
