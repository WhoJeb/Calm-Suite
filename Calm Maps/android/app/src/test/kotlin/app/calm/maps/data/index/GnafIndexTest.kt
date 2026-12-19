package app.calm.maps.data.index

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.search.ResultLineFormatter
import app.calm.maps.core.search.Search
import app.calm.maps.data.index.gnaf.FileRanges
import app.calm.maps.data.index.gnaf.GnafIndexBuilder
import app.calm.maps.data.index.gnaf.RangedZip
import app.calm.maps.data.index.gnaf.ZipWalk
import app.calm.maps.data.search.OnPhoneIndexSource
import app.calm.maps.data.search.PlaceSearch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant

/**
 * Victoria's addresses from a real G-NAF sample (November 2026 release): Smith St in Fitzroy and in Collingwood, the
 * street that divides them, numbers 1 to 41 with their units, plus three NSW rows that must be skipped. Built once with
 * the same code the phone runs, over sqlite-jdbc, then searched through `:core`'s parser and ranking.
 *
 * Smith St's even side is Collingwood (3066) and its odd side Fitzroy (3065): 12 Smith St is in Collingwood, so
 * "12 smith st fitzroy" can only be the closest-house row on Fitzroy's side.
 */
class GnafIndexTest {
    private val now = Instant.parse("2026-12-19T00:00:00Z")

    /** Brunswick St and Johnston St, Fitzroy: a few hundred metres west of Smith St. */
    private val fitzroy = LatLng(-37.7995, 144.9780)

    private val engine = PlaceSearch(Search(), OnPhoneIndexSource({ listOf(built) }, JdbcSql))

    private suspend fun search(text: String) = engine.search(text, fitzroy, now).results

    @Test
    fun theBuildKeepsOnlyVictoriasRows() {
        JdbcSql.read(built).use { db ->
            assertEquals(listOf("Collingwood", "Fitzroy"), db.list("SELECT name FROM locality ORDER BY name") { it.string(0) })
            assertEquals(listOf("Smith St Collingwood 3066", "Smith St Fitzroy 3065"), db.list(
                "SELECT s.name || ' ' || upper(substr(s.type,1,1)) || substr(s.type,2) || ' ' || l.name || ' ' || s.postcode " +
                    "FROM street s JOIN locality l ON l.id = s.locality_id ORDER BY l.name",
            ) { it.string(0) })
            assertEquals(177L, db.firstLong("SELECT COUNT(*) FROM address"))
            assertEquals("1", db.list("SELECT value FROM meta WHERE key = 'schema'") { it.string(0) }.single())
        }
    }

    @Test
    fun streamingTheZipBuildsTheSameFileAsRangeReads() {
        val streamed = File(dir, "streamed.sqlite")
        GnafIndexBuilder("VIC", JdbcSql, dir).build(streamed, mapOf("gnaf_release" to "2026-11"), sample.length(), {}) { wanted, use ->
            sample.inputStream().use { ZipWalk.streamed(it, wanted, use) }
        }
        val rows = { f: File -> JdbcSql.read(f).use { db -> db.list("SELECT source_id, unit, number_first, lat FROM address ORDER BY source_id") { "${it.string(0)} ${it.string(1)} ${it.string(2)} ${it.double(3)}" } } }
        assertEquals(rows(built), rows(streamed))
    }

    @Test
    fun twelveSmithStFitzroyIsTheTypedAddressOnFitzroysSide() = runTest {
        val results = search("12 smith st fitzroy")
        val top = results.first()
        assertEquals("12", top.place.address.houseNumber)
        assertEquals("Smith St", top.place.address.street)
        assertEquals("Fitzroy", top.place.address.locality)
        assertEquals("VIC", top.place.address.state)
        assertEquals("3065", top.place.address.postcode)
        // Not listed on that side, so it is the closest-house row, pinned at the nearest Fitzroy house.
        val nearest = top.nearestListed
        assertTrue(nearest!!.address.houseNumber!!.substringBefore("-").toInt() % 2 == 1)
        assertTrue(ResultLineFormatter.format(top.place, fitzroy, now, nearestListed = top.nearestListed).line2Text.startsWith("Nearest listed: "))
    }

