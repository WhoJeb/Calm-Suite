package app.calm.maps.data.offline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** An update that keeps the map: the building folder gets the finished map and the unchanged parts, not a download. */
class CityRefreshTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun finished(): File = tmp.newFolder("melbourne").apply {
        File(this, "map.v3.pmtiles").writeText("map")
        File(this, OfflineFiles.SEARCH_FILE).writeText("search")
        File(this, "gnaf.sqlite").writeText("addresses")
        File(this, OfflineFiles.MANIFEST_FILE).writeText("{}")
    }

    @Test
    fun thePlanIsReadBackAsWritten() {
        val building = File(tmp.root, "melbourne.building")
        assertNull(CityRefresh.read(building))
        CityRefresh.write(building, CityRefresh("20261219", listOf("SEARCH")))
        val read = CityRefresh.read(building)!!
        assertEquals("20261219", read.mapVersion)
        assertTrue(read.rebuilds(CityPart.SEARCH))
        assertFalse(read.rebuilds(CityPart.ADDRESSES))
    }

    @Test
    fun theMapAndTheUnchangedPartsAreCarriedOverButNotThePartBeingRebuilt() {
        val done = finished()
        val building = tmp.newFolder("melbourne.building")
        assertTrue(CityRefresh.seed(done, building, File(done, "map.v3.pmtiles"), CityRefresh("20260811", listOf("SEARCH"))))
        assertEquals("map", File(building, OfflineFiles.MAP_FILE).readText())
        assertEquals("addresses", File(building, "gnaf.sqlite").readText())
        assertFalse(File(building, OfflineFiles.SEARCH_FILE).exists())
        // Only the parts' files: the manifest is written new.
        assertFalse(File(building, OfflineFiles.MANIFEST_FILE).exists())
        // The finished download is untouched until the swap.
        assertEquals("search", File(done, OfflineFiles.SEARCH_FILE).readText())
        assertEquals("map", File(done, "map.v3.pmtiles").readText())
    }

    @Test
    fun withNoFinishedMapTheJobDownloadsItAfterAll() {
        val building = tmp.newFolder("melbourne.building")
        assertFalse(CityRefresh.seed(tmp.newFolder("empty"), building, null, CityRefresh(null, listOf("SEARCH"))))
    }
}
