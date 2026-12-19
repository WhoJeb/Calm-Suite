package app.calm.maps.data.index

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.search.Search
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Which rows at one house number the index hands to ranking. Shaped like G-NAF's 1 Collins St Melbourne: the building,
 * 43 floors listed as "Level N, 1 Collins St" and a suite.
 */
class AddressRowsTest {
    private val point = LatLng(-37.8136, 144.9736)

    private val file: File = File(Files.createTempDirectory("rows").toFile(), "gnaf.sqlite").also { f ->
        IndexWriter.atomically(f, JdbcSql) { w ->
            w.locality(1, "Melbourne", emptyList(), "VIC", "3000", -37.81, 144.96, "loc1")
            w.street(1, "Collins", "st", null, 1, "Melbourne", "3000", -37.8150, 144.9700, "GNAF", "VIC1")
            w.address(1, null, null, null, 1, null, null, null, -37.8136, 144.9736, "GNAF", "GAVIC420774466")
            for (level in 2..44) w.address(1, null, null, "$level", 1, null, null, null, -37.8136, 144.9736, "GNAF", "GAVIC4236275$level")
            w.address(1, "suite", "2", "7", 1, null, null, null, -37.8136, 144.9736, "GNAF", "GAVIC423626722")
            w.finish(emptyMap())
        }
    }

    private fun find(text: String) = IndexFile(JdbcSql.read(file)).use { it.find(Search().parse(text), point) }

    @Test
    fun withNoUnitTypedOnlyTheBuildingComesBackNotEveryFloor() {
        val rows = find("1 collins st melbourne")
        assertEquals(listOf("GAVIC420774466"), rows.map { it.place.sourceId })
    }

    @Test
    fun aTypedSuiteComesBackWithTheBuilding() {
        val rows = find("2/1 collins st melbourne")
        assertEquals(listOf("GAVIC423626722", "GAVIC420774466"), rows.map { it.place.sourceId })
    }
}
