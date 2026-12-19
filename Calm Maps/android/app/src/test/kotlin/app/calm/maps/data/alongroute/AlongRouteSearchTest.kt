package app.calm.maps.data.alongroute

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.offline.Bbox
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.search.Candidate
import app.calm.maps.core.search.ParsedQuery
import app.calm.maps.core.search.Search
import app.calm.maps.core.search.SearchLayer
import app.calm.maps.core.trip.AlongRoute
import app.calm.maps.core.trip.AlongRouteLines
import app.calm.maps.core.trip.Leg
import app.calm.maps.core.trip.Maneuver
import app.calm.maps.core.trip.ManeuverType
import app.calm.maps.core.trip.Route
import app.calm.maps.core.trip.Stop
import app.calm.maps.core.trip.Trip
import app.calm.maps.data.routing.RouteProvider
import app.calm.maps.data.search.CandidateSource
import app.calm.maps.data.search.OnlineStatus
import app.calm.maps.data.search.OnlineUnavailable
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime

/**
 * Search along the route over a made-up drive up Sydney Road, Brunswick to Coburg North (a straight line along
 * 144.963°E), with Photon's real answer for servos in that area: `photon/along-coburg-fuel.json`, the response to
 * `include=osm.amenity.fuel&bbox=144.94,-37.78,145.00,-37.72` saved on 2026-12-19.
 */
class AlongRouteSearchTest {
    private val now = Instant.parse("2026-12-19T01:00:00Z")
    private val lng = 144.963
    private val shape = (0..55).map { LatLng(-37.775 + it * 0.001, lng) }
    private val route = Route(
        listOf(
            Leg(
                listOf(
                    Maneuver(ManeuverType.DEPART, null, "Sydney Rd", 6_116.0, 0.0, shape.first()),
                    Maneuver(ManeuverType.ARRIVE, null, null, 0.0, 6_116.0, shape.last()),
                ),
                6_116.0, 720.0, shape,
            ),
        ),
        shape,
    )
    private val town: (Double) -> Int? = { 60 }
    private val fuelJson = javaClass.classLoader!!.getResource("photon/along-coburg-fuel.json")!!.readText()

    private class Layer(val places: List<Place> = emptyList()) : CandidateSource {
        var asked = 0
        override suspend fun find(query: ParsedQuery, searchPoint: LatLng): List<Candidate> {
            asked++
            return places.map { Candidate(it, SearchLayer.ON_PHONE_INDEX) }
        }
        override suspend fun near(point: LatLng, radiusMetres: Double) = emptyList<Place>()
    }

    private fun photon(urls: MutableList<String> = mutableListOf(), fail: Boolean = false) =
        PhotonAlongRoute(nowMillis = { 0L }) { url, _ ->
            urls += url
            if (fail) throw OnlineUnavailable("no signal")
            fuelJson
        }

    private fun engine(
        index: CandidateSource = Layer(),
        covers: (LatLng) -> Boolean = { false },
        online: PhotonAlongRoute? = photon(),
        own: CandidateSource = Layer(),
        routes: RouteProvider? = null,
    ) = AlongRouteSearch(Search(), own, index, covers, online, routes)

    @Test
    fun servosNearTheRoadAheadComeFromPhotonRankedByMinutesAdded() = runTest {
        val outcome = engine().find("servo", route, progressMetres = 0.0, now = now, limitAt = town)
        assertEquals(OnlineStatus.ANSWERED, outcome.online)
        // Within 500 m of Sydney Road: BP Coburg North (32 m off), U-Go (182 m), Caltex (200 m), Liberty (324 m).
        assertEquals(
            listOf("BP Coburg North", "U-Go Self Serve Coburg", "Caltex Coburg", "Liberty Coburg"),
            outcome.results.map { AlongRouteLines.title(it.place) },
        )
        assertEquals("2.5 km ahead · +2 min", AlongRouteLines.detail(outcome.results[1]))
    }

    @Test
    fun placesBehindTheCarDropOut() = runTest {
        // Past Caltex Coburg (3.05 km), U-Go (2.5 km) too.
        val names = engine().find("servo", route, progressMetres = 3_200.0, now = now, limitAt = town).results.map { it.place.name }
        assertEquals(listOf("BP", "Liberty"), names)
    }

    @Test
    fun insideACityDownloadPhotonIsNotAskedAndTheIndexIsAskedAlongTheWay() = runTest {
        val urls = mutableListOf<String>()
        val caltex = Place(LatLng(-37.74747, 144.96527), name = "Caltex", category = "fuel", source = PlaceSource.OSM)
        val index = Layer(listOf(caltex))
        val outcome = engine(index = index, covers = { true }, online = photon(urls)).find("servo", route, 0.0, now, town)
        assertTrue(urls.isEmpty())
        assertEquals(OnlineStatus.NOT_ASKED, outcome.online)
        assertEquals(listOf("Caltex"), outcome.results.map { it.place.name })
        // 6.1 km of road at one lookup every 1.5 km: the car's spot and four more.
        assertEquals(5, index.asked)
    }

