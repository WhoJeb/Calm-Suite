package app.calm.maps.core.trip

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AlongRouteTest {
    // A straight road north along a meridian: 0.001° of latitude is about 111.2 m; 0.001° of longitude here about 88 m.
    private val startLat = -37.83
    private val lng = 144.96
    private val shape = (0..300).map { LatLng(startLat + it * 0.001, lng) } // about 33 km

    private fun north(m: Double) = startLat + m / 111_195.0
    private fun eastLng(m: Double) = lng + m / (111_195.0 * kotlin.math.cos(Math.toRadians(startLat)))

    /** A place [ahead] metres up the road and [side] metres east of it. */
    private fun place(name: String, ahead: Double, side: Double, locality: String? = null) = Place(
        point = LatLng(north(ahead), eastLng(side)),
        address = Address(locality = locality),
        name = name,
        category = "fuel",
        source = PlaceSource.OSM,
    )

    /** One leg; [turnEvery] metres between manoeuvres (short in town, long on a highway). */
    private fun route(turnEvery: Double): Route {
        val length = 33_360.0
        val maneuvers = generateSequence(0.0) { it + turnEvery }.takeWhile { it < length }.map { along ->
            Maneuver(
                type = if (along == 0.0) ManeuverType.DEPART else ManeuverType.TURN,
                modifier = ManeuverModifier.LEFT,
                streetName = null,
                distanceToNextMetres = turnEvery,
                distanceAlongRouteMetres = along,
                location = LatLng(north(along), lng),
            )
        }.toList() + Maneuver(ManeuverType.ARRIVE, null, null, 0.0, length, shape.last())
        return Route(listOf(Leg(maneuvers, length, 1_800.0, shape)), shape)
    }

    private val town = route(turnEvery = 400.0)
    private val highway = route(turnEvery = 10_000.0)

    @Test
    fun aPlaceJustOffTheRoadAheadIsFoundWithHowFarAheadItIs() {
        val found = AlongRoute.find(town, progressMetres = 0.0, places = listOf(place("Shell", 2_100.0, 50.0)))
        assertEquals(1, found.size)
        assertEquals(2_100.0, found.single().aheadMetres, 5.0)
        assertEquals(50.0, found.single().offRouteMetres, 2.0)
    }

    @Test
    fun placesBehindTheCarAreLeftOut() {
        val found = AlongRoute.find(town, progressMetres = 3_000.0, places = listOf(place("Behind", 2_000.0, 20.0)))
        assertTrue(found.isEmpty())
    }

    @Test
    fun aPlaceJustBehindTheCarIsNotAheadAtTheNextBend() {
        // 140 m behind and 200 m off: the start of the next segment ahead is only ~260 m from it, inside the corridor,
        // but the road passed closest to it behind the car.
        val found = AlongRoute.find(town, progressMetres = 3_200.0, places = listOf(place("Just behind", 3_060.0, 200.0)))
        assertTrue(found.isEmpty())
    }

    @Test
    fun aRouteThatComesBackPastAPlaceFindsItOnTheWayBack() {
        // Out 3 km north and back south on a line 100 m east: a place 50 m east of the outbound line, at 1 km.
        val out = (0..30).map { LatLng(startLat + it * 0.001, lng) }
        val back = (30 downTo 0).map { LatLng(startLat + it * 0.001, eastLng(100.0)) }
        val shape = out + back
        val loop = Route(listOf(Leg(emptyList(), 6_870.0, 900.0, shape)), shape)
        val found = AlongRoute.find(loop, progressMetres = 2_000.0, places = listOf(place("Cafe", 1_000.0, 50.0)), limitAt = { 50 })
        // Passed at 1 km on the way out; next on the way back: 3.34 km out, 90 m across, 2.34 km back.
        assertEquals(5_770.0, found.single().aheadMetres + 2_000.0, 50.0)
    }

    @Test
    fun aheadIsMeasuredFromTheCar() {
        val found = AlongRoute.find(town, progressMetres = 1_000.0, places = listOf(place("Shell", 3_100.0, 20.0)))
        assertEquals(2_100.0, found.single().aheadMetres, 5.0)
    }

    @Test
    fun inTownTheCorridorIsAbout500Metres() {
        val near = place("Near", 5_000.0, 450.0)
        val far = place("Far", 5_000.0, 700.0)
        val found = AlongRoute.find(town, 0.0, listOf(near, far))
        assertEquals(listOf("Near"), found.map { it.place.name })
    }

    @Test
    fun onAHighwayTheCorridorWidensToAbout2Km() {
        val wide = place("Roadhouse", 5_000.0, 1_800.0)
        val tooFar = place("Town", 5_000.0, 2_400.0)
        val found = AlongRoute.find(highway, 0.0, listOf(wide, tooFar))
        assertEquals(listOf("Roadhouse"), found.map { it.place.name })
    }

    @Test
    fun aKnownHighSpeedLimitMakesItAHighwayEvenWithCloseTurns() {
        val wide = place("Roadhouse", 5_000.0, 1_500.0)
        assertTrue(AlongRoute.find(town, 0.0, listOf(wide)).isEmpty())
        assertEquals(1, AlongRoute.find(town, 0.0, listOf(wide), limitAt = { 100 }).size)
    }

    @Test
    fun theDetourGrowsWithTheDistanceOffTheRoute() {
        val onRoad = AlongRoute.detourSeconds(0.0, highway = false)
        val off300 = AlongRoute.detourSeconds(300.0, highway = false)
        assertTrue(onRoad > 0.0, "pulling in and out still takes time")
        assertTrue(off300 > onRoad)
        // There and back, a bit longer than straight, at side-street speed.
        val expected = AlongRoute.TURN_IN_SECONDS + 2 * 300.0 * AlongRoute.ROAD_FACTOR / AlongRoute.TOWN_SIDE_ROAD_MPS
        assertEquals(expected, off300, 0.001)
    }

    @Test
    fun sideRoadsOffAHighwayAreQuickerPerMetre() {
        assertTrue(AlongRoute.detourSeconds(1_000.0, highway = true) < AlongRoute.detourSeconds(1_000.0, highway = false))
    }

    @Test
    fun minutesRoundToTheNearestWholeMinuteButNeverZero() {
        assertEquals(1, AlongRoute.minutes(10.0))
        assertEquals(1, AlongRoute.minutes(89.0))
        assertEquals(2, AlongRoute.minutes(91.0))
        assertEquals(3, AlongRoute.minutes(170.0))
    }

    @Test
    fun rankedByMinutesAddedThenByHowSoon() {
        val soonButFar = place("Soon, far off", 1_000.0, 450.0)
        val laterOnTheRoad = place("Later, on the road", 8_000.0, 10.0)
        val soonOnTheRoad = place("Soon, on the road", 3_000.0, 15.0)
        val found = AlongRoute.find(town, 0.0, listOf(soonButFar, laterOnTheRoad, soonOnTheRoad))
        assertEquals(listOf("Soon, on the road", "Later, on the road", "Soon, far off"), found.map { it.place.name })
    }

    @Test
    fun onlyLooksAsFarAheadAsAsked() {
        val found = AlongRoute.find(town, 0.0, listOf(place("Way ahead", 20_000.0, 10.0)), lookAheadMetres = 10_000.0)
        assertTrue(found.isEmpty())
    }

    @Test
    fun keepsAtMostTheMaximumNumberOfResults() {
        val many = (1..40).map { place("P$it", it * 500.0, 10.0) }
        assertEquals(AlongRoute.MAX_RESULTS, AlongRoute.find(town, 0.0, many).size)
    }

    @Test
    fun samplePointsCoverTheRoadAheadEvenly() {
        val points = AlongRoute.samplePoints(shape, progressMetres = 1_000.0, lookAheadMetres = 5_000.0, spacingMetres = 1_000.0)
        assertEquals(6, points.size) // 1 km, 2 km … 6 km along
        assertEquals(north(1_000.0), points.first().lat, 0.0001)
        assertEquals(north(6_000.0), points.last().lat, 0.0001)
    }

    @Test
    fun searchBoxesAreFixedChunksOfTheRouteAheadWithTheCorridorAround() {
        val boxes = AlongRoute.searchBoxes(shape, progressMetres = 12_000.0, lookAheadMetres = 30_000.0, chunkMetres = 10_000.0, marginMetres = 2_000.0, maxBoxes = 2)
        assertEquals(2, boxes.size)
        // Chunks are counted from the route's start, so the car moving along keeps asking for the same boxes.
        assertEquals(north(10_000.0) - 2_000.0 / 111_195.0, boxes[0].south, 0.0005)
        assertEquals(north(20_000.0) + 2_000.0 / 111_195.0, boxes[0].north, 0.0005)
        assertTrue(boxes[0].west < lng && boxes[0].east > lng)
        assertEquals(north(20_000.0) - 2_000.0 / 111_195.0, boxes[1].south, 0.0005)
    }

    @Test
    fun resultLinesReadNameSuburbAheadAndMinutes() {
        val result = AlongRoutePlace(place("Shell", 0.0, 0.0, locality = "Coburg"), aheadMetres = 2_120.0, offRouteMetres = 40.0, detourSeconds = 170.0)
        assertEquals("Shell Coburg", AlongRouteLines.title(result.place))
        assertEquals("2.1 km ahead · +3 min", AlongRouteLines.detail(result))
        assertEquals("Shell Coburg · 2.1 km ahead · +3 min", AlongRouteLines.line(result))
    }

    @Test
    fun theSuburbIsNotRepeatedWhenTheNameAlreadyHasIt() {
        assertEquals("Shell Coburg North", AlongRouteLines.title(place("Shell Coburg North", 0.0, 0.0, locality = "Coburg North")))
        assertEquals("BP", AlongRouteLines.title(place("BP", 0.0, 0.0)))
    }

    @Test
    fun shortDistancesAheadAreInMetres() {
        val result = AlongRoutePlace(place("BP", 0.0, 0.0), aheadMetres = 380.0, offRouteMetres = 0.0, detourSeconds = 40.0)
        assertEquals("400 m ahead · +1 min", AlongRouteLines.detail(result))
    }

    /** Two legs: to "Mum's" at 10 km, then to "Home" at the end. */
    private fun twoLegs(): Pair<Route, List<Stop>> {
        val mid = 10_000.0
        val first = Leg(emptyList(), mid, 600.0, shape.take(91))
        val second = Leg(emptyList(), 33_360.0 - mid, 1_200.0, shape.drop(90))
        val stops = listOf(Stop(LatLng(north(mid), lng)), Stop(shape.last()))
        return Route(listOf(first, second), shape) to stops
    }

    @Test
    fun aPlaceIsAddedBeforeTheStopEndingItsLeg() {
        val (route, stops) = twoLegs()
        val servo = AlongRoutePlace(place("Servo", 15_000.0, 20.0), aheadMetres = 15_000.0, offRouteMetres = 20.0, detourSeconds = 60.0)
        val added = AlongRoute.stopsWith(route, stops, progressMetres = 0.0, result = servo)
        assertEquals(listOf(stops[0].position, servo.place.point, stops[1].position), added.map { it.position })
        assertEquals(servo.place, added[1].place)
    }

    @Test
    fun aPlaceBeforeTheNextStopGoesFirst() {
        val (route, stops) = twoLegs()
        val servo = AlongRoutePlace(place("Servo", 4_000.0, 20.0), aheadMetres = 4_000.0, offRouteMetres = 20.0, detourSeconds = 60.0)
        assertEquals("Servo", AlongRoute.stopsWith(route, stops, 0.0, servo).first().place?.name)
    }

    @Test
    fun stopsAlreadyPassedOnThisRouteAreDropped() {
        val (route, stops) = twoLegs()
        // The car is 12 km along, past Mum's; the servo is 3 km further on.
        val servo = AlongRoutePlace(place("Servo", 15_000.0, 20.0), aheadMetres = 3_000.0, offRouteMetres = 20.0, detourSeconds = 60.0)
        val added = AlongRoute.stopsWith(route, stops, progressMetres = 12_000.0, result = servo)
        assertEquals(listOf(servo.place.point, stops[1].position), added.map { it.position })
        assertEquals(listOf(stops[1]), AlongRoute.stopsAhead(route, stops, 12_000.0))
    }
}
