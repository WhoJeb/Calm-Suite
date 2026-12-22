package app.calm.maps.data.search

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.search.Candidate
import app.calm.maps.core.search.ParsedQuery
import app.calm.maps.core.search.QueryParser
import app.calm.maps.core.search.SearchLayer
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class NationalAddressSourceTest {
    private val melbourne = LatLng(-37.81, 144.96)
    private fun parse(text: String): ParsedQuery = QueryParser().parse(text)
    private fun asked(text: String, at: LatLng = melbourne) =
        NationalAddressSource { "" }.searchUrls(parse(text), at).map { URLDecoder.decode(it, "UTF-8") }

    private fun row(number: Int, unit: Int? = null, pid: String = "p$number$unit") =
        """{"attributes":{"ADDRESS_DETAIL_PID":"$pid","FLAT_TYPE":"${if (unit != null) "UNIT" else ""}","FLAT_NUMBER":$unit,"NUMBER_FIRST":$number,
           "NUMBER_LAST":null,"STREET_NAME":"O'CONNELL HILL","STREET_TYPE":"STREET","STREET_SUFFIX":"","LOCALITY_NAME":"MOUNT GAMBIER",
           "STATE":"SA","POSTCODE":"5290"},"geometry":{"x":140.78,"y":-37.83}}"""

    @Test
    fun `a suburb finds the address anywhere, the street alone only near here`() {
        val (withSuburb, streetOnly) = asked("25 sturt st mt gambier")
        assertTrue(withSuburb, "NUMBER_FIRST=25 AND STREET_TYPE='STREET' AND ((STREET_NAME='STURT' AND LOCALITY_NAME LIKE 'MOUNT GAMBIER%')" in withSuburb)
        assertTrue("geometry=" !in withSuburb)
        assertTrue(streetOnly, "geometry=144.2" in streetOnly)
    }

    @Test
    fun `nothing is asked without a house number, or for a street alone abroad`() {
        assertEquals(emptyList<String>(), asked("servo"))
        assertEquals(emptyList<String>(), asked("sturt st mt gambier"))
        assertEquals(emptyList<String>(), asked("25 sturt", LatLng(32.78, -96.8)))
    }

    @Test
    fun `addresses read as Calm writes them, one row per building unless a unit is typed`() = runTest {
        val source = NationalAddressSource { """{"features":[${row(25, 1)},${row(25, 2)}]}""" }
        val a = source.find(parse("25 sturt st"), melbourne).single().place.address
        assertEquals("O'Connell Hill St", a.street)
        assertEquals("Mount Gambier", a.locality)
        assertEquals(null, a.unit)
        assertEquals("2", source.find(parse("2/25 sturt st"), melbourne).single().place.address.unit)
    }

    @Test
    fun `a house both layers know is listed once, a place at that address stays`() = runTest {
        val national = NationalAddressSource { """{"features":[${row(25)}]}""" }
        val gnaf = national.find(parse("25 sturt st"), melbourne).single()
        val osm = gnaf.place.copy(source = PlaceSource.OSM, address = gnaf.place.address.copy(postcode = null))
        val photon = object : CandidateSource {
            override suspend fun find(query: ParsedQuery, searchPoint: LatLng) =
                listOf(osm, osm.copy(name = "Cafe")).map { Candidate(it, SearchLayer.ONLINE) }
            override suspend fun near(point: LatLng, radiusMetres: Double) = emptyList<Place>()
        }
        val found = OnlineLayers(photon, national).find(parse("25 sturt st"), melbourne)
        assertEquals(listOf("Cafe", null), found.map { it.place.name })
        assertEquals(PlaceSource.GNAF, found.last().place.source)
    }

    @Test
    fun `one online layer down leaves the other's answers, both down is offline`() = runTest {
        val up = NationalAddressSource { """{"features":[${row(25)}]}""" }
        val down = NationalAddressSource { """{"error":{"code":400}}""" }
        assertEquals(1, OnlineLayers(down, up).find(parse("25 sturt st"), melbourne).size)
        val failure = runCatching { OnlineLayers(down, down).find(parse("25 sturt st"), melbourne) }.exceptionOrNull()
        assertTrue(failure is OnlineUnavailable)
    }
}
