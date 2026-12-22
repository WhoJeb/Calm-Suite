package app.calm.maps.data.offline

import app.calm.maps.core.geo.LatLng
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

    @Test
    fun theTownAPointIsInIsAskedOfPhotonsReverseLookup() {
        // Trimmed from Photon's answer for a point near Kyabram, Victoria.
        val reverse = """
            {"type":"FeatureCollection","features":[
              {"type":"Feature","geometry":{"type":"Point","coordinates":[145.0480905,-36.3131874]},
               "properties":{"osm_value":"town","type":"city","name":"Kyabram","state":"Victoria","country":"Australia",
                 "extent":[144.931889,-36.269357,145.132005,-36.384367]}}
            ]}
        """.trimIndent()
        var asked = ""
        val lookup = CityLookup(get = { url -> asked = url; reverse })
        val found = runTestResult { lookup.at(LatLng(-36.3, 145.0)) }
        assertEquals("Kyabram", found?.name)
        assertEquals("Victoria, Australia", found?.detail)
        assertTrue(asked.startsWith("https://photon.komoot.io/reverse?lat=-36.3"))
        assertTrue("layer=city" in asked && "layer=county" in asked && "layer=house" !in asked)
    }

    @Test
    fun aPointNearNoTownHasNoName() {
        val lookup = CityLookup(get = { """{"type":"FeatureCollection","features":[]}""" })
        assertEquals(null, runTestResult { lookup.at(LatLng(-25.0, 130.0)) })
    }

    private fun <T> runTestResult(block: suspend () -> T): T {
        var result: T? = null
        runTest { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }
}
