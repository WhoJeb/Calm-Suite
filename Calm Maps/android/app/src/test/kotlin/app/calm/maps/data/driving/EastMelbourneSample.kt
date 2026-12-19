package app.calm.maps.data.driving

import app.calm.maps.core.driving.Alert
import app.calm.maps.core.driving.VicCameraReader
import app.calm.maps.data.index.JdbcSql
import app.calm.maps.data.index.gnaf.Bbox
import app.calm.maps.data.index.osm.OsmIndexBuilder
import java.io.File
import java.nio.file.Files
import java.time.Instant

/**
 * A real city `search.sqlite`, built once per test run with the phone's own builder from
 * `test/resources/index/east-melbourne-streets.osm.pbf`: the named roads and suburb boundaries around East Melbourne
 * (lon 144.970–145.002, lat -37.826 to -37.806), cut from BBBike's Melbourne extract of 2026-12-12 with osmium
 * (`extract --strategy=smart -S types=multipolygon,boundary`, then `tags-filter` for named drivable roads and
 * `admin_level` 9/10 relations, metadata dropped).
 */
object EastMelbourneSample {
    val area = Bbox(-37.826, 144.970, -37.806, 145.002)

    val built: File by lazy {
        val sample = requireNotNull(javaClass.getResourceAsStream("/index/east-melbourne-streets.osm.pbf")).readBytes()
        val out = Files.createTempDirectory("street-lines").resolve("search.sqlite").toFile()
        OsmIndexBuilder(JdbcSql, area).build(out, sample.size.toLong(), emptyMap(), {}) { sample.inputStream() }
        out
    }

    /** Victoria's December 2026 mobile camera list, as the app reads it. */
    fun vicMobileList(fetchedAt: Instant): List<Alert> = VicCameraReader.readMobileSites(
        requireNotNull(javaClass.getResourceAsStream("/driving/vic-mobile-camera-locations-december-2026.xlsx")).readBytes(),
        fetchedAt,
    )
}
