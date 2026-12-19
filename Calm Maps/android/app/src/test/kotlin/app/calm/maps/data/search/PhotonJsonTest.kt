package app.calm.maps.data.search

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.search.Search
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Against two real Photon answers saved on 2026-12-19 (`test/resources/photon`). */
class PhotonJsonTest {
    private fun resource(name: String) = javaClass.getResource("/photon/$name")!!.readText()
    private val search = PhotonJson.parse(resource("search-smith-st.json"))
    private val reverse = PhotonJson.parse(resource("reverse-newtown.json"))

    @Test
    fun `every feature becomes a place`() {
        assertEquals(5, search.size)
        assertEquals(3, reverse.size)
        assertTrue(search.all { it.source == PlaceSource.OSM })
    }

    @Test
    fun `a house is an address with split parts and an abbreviated street`() {
        val house = search.single { it.address.street == "Brown St" }
        assertEquals("12", house.address.houseNumber)
        assertEquals("Newtown", house.address.locality)
        assertEquals("NSW", house.address.state)
        assertEquals("2042", house.address.postcode)
        assertEquals("AU", house.address.country)
        assertNull(house.name)
        assertNull(house.category)
        assertEquals("way/1032389723", house.sourceId)
        assertEquals(LatLng(-33.8956038, 151.1829393), house.point)
    }

    @Test
    fun `a street result is a street, not a named place`() {
        val lane = search.single { it.sourceId == "way/173141710" }
        assertEquals("Smith La", lane.address.street)
        assertNull(lane.name)
        assertNull(lane.address.houseNumber)
    }

    @Test
    fun `a place keeps its name and says what it is`() {
        val park = search.single { it.name == "George Smith Playground" }
        assertEquals("park", park.category)
        assertEquals("Newtown", park.address.locality)
        val station = reverse.single { it.name == "Newtown" }
        assertEquals("node/6553012222", station.sourceId)
        assertEquals("Brennan La", station.address.street)
    }

    @Test
    fun `streets take the short type and keep their own name`() {
        assertEquals("Smith St", PhotonJson.streetDisplay("Smith Street"))
        assertEquals("St Kilda Rd", PhotonJson.streetDisplay("St Kilda Road"))
        assertEquals("Smith St N", PhotonJson.streetDisplay("Smith Street North"))
        assertEquals("The Avenue", PhotonJson.streetDisplay("The Avenue"))
        assertEquals("Broadway", PhotonJson.streetDisplay("Broadway"))
    }

    @Test
    fun `states become codes in Australia only`() {
        assertEquals("VIC", PhotonJson.stateCode("Victoria", "AU"))
        assertEquals("NSW", PhotonJson.stateCode("NSW", "AU"))
        assertEquals("Texas", PhotonJson.stateCode("Texas", "US"))
    }

    @Test
    fun `OSM tags map onto Calm categories`() {
        assertEquals("fuel", PhotonJson.category("amenity", "fuel"))
        assertEquals("liquor", PhotonJson.category("shop", "alcohol"))
        assertNull(PhotonJson.category("building", "detached"))
        assertNull(PhotonJson.category("highway", "residential"))
        assertEquals(listOf("amenity:fuel"), PhotonJson.osmTagsFor("fuel"))
    }

    @Test
    fun `junk is skipped, not fatal`() {
        assertTrue(PhotonJson.parse("not json").isEmpty())
        assertTrue(PhotonJson.parse("""{"features":[{"type":"Feature","properties":{}}]}""").isEmpty())
    }

    // ---- Requests ----

    private val engine = Search()
    private val newtown = LatLng(-33.8978, 151.1794)

    @Test
    fun `a typed query is sent as typed, biased to the search point, in English`() {
        val url = PhotonCandidateSource().searchUrl(engine.parse("12 smith st newtown"), newtown)
        assertEquals("https://photon.komoot.io/api?q=12+smith+st+newtown&lat=-33.89780&lon=151.17940&lang=en&limit=15", url)
    }

    @Test
    fun `a category is asked with Photon's tag filter, never the slang`() {
        // Photon's category filter with no text finds every servo nearby; text like "Petrol station" only finds
        // the ones named that way (24 vs 0 over Coburg, 2026-12-19).
        val url = PhotonCandidateSource().searchUrl(engine.parse("servo"), newtown)!!
        assertTrue(url, url.contains("include=osm.amenity.fuel"))
        assertTrue(url, !url.contains("q="))
        assertTrue(url, !url.contains("servo"))
    }

    @Test
    fun `a nearby category search is kept to a box around the search point`() {
        // "servo" once came back with petrol stations in Myanmar: a bias alone doesn't keep tag searches local.
        val url = PhotonCandidateSource().searchUrl(engine.parse("servo"), newtown)!!
        assertTrue(url, url.contains("&bbox=150.92940,-34.14780,151.42940,-33.64780"))
    }

    @Test
    fun `a category in a named suburb isn't boxed in, so the suburb can be anywhere`() {
        val url = PhotonCandidateSource().searchUrl(engine.parse("servo fitzroy"), newtown)!!
        assertTrue(url, !url.contains("bbox"))
    }

    @Test
    fun `the reverse lookup asks within the radius in kilometres`() {
        assertEquals(
            "https://photon.komoot.io/reverse?lat=-33.89780&lon=151.18010&lang=en&limit=5&radius=0.150",
            PhotonCandidateSource().reverseUrl(LatLng(-33.8978, 151.1801), 150.0),
        )
    }

    @Test
    fun `answers are cached and a failure surfaces as offline`() = runTest {
        var calls = 0
        val photon = PhotonCandidateSource(get = { _, ua -> calls++; assertEquals(PhotonCandidateSource.USER_AGENT, ua); resource("search-smith-st.json") })
        val query = engine.parse("12 brown st")
        assertEquals(5, photon.find(query, newtown).size)
        photon.find(query, newtown)
        assertEquals(1, calls)

        val offline = PhotonCandidateSource(get = { _, _ -> throw OnlineUnavailable("no signal") })
        var failed = false
        try { offline.find(query, newtown) } catch (_: OnlineUnavailable) { failed = true }
        assertTrue(failed)
    }
}
