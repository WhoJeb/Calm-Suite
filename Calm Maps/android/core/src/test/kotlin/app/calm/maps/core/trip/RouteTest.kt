package app.calm.maps.core.trip

import app.calm.maps.core.geo.LatLng
import kotlin.test.Test
import kotlin.test.assertEquals

class RouteTest {
    private val a = LatLng(-37.8180, 144.9650)
    private val b = LatLng(-37.8160, 144.9640)
    private val c = LatLng(-37.8150, 144.9670)

    private val toServo = Leg(
        maneuvers = listOf(
            Maneuver(ManeuverType.DEPART, null, "Flinders Street", 250.0, 0.0, a),
            Maneuver(ManeuverType.ARRIVE, null, null, 0.0, 250.0, b, stopName = "Servo"),
        ),
        distanceMetres = 250.0,
        durationSeconds = 40.0,
        geometry = listOf(a, b),
    )
    private val toMums = Leg(
        maneuvers = listOf(
            Maneuver(ManeuverType.DEPART, null, "Elizabeth Street", 300.0, 250.0, b),
            Maneuver(ManeuverType.ARRIVE, null, null, 0.0, 550.0, c, stopName = "Mum's"),
        ),
        distanceMetres = 300.0,
        durationSeconds = 50.0,
        geometry = listOf(b, c),
    )
    private val route = Route(legs = listOf(toServo, toMums), geometry = listOf(a, b, c))

    @Test
    fun maneuversRunInOrderAcrossLegs() {
        assertEquals(
            listOf("Flinders Street", null, "Elizabeth Street", null),
            route.maneuvers.map { it.streetName },
        )
        assertEquals(listOf(0.0, 250.0, 250.0, 550.0), route.maneuvers.map { it.distanceAlongRouteMetres })
    }

    @Test
    fun totalsAddUpTheLegs() {
        assertEquals(550.0, route.distanceMetres)
        assertEquals(90.0, route.durationSeconds)
    }

    @Test
    fun theFullShapeIsKeptPointForPoint() {
        assertEquals(listOf(a, b, c), route.geometry)
    }
}
