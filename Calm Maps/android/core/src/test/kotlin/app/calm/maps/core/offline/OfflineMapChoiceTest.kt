package app.calm.maps.core.offline

import app.calm.maps.core.geo.LatLng
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OfflineMapChoiceTest {
    private val melbourne = OfflineMap("melbourne", Bbox(144.5, -38.2, 145.5, -37.5), "/maps/melbourne.pmtiles", updatedAt = 100)
    private val sydney = OfflineMap("sydney", Bbox(150.5, -34.2, 151.35, -33.55), "/maps/sydney.pmtiles", updatedAt = 200)
    private val maps = listOf(melbourne, sydney)

    private val cbd = LatLng(-37.8136, 144.9631)
    private val cbdView = Bbox(144.93, -37.84, 145.0, -37.79)

    @Test
    fun aViewInsideADownloadedCityUsesItsMapEvenOnline() {
        assertEquals(melbourne, OfflineMapChoice.choose(maps, cbdView, cbd, online = true))
    }

    @Test
    fun aViewReachingPastTheCityUsesTheOnlineMapWhileOnline() {
        // Zoomed out over Victoria: the city file would leave the rest blank.
        val victoria = Bbox(141.0, -39.0, 150.0, -34.0)
        assertNull(OfflineMapChoice.choose(maps, victoria, cbd, online = true))
    }

    @Test
    fun withNoSignalTheCityMapIsUsedWhenTheViewTouchesIt() {
        val victoria = Bbox(141.0, -39.0, 150.0, -34.0)
        assertEquals(melbourne, OfflineMapChoice.choose(maps, victoria, LatLng(-36.0, 146.0), online = false))
    }

    @Test
    fun withNoSignalAndNoCityInViewThereIsNothingLocal() {
        assertNull(OfflineMapChoice.choose(maps, Bbox(115.7, -32.1, 116.0, -31.8), LatLng(-31.95, 115.86), online = false))
    }

    @Test
    fun whereDownloadsOverlapTheNewestWins() {
        val newerMelbourne = melbourne.copy(id = "inner-melbourne", updatedAt = 300)
        assertEquals(newerMelbourne, OfflineMapChoice.choose(listOf(melbourne, newerMelbourne), cbdView, cbd, online = true))
    }

    @Test
    fun withNoSignalTheCityUnderTheCentreBeatsOneOnlyAtTheEdge() {
        val geelong = OfflineMap("geelong", Bbox(144.2, -38.3, 144.6, -38.0), "/maps/geelong.pmtiles", updatedAt = 999)
        val view = Bbox(144.3, -38.3, 145.2, -37.6)
        assertEquals(melbourne, OfflineMapChoice.choose(listOf(melbourne, geelong), view, cbd, online = false))
    }

    @Test
    fun withoutAViewTheCentreDecides() {
        assertEquals(sydney, OfflineMapChoice.choose(maps, null, LatLng(-33.87, 151.21), online = true))
    }
}
