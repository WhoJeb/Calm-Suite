package app.calm.maps.data.index

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.search.Search
import app.calm.maps.data.index.gnaf.Bbox
import app.calm.maps.data.index.osm.OsmIndexBuilder
import app.calm.maps.data.index.osm.OsmNode
import app.calm.maps.data.index.osm.OsmWay
import app.calm.maps.data.index.osm.PbfReader
import app.calm.maps.data.index.osm.PbfWriter
import app.calm.maps.data.search.OnPhoneIndexSource
import app.calm.maps.data.search.PlaceSearch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.time.Instant

/**
 * City places from a real OpenStreetMap sample: everything in Fitzroy and Collingwood between Brunswick St and Smith St
 * (cut from BBBike's Melbourne extract of 2026-12-12, see [RealDataBuildTest]), built with the phone's code and searched
 * through `:core`.
 */
class OsmIndexTest {
    /** Saturday 19 Dec 2026, 11 am in Melbourne. */
    private val now = Instant.parse("2026-12-19T00:00:00Z")
    private val fitzroy = LatLng(-37.8020, 144.9800)
    private val engine = PlaceSearch(Search(), OnPhoneIndexSource({ listOf(built) }, JdbcSql))

    private suspend fun search(text: String) = engine.search(text, fitzroy, now).results

    @Test
    fun servoFindsEveryFuelStationInTheSampleNamedOrNot() = runTest {
        val results = search("servo")
        assertEquals(setOf("node/248969238", "node/2108183545", "node/7034469846"), results.map { it.place.sourceId }.toSet())
        assertTrue(results.all { it.place.category == "fuel" })
    }

    @Test
    fun otherAustralianWordsFindTheirCategories() = runTest {
        assertTrue(search("bottle-o").map { it.place.name }.containsAll(listOf("Wine Republic", "Smith Street Cellars", "Liquorland")))
        assertTrue(search("chemist").map { it.place.name }.containsAll(listOf("Chemist Warehouse", "Newton & Leung Pharmacy")))
        assertEquals(setOf("Woolworths Metro"), search("woolies").map { it.place.name }.toSet())
    }

    @Test
    fun aShopDrawnAsAnOutlineIsFoundAtItsMiddle() = runTest {
        val coles = search("coles local").first()
        assertEquals("way/53839901", coles.place.sourceId)
        assertEquals("95-103 Johnston St", "${coles.place.address.houseNumber} ${coles.place.address.street}")
        assertEquals("Mo-Su 07:00-24:00", coles.place.openingHours)
    }

    @Test
    fun aNameFindsItsPlaceWithATypo() = runTest {
        assertEquals("Babka Bakery Cafe", search("babka").first().place.name)
        assertEquals("Babka Bakery Cafe", search("bakbka bakery").first().place.name)
    }

    @Test
    fun aNameIsFoundWhileItIsBeingTyped() = runTest {
        assertEquals("Blackhearts & Sparrows", search("blackhear").first().place.name)
    }

    @Test
    fun placesWithoutASuburbGetTheNearestOne() {
        JdbcSql.read(built).use { db ->
            assertEquals(0L, db.firstLong("SELECT COUNT(*) FROM place WHERE locality IS NULL"))
        }
    }

    @Test
    fun theReaderSeesDenseNodesWaysAndTheHeader() {
        val nodes = listOf(OsmNode(5, -37.8, 144.98, mapOf("amenity" to "fuel", "name" to "Test Servo")), OsmNode(7, -37.81, 144.99, emptyMap()))
        val ways = listOf(OsmWay(9, mapOf("shop" to "bakery"), longArrayOf(5, 7)))
        val bytes = ByteArrayOutputStream().also { PbfWriter.write(it, nodes, ways, timestamp = 1_797_033_600) }.toByteArray()
        val tagged = ArrayList<OsmNode>()
        val coords = ArrayList<Long>()
        val read = ArrayList<OsmWay>()
        var stamp: Long? = null
        PbfReader().read(bytes.inputStream(), onHeader = { stamp = it.replicationTimestamp }, onNode = { tagged += it }, onWay = { read += it }, onCoord = { id, _, _ -> coords += id })
        assertEquals(1_797_033_600L, stamp)
        assertEquals(listOf("Test Servo"), tagged.map { it.tags["name"] })
        assertEquals(-37.8, tagged.single().lat, 1e-7)
        assertEquals(listOf(5L, 7L), coords)
        assertEquals(listOf(5L, 7L), read.single().refs.toList())
    }

    companion object {
        private lateinit var built: File

        @BeforeClass
        @JvmStatic
        fun build() {
            val dir = Files.createTempDirectory("osm-test").toFile()
            val sample = File(dir, "sample.osm.pbf")
            OsmIndexTest::class.java.getResourceAsStream("/index/fitzroy-sample.osm.pbf")!!.use { input -> sample.outputStream().use { input.copyTo(it) } }
            built = File(dir, "search.sqlite")
            OsmIndexBuilder(JdbcSql, Bbox(-37.8075, 144.9750, -37.7975, 144.9900)).build(built, sample.length(), mapOf("name" to "Fitzroy sample"), {}) { sample.inputStream() }
        }
    }
}