    @Test
    fun twelveSmithStCollingwoodIsAnExactAddress() = runTest {
        val top = search("12 smith st collingwood").first()
        assertTrue(top.exactAddress)
        assertEquals("12 Smith St, Collingwood VIC 3066", "${top.place.address.houseNumber} ${top.place.address.street}, ${top.place.address.locality} ${top.place.address.state} ${top.place.address.postcode}")
        assertEquals("GAVIC420713040", top.place.sourceId)
    }

    @Test
    fun twelveSmithStWithNoSuburbFindsTheRealOne() = runTest {
        val results = search("12 smith st")
        assertEquals("Collingwood", results.first().place.address.locality)
        assertTrue(results.first().exactAddress)
    }

    @Test
    fun aUnitAtANumberIsFound() = runTest {
        val top = search("603/11 smith st fitzroy").first()
        assertEquals("603", top.place.address.unit)
        assertEquals("11", top.place.address.houseNumber)
        assertTrue(top.exactAddress)
    }

    @Test
    fun threeSlashTwelveSmithStFindsUnitThreeAtTwelve() = runTest {
        // 12 Smith St has no listed units, so the building comes back with the typed unit (not exact).
        val top = search("3/12 smith st").first()
        assertEquals("3", top.place.address.unit)
        assertEquals("12", top.place.address.houseNumber)
        assertEquals("Smith St", top.place.address.street)
        assertEquals("3/12 Smith St", ResultLineFormatter.format(top.place, fitzroy, now).line1)
    }

    @Test
    fun aTypoInTheStreetStillFindsIt() = runTest {
        val top = search("12 smth st fitzroy").first()
        assertEquals("12", top.place.address.houseNumber)
        assertEquals("Smith St", top.place.address.street)
        assertEquals("Fitzroy", top.place.address.locality)
    }

    @Test
    fun aStreetWithNoNumberIsOneRowPerSuburb() = runTest {
        val results = search("smith st")
        assertEquals(setOf("Fitzroy", "Collingwood"), results.map { it.place.address.locality }.toSet())
        assertTrue(results.all { it.place.address.houseNumber == null })
    }

    @Test
    fun theStreetTypeAndTheSuburbMustBothMatch() = runTest {
        // A quoted column filter (`street:"st"`) made FTS4 drop the words after it: "1 collins st melbourne" found
        // Little Collins St and no Collins St on the full Victorian file.
        val candidates = IndexFile(JdbcSql.read(built)).use { it.find(Search().parse("smith st collingwood"), fitzroy) }
        assertEquals(setOf("Collingwood"), candidates.map { it.place.address.locality }.toSet())
    }

    @Test
    fun theSuburbCanStillBeBeingTyped() = runTest {
        assertEquals("Collingwood", search("12 smith st colli").first().place.address.locality)
    }

    @Test
    fun aPinNearAHouseFindsItsAddress() = runTest {
        val twelve = search("12 smith st collingwood").first().place
        val near = engine.nearestAddress(twelve.point, 30.0)
        assertEquals("12", near?.place?.address?.houseNumber)
    }

    companion object {
        private lateinit var dir: File
        private lateinit var sample: File
        private lateinit var built: File

        @BeforeClass
        @JvmStatic
        fun build() {
            dir = Files.createTempDirectory("gnaf-test").toFile()
            sample = File(dir, "sample.zip")
            GnafIndexTest::class.java.getResourceAsStream("/index/gnaf-vic-sample.zip")!!.use { input -> sample.outputStream().use { input.copyTo(it) } }
            built = File(dir, "gnaf.sqlite")
            val zip = RangedZip(FileRanges(sample))
            GnafIndexBuilder("VIC", JdbcSql, dir).build(built, mapOf("gnaf_release" to "2026-11"), zip.entries.sumOf { it.size }, {}) { wanted, use ->
                ZipWalk.ranged(zip, wanted, use)
            }
        }
    }
}
