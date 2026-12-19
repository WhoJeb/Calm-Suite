package app.calm.maps.data.offline

import app.calm.maps.core.offline.Bbox
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CityLookupTest {
    // Trimmed from a real Photon answer: a city with an extent, and a suburb without one.
    private val answer = """
        {"type":"FeatureCollection","features":[
          {"type":"Feature","geometry":{"type":"Point","coordinates":[144.9631,-37.8136]},
           "properties":{"name":"Melbourne","type":"city","state":"Victoria","country":"Australia","countrycode":"AU",
             "extent":[144.5532,-37.5113,145.5125,-38.2251]}},
          {"type":"Feature","geometry":{"type":"Point","coordinates":[144.978,-37.7985]},
           "properties":{"name":"Fitzroy","type":"district","state":"Victoria","country":"Australia"}},
          {"type":"Feature","geometry":{"type":"Point","coordinates":[1.0,2.0]},"properties":{}}
        ]}
    """.trimIndent()

    @Test
    fun aPlaceWithAnExtentTakesItsBoxWhicheverWayRoundPhotonGivesIt() {
        val melbourne = CityLookup.parse(answer).first()
        assertEquals("Melbourne", melbourne.name)
        assertEquals("Victoria, Australia", melbourne.detail)
        assertEquals(Bbox(144.5532, -38.2251, 145.5125, -37.5113), melbourne.area)
    }

    @Test
    fun aPlaceWithoutAnExtentGetsABoxAroundIt() {
        val fitzroy = CityLookup.parse(answer)[1]
        assertTrue(fitzroy.area.contains(fitzroy.center))
        // A district: a few kilometres each way, not a whole metro area.
        assertTrue(fitzroy.area.east - fitzroy.area.west in 0.05..0.2)
    }

    @Test
    fun namelessFeaturesAreDropped() {
        assertEquals(2, CityLookup.parse(answer).size)
    }

    @Test
    fun theQueryAsksForPlacesBigEnoughToDownload() {
        var asked = ""
        val lookup = CityLookup(get = { url -> asked = url; answer })
        val found = runTestResult { lookup.find("melbourne") }
        assertEquals("Melbourne", found.first().name)
        assertTrue(asked.startsWith("https://photon.komoot.io/api?q=melbourne"))
        assertTrue("layer=city" in asked && "layer=state" in asked && "layer=house" !in asked)
    }

    private fun <T> runTestResult(block: suspend () -> T): T {
        var result: T? = null
        runTest { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }
}
