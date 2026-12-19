package app.calm.maps.data.index

import app.calm.maps.data.driving.StreetLineFiles
import app.calm.maps.data.index.gnaf.Bbox
import app.calm.maps.data.index.osm.OsmIndexBuilder
import app.calm.maps.data.index.osm.OsmNode
import app.calm.maps.data.index.osm.OsmWay
import app.calm.maps.data.index.osm.PbfWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Street lines in an extract with no suburb boundaries: suburbs then come from the home state's G-NAF street points,
 * or failing that from the nearest suburb point. Tiny extracts written for the purpose.
 */
class StreetLineFallbacksTest {
    @get:Rule val folder = TemporaryFolder()

    // Smith Street, drawn north from about -37.810 to -37.794 at lon 144.9835.
    private val road = (0..8).map { i -> OsmNode(100L + i, -37.810 + i * 0.002, 144.9835, emptyMap()) }
    private val smith = OsmWay(1, mapOf("highway" to "secondary", "name" to "Smith Street"), road.map { it.id }.toLongArray())

    private fun build(extraNodes: List<OsmNode>, gnaf: List<File>): File {
        val bytes = ByteArrayOutputStream().also { PbfWriter.write(it, road + extraNodes, listOf(smith)) }.toByteArray()
        val out = folder.newFile("search.sqlite").also { it.delete() }
        OsmIndexBuilder(JdbcSql, Bbox(-37.83, 144.95, -37.78, 145.01), gnafFiles = gnaf)
            .build(out, bytes.size.toLong(), emptyMap(), {}) { bytes.inputStream() }
        return out
    }

    @Test
    fun gnafStreetPointsNameTheSuburbsAlongAStreet() {
        // G-NAF's middles of Smith St in each locality: Collingwood's to the south, Fitzroy North's to the north.
        val gnaf = folder.newFile("gnaf.sqlite").also { it.delete() }
        IndexWriter.atomically(gnaf, JdbcSql) { w ->
            w.locality(1, "Collingwood", emptyList(), "VIC", "3066", -37.802, 144.985, null)
            w.locality(2, "Fitzroy North", emptyList(), "VIC", "3068", -37.787, 144.983, null)
            w.street(1, "Smith", "st", null, 1, "Collingwood", "3066", -37.808, 144.9835, "GNAF", null)
            w.street(2, "Smith", "st", null, 2, "Fitzroy North", "3068", -37.796, 144.9835, "GNAF", null)
            w.finish(emptyMap())
        }
        // A suburb point that would say otherwise everywhere, to show G-NAF comes first.
        val elsewhere = OsmNode(900, -37.800, 144.990, mapOf("place" to "suburb", "name" to "Abbotsford"))
        StreetLineFiles(listOf(build(listOf(elsewhere), listOf(gnaf))), JdbcSql).use { lines ->
            val south = lines.lines("smith st", "collingwood").flatten()
            val north = lines.lines("smith st", "fitzroy north").flatten()
            assertTrue(south.isNotEmpty() && north.isNotEmpty())
            // The split falls halfway between the two G-NAF points (-37.802, a node of the road).
            assertEquals(-37.802, south.maxOf { it.lat }, 1e-6)
            assertEquals(-37.802, north.minOf { it.lat }, 1e-6)
            assertTrue(lines.lines("smith st", "abbotsford").isEmpty())
        }
    }

    @Test
    fun withoutGnafTheNearestSuburbPointNamesIt() {
        val collingwood = OsmNode(900, -37.802, 144.986, mapOf("place" to "suburb", "name" to "Collingwood"))
        StreetLineFiles(listOf(build(listOf(collingwood), emptyList())), JdbcSql).use { lines ->
            assertEquals(1, lines.lines("smith st", "collingwood").size)
            assertTrue(lines.hasSuburb("collingwood"))
        }
    }
}
