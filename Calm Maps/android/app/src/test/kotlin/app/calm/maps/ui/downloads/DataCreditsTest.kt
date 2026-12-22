package app.calm.maps.ui.downloads

import app.calm.maps.core.driving.CameraFeeds
import app.calm.maps.core.geo.AuState
import app.calm.maps.data.index.IndexCredits
import app.calm.maps.ui.map.MapSources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every source the app uses is credited, in the words its licence asks for. */
class DataCreditsTest {
    private val credits = DataCredits.all

    private fun lines(source: String) = credits.filter { it.source == source }.flatMap { listOf(it.line) + listOfNotNull(it.licence) }

    @Test
    fun theMapAndAddressSourcesAreCreditedAsTheirLicencesAsk() {
        assertTrue(lines("OpenStreetMap").any { "© OpenStreetMap contributors" in it })
        assertTrue(lines("Protomaps").contains(MapSources.BASEMAP_ATTRIBUTION))
        assertTrue(lines("G-NAF").contains(IndexCredits.GNAF))
        assertTrue(lines("G-NAF").any { "Open Geo-coded National Address File" in it })
        assertTrue(lines("Esri").contains(MapSources.SATELLITE_ATTRIBUTION))
    }

    @Test
    fun theOnlineServicesAreCredited() {
        assertTrue(lines("Photon").any { "komoot" in it })
        assertTrue(lines("FOSSGIS").any { "Valhalla" in it })
    }

    @Test
    fun everyStateWithACameraListIsCreditedWithItsLicence() {
        val withLists = AuState.entries.map(CameraFeeds::forState).filter { it.credit.isNotEmpty() }
        val cameraCredits = credits.filter { it.source.startsWith("Cameras") }
        assertEquals(withLists.size, cameraCredits.size)
        for (s in withLists) {
            val credit = cameraCredits.single { it.source == "Cameras, ${s.state.fullName}" }
            assertEquals(s.credit, credit.line)
            for (feed in s.feeds) assertTrue("${feed.licence.name} for ${s.state}", credit.licence!!.contains(feed.licence.name))
        }
    }
}