    @Test
    fun withNoSignalTheDownloadedPlacesStillShow() = runTest {
        val caltex = Place(LatLng(-37.74747, 144.96527), name = "Caltex", category = "fuel", source = PlaceSource.OSM)
        val outcome = engine(index = Layer(listOf(caltex)), online = photon(fail = true)).find("servo", route, 0.0, now, town)
        assertEquals(OnlineStatus.UNAVAILABLE, outcome.online)
        assertEquals(listOf("Caltex"), outcome.results.map { it.place.name })
    }

    @Test
    fun aPlaceFromTwoLayersIsListedOnce() = runTest {
        val ownBp = Place(LatLng(-37.72545, 144.96336), name = "BP", category = "fuel", source = PlaceSource.USER, lists = setOf("Favourites"))
        val names = engine(own = Layer(listOf(ownBp))).find("servo", route, 0.0, now, town).results.map { it.place.name }
        assertEquals(1, names.count { it == "BP" })
    }

    @Test
    fun aShortDriveAsksPhotonForOneBox() = runTest {
        val urls = mutableListOf<String>()
        engine(online = photon(urls)).find("servo", route, 0.0, now, town)
        assertEquals(1, urls.size)
        assertTrue(urls.single(), urls.single().contains("include=osm.amenity.fuel"))
        assertTrue(!urls.single().contains("q="))
    }

    @Test
    fun theSameStretchIsNotAskedTwice() = runTest {
        val urls = mutableListOf<String>()
        val search = engine(online = photon(urls))
        search.find("servo", route, 0.0, now, town)
        search.find("servo", route, 500.0, now, town)
        assertEquals(1, urls.size)
    }

    @Test
    fun photonUrlsUseTheCategoryFilterOrTheWords() {
        val p = PhotonAlongRoute()
        val box = Bbox(144.94, -37.78, 145.0, -37.72)
        val search = Search()
        assertEquals(
            "https://photon.komoot.io/api?include=osm.amenity.toilets&bbox=144.9400,-37.7800,145.0000,-37.7200&lang=en&limit=50",
            p.url(search.parse("toilets"), box),
        )
        assertEquals(
            "https://photon.komoot.io/api?q=Shell&bbox=144.9400,-37.7800,145.0000,-37.7200&lang=en&limit=50",
            p.url(search.parse("Shell"), box),
        )
        assertTrue(p.url(search.parse("food"), box)!!.contains("include=osm.amenity.restaurant%2Cosm.amenity.fast_food"))
        assertNull(p.url(search.parse("   "), box))
    }

    @Test
    fun requestsToPhotonAreSpacedASecondApart() = runTest {
        val times = mutableListOf<Long>()
        val p = PhotonAlongRoute(nowMillis = { testScheduler.currentTime }) { _, _ -> times += testScheduler.currentTime; fuelJson }
        val q = Search().parse("servo")
        p.find(q, Bbox(144.0, -38.0, 144.1, -37.9))
        p.find(q, Bbox(144.1, -38.0, 144.2, -37.9))
        assertTrue("second request at ${times[1]}", times[1] - times[0] >= PhotonAlongRoute.MIN_GAP_MS)
    }

    @Test
    fun theBestFewAreCheckedWithTheRouter() = runTest {
        val destination = Stop(shape.last())
        val asked = mutableListOf<Int>()
        val router = object : RouteProvider {
            override suspend fun routes(start: LatLng, trip: Trip, departure: LocalDateTime, choices: Boolean): List<Route> {
                asked += trip.stops.size
                // 600 s straight there; via a servo, 600 s plus 100 s per 100 m it is off Sydney Road.
                val via = trip.stops.firstOrNull { it.place != null }?.place
                val extra = via?.let { kotlin.math.abs(it.point.lng - lng) * 88_000.0 } ?: 0.0
                return listOf(route.copy(legs = listOf(route.legs.single().copy(durationSeconds = 600.0 + extra))))
            }
        }
        val search = engine(routes = router)
        val found = search.find("servo", route, 0.0, now, town).results
        val refined = search.refine(found, shape.first(), route, listOf(destination), 0.0, Trip(listOf(destination)), LocalDateTime.of(2026, 12, 19, 12, 0))
        assertEquals(listOf(1, 2, 2, 2), asked) // the trip as it is, then one via each of the best three
        assertEquals(3, refined.count { it.refined })
        val bp = refined.first { it.place.name == "BP" }
        assertEquals(32.0 + AlongRoute.TURN_IN_SECONDS, bp.detourSeconds, 2.0)
        assertTrue(refined.first { it.place.name == "Liberty" }.let { !it.refined })
    }
}
