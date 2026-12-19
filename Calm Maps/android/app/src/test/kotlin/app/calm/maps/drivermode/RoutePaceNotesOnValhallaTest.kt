package app.calm.maps.drivermode

import app.calm.maps.core.drivermode.GradeScale
import app.calm.maps.core.drivermode.PaceNotes
import app.calm.maps.core.drivermode.RoutePaceNotes
import app.calm.maps.core.trip.ManeuverType
import app.calm.maps.data.routing.ValhallaJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Pace notes on real routes from FOSSGIS's Valhalla, parsed as the app parses them:
 * - `valhalla-melbourne-cbd-date-time.json`: Flinders St at Swanston St to Queen Victoria Market, square city blocks
 *   (Victoria St leaves Elizabeth St at about 60°).
 * - `valhalla-black-spur.json` (fetched 2026-12-19, request beside it): Healesville over the Black Spur (Maroondah
 *   Hwy) to Narbethong, 22.7 km: five town turns, then one 22 km manoeuvre through bends mapped with sparse points.
 */
class RoutePaceNotesOnValhallaTest {
    private val six = GradeScale.ONE_TO_SIX

    private fun route(name: String) = ValhallaJson.routes(
        requireNotNull(javaClass.classLoader!!.getResource("routing/$name")).readText(),
    ).first()

    @Test
    fun `through the city grid every turn of the route is called, where the router puts it`() {
        val route = route("valhalla-melbourne-cbd-date-time.json")
        val notes = RoutePaceNotes.build(route)
        assertEquals(
            listOf("square right", "square right", "square left", "easy left", "square left", "square left"),
            notes.map { PaceNotes.text(it, six) },
        )
        val turns = route.maneuvers.filter { it.type == ManeuverType.TURN }
        notes.zip(turns).forEach { (note, turn) ->
            assertTrue("${note.startMetres} vs ${turn.distanceAlongRouteMetres}", abs(note.startMetres - turn.distanceAlongRouteMetres) < 20)
        }
    }

    @Test
    fun `over the Black Spur the bends are called, the town turns are junctions and the highway has none`() {
        val route = route("valhalla-black-spur.json")
        val notes = RoutePaceNotes.build(route)
        val highwayStarts = route.maneuvers.last { it.type == ManeuverType.TURN }.distanceAlongRouteMetres
        val (town, highway) = notes.partition { it.startMetres < highwayStarts + 30 }
        // The town turns: Blannin St, Green St, Symons St and Green St (a jog across), then onto the highway.
        assertEquals(5, town.sumOf { n -> n.corners.count { it.junction != null } })
        assertTrue(highway.all { n -> n.corners.all { it.junction == null } })
        // Twenty-odd kilometres of bends, none of them a hairpin: no call tighter than 2 on the 1–6 scale.
        assertTrue("${highway.size} calls", highway.size in 30..60)
        val bends = highway.flatMap { it.corners }
        assertTrue(bends.minOf { it.radiusMetres }.toString(), bends.all { six.grade(it.radiusMetres) >= 2 })
    }
}
