package app.calm.maps.core.offline

import org.junit.Assume.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Not part of the normal run: it reads the real Protomaps build over the network. Run by hand on the Mac, with the
 * same code the phone uses (`HttpRangeSource`, `PmtilesExtract`, `ExtractRun`):
 *
 *     CALM_REAL_EXTRACT=/some/folder ./gradlew :core:test --tests '*RealExtractCheck*'
 *
 * It writes a small extract (a few inner-Melbourne suburbs to zoom 15) into that folder, checks it reads back, and
 * prints size estimates. Protomaps asks people not to hammer its builds: run it once or twice, not in CI.
 * `CALM_REAL_ESTIMATES=1` also plans the preset cities (directories only, no tiles).
 */
class RealExtractCheck {
    private val folder = System.getenv("CALM_REAL_EXTRACT")
    private val build = "https://build.protomaps.com/20260811.pmtiles"

    /** Counts what the planner and the run pull over the network. */
    private class Counting(private val inner: RangeSource) : RangeSource {
        var requests = 0
        var bytes = 0L
        override fun read(offset: Long, length: Long): ByteArray =
            inner.read(offset, length).also { requests++; bytes += it.size }
    }

    @Test
    fun cutsAFewSuburbsOutOfTheRealBuild() {
        assumeTrue(folder != null)
        val out = File(folder!!).apply { mkdirs() }
        // Fitzroy, Collingwood, Carlton, Abbotsford and a bit of the CBD.
        val suburbs = Bbox(144.955, -37.815, 145.005, -37.780)
        val source = Counting(HttpRangeSource(build))
        val started = System.nanoTime()
        val plan = PmtilesExtract.plan(source, suburbs, maxZoom = 15)
        val planned = source.requests to source.bytes
        val file = File(out, "inner-melbourne.pmtiles")
        File(out, "inner-melbourne.progress").delete()
        file.delete()
        ExtractRun(plan, file, File(out, "inner-melbourne.progress")).run(source)
        val seconds = (System.nanoTime() - started) / 1e9
        println("REAL inner Melbourne z0-15: ${plan.addressedTiles} tiles, estimate ${plan.totalBytes} B, file ${file.length()} B, " +
            "planning ${planned.first} requests / ${planned.second} B, tiles ${plan.fetches.size} requests / ${plan.downloadBytes} B, " +
            "total ${source.requests} requests / ${source.bytes} B in ${"%.1f".format(seconds)} s")
        assertEquals(plan.totalBytes, file.length())

        // Read it back with the phone's reader and compare a few tiles with the build itself.
        val local = PmtilesReader(FileRangeSource(file))
        val remote = PmtilesReader(source)
        for (t in listOf(Tile(15, 29580, 20105), Tile(12, 3697, 2513), Tile(0, 0, 0))) {
            val mine = assertNotNull(local.tile(t), "tile $t")
            assertContentEquals(remote.tile(t), mine, "tile $t")
        }
        println("REAL metadata starts: ${local.metadataJson().take(120)}")
    }

    @Test
    fun estimatesThePresetCities() {
        assumeTrue(folder != null && System.getenv("CALM_REAL_ESTIMATES") != null)
        val presets = mapOf(
            "Melbourne" to Bbox(144.50, -38.20, 145.50, -37.50),
            "Sydney" to Bbox(150.50, -34.20, 151.35, -33.55),
            "Chongqing" to Bbox(106.25, 29.30, 106.85, 29.85),
            "Dallas" to Bbox(-97.10, 32.60, -96.50, 33.10),
            "Tennessee" to Bbox(-90.31, 34.98, -81.65, 36.68),
        )
        for ((name, area) in presets) {
            val source = Counting(HttpRangeSource(build))
            val plan = PmtilesExtract.plan(source, area, maxZoom = 15)
            println("REAL estimate $name z0-15: ${plan.addressedTiles} tiles, ${plan.totalBytes / 1_000_000} MB, " +
                "${plan.fetches.size} tile requests; planning read ${source.requests} requests / ${source.bytes / 1000} kB")
        }
    }
}
