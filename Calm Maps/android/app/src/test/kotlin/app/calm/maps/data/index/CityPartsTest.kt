package app.calm.maps.data.index

import app.calm.maps.core.offline.Bbox
import app.calm.maps.data.index.gnaf.GnafAddressesBuilder
import app.calm.maps.data.index.osm.OsmSearchBuilder
import app.calm.maps.data.offline.CityBuildJob
import app.calm.maps.data.offline.CityPart
import app.calm.maps.data.offline.OfflineFiles
import app.calm.maps.data.offline.PartResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The index builders as a city download runs them: through [CityBuildJob], writing into its building folder. */
class CityPartsTest {
    private val fitzroy = Bbox(west = 144.9750, south = -37.8075, east = 144.9900, north = -37.7975)

    private fun job(folder: File, area: Bbox = fitzroy, name: String = "Fitzroy", stopped: () -> Boolean = { false }, seen: MutableList<Long> = ArrayList()) =
        CityBuildJob("fitzroy-abc123", name, area, folder, File(folder, OfflineFiles.MAP_FILE), { done, _ -> seen += done }, stopped)

    /** Stands in for BBBike: "downloads" the Fitzroy sample. */
    private val sampleDownload: (String, File, (Float) -> Unit) -> Unit = { _, to, progress ->
        CityPartsTest::class.java.getResourceAsStream("/index/fitzroy-sample.osm.pbf")!!.use { input -> to.outputStream().use { input.copyTo(it) } }
        progress(1f)
    }

    @Test
    fun theSearchPartBuildsSearchSqliteInTheBuildingFolderAndDropsTheExtract() = runBlocking {
        val folder = Files.createTempDirectory("fitzroy.building").toFile()
        val seen = ArrayList<Long>()
        val builder = OsmSearchBuilder(JdbcSql, download = sampleDownload)
        val result = builder.build(job(folder, seen = seen))

        val built = File(folder, OfflineFiles.SEARCH_FILE)
        assertEquals(CityPart.SEARCH, builder.part)
        assertTrue(builder.isAvailable)
        assertEquals(PartResult(built.length(), "2026-12-12"), result)
        assertFalse(File(folder, OsmSearchBuilder.RAW_FILE).exists())
        JdbcSql.read(built).use { db -> assertEquals("fitzroy-abc123", db.list("SELECT value FROM meta WHERE key = 'area'") { it.string(0) }.single()) }
        assertTrue("progress reached the job", seen.isNotEmpty())
    }

    @Test
    fun aStoppedJobStopsTheBuild() = runBlocking {
        val folder = Files.createTempDirectory("fitzroy.building").toFile()
        try {
            OsmSearchBuilder(JdbcSql, download = sampleDownload).build(job(folder, stopped = { true }))
            fail("Expected the build to stop")
        } catch (_: CancellationException) {
        }
        assertFalse(File(folder, OfflineFiles.SEARCH_FILE).exists())
    }

    @Test
    fun aCityInTheHomeStateOrAbroadCarriesNoAddresses() = runBlocking {
        val folder = Files.createTempDirectory("city.building").toFile()
        val builder = GnafAddressesBuilder(JdbcSql, homeState = { "VIC" }, findRelease = { error("G-NAF should not be fetched") })
        assertEquals(CityPart.ADDRESSES, builder.part)
        assertEquals(PartResult(0, null), builder.build(job(folder)))
        val dallas = Bbox(west = -97.0, south = 32.6, east = -96.6, north = 33.0)
        assertEquals(PartResult(0, null), builder.build(job(folder, dallas, "Dallas")))
        assertEquals(0, folder.listFiles()!!.size)
    }
}
