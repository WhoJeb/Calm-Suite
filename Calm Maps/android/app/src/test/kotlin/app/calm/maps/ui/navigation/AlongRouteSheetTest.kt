package app.calm.maps.ui.navigation

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.search.Search
import app.calm.maps.core.trip.AlongRoutePlace
import app.calm.maps.data.alongroute.AlongRouteOutcome
import app.calm.maps.data.search.OnlineStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlongRouteSheetTest {
    private val shell = Place(LatLng(-37.74, 144.96), Address(locality = "Coburg"), name = "Shell", category = "fuel", source = PlaceSource.OSM)
    private val result = AlongRoutePlace(shell, 2_100.0, 40.0, 170.0)

    @Test
    fun everyChipMeansACategory() {
        val search = Search()
        for (chip in ALONG_ROUTE_CHIPS) {
            assertTrue(chip.label, search.parse(chip.query).categories.isNotEmpty())
        }
        assertEquals(listOf("Servo", "Toilets", "Coffee", "Food"), ALONG_ROUTE_CHIPS.map { it.label })
    }

    @Test
    fun theStatusLineSaysWhatIsHappening() {
        assertEquals("Pick one, or type what you need", alongRouteStatus(AlongRouteUi()))
        assertEquals("Looking along the route…", alongRouteStatus(AlongRouteUi(text = "servo", searching = true)))
        assertEquals(
            "Nothing near the road ahead",
            alongRouteStatus(AlongRouteUi(text = "servo", outcome = AlongRouteOutcome("servo", emptyList(), OnlineStatus.ANSWERED))),
        )
        assertEquals(
            "No signal: downloaded places only",
            alongRouteStatus(AlongRouteUi(text = "servo", outcome = AlongRouteOutcome("servo", listOf(result), OnlineStatus.UNAVAILABLE))),
        )
        assertNull(alongRouteStatus(AlongRouteUi(text = "servo", outcome = AlongRouteOutcome("servo", listOf(result), OnlineStatus.ANSWERED))))
        assertEquals("Adding Shell Coburg as a stop…", alongRouteStatus(AlongRouteUi(text = "servo", adding = shell)))
    }
}
