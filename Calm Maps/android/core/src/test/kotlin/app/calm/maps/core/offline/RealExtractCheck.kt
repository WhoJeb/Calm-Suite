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
 * `CALM_REAL_ESTIMATES=1` also plans [KnownAreas] (directories only, no tiles) for their listed sizes.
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
    fun estimatesTheKnownAreas() {
        assumeTrue(folder != null && System.getenv("CALM_REAL_ESTIMATES") != null)
        // One source for all of them, remembering what it read: neighbouring areas share directories.
        val source = Counting(Remembering(HttpRangeSource(build)))
        for (known in KnownAreas.AUSTRALIA) {
            val plan = PmtilesExtract.plan(source, known.area, maxZoom = 15)
            println("REAL estimate ${known.name} z0-15: ${plan.addressedTiles} tiles, ${(plan.totalBytes + 500_000) / 1_000_000} MB " +
                "(listed ${known.estimateMb})")
        }
        println("REAL planning read ${source.requests} requests / ${source.bytes / 1000} kB in all")
    }

    /** Keeps every range it has read, so a directory read twice is fetched once. */
    private class Remembering(private val inner: RangeSource) : RangeSource {
        private val seen = HashMap<Pair<Long, Long>, ByteArray>()
        override fun read(offset: Long, length: Long): ByteArray = seen.getOrPut(offset to length) { inner.read(offset, length) }
    }
}
