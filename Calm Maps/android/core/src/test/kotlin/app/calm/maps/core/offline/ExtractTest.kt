package app.calm.maps.core.offline

import app.calm.maps.core.geo.LatLng
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The extract end to end, against a made-up world archive: every tile of zooms 0–7 holds its own "z/x/y" text,
 * except the open sea (the western quarter of the world at zooms 6–7), which is one shared tile, as in Protomaps'
 * builds. 21,845 tiles, so the source needs leaf directories.
 */
class ExtractTest {
    private val dir: File = Files.createTempDirectory("extract-test").toFile()

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private val sea = "sea".toByteArray()

    private fun contentOf(t: Tile): ByteArray =
        if (t.z >= 6 && t.x < (1 shl t.z) / 4) sea else "${t.z}/${t.x}/${t.y}".toByteArray()

    private val world: ByteArray by lazy { buildArchive(maxZoom = 7) }

    private fun buildArchive(maxZoom: Int): ByteArray {
        val ids = (0..maxZoom).flatMap { z -> (0 until (1 shl z)).flatMap { x -> (0 until (1 shl z)).map { y -> TileId.of(z, x, y) } } }.sorted()
        val data = ByteArrayOutputStream()
        val offsets = HashMap<String, Long>()
        val entries = ArrayList<Entry>()
        for (id in ids) {
            val bytes = contentOf(TileId.toTile(id))
            val key = String(bytes)
            val offset = offsets.getOrPut(key) { data.size().toLong().also { data.write(bytes) } }
            val last = entries.lastOrNull()
            if (last != null && last.offset == offset && last.endId == id) entries[entries.size - 1] = last.copy(runLength = last.runLength + 1)
            else entries += Entry(id, offset, bytes.size, 1)
        }
        val prefix = ArchiveLayout.build(
            entries = entries, tileDataLength = data.size().toLong(), tileContents = offsets.size.toLong(),
            metadata = Compression.GZIP.compress("""{"name":"test world"}""".toByteArray()),
            internalCompression = Compression.GZIP, tileCompression = Compression.NONE, tileType = TileType.MVT,
            minZoom = 0, maxZoom = maxZoom, bounds = Bbox(-180.0, -85.0, 180.0, 85.0), center = LatLng(0.0, 0.0), centerZoom = 0,
        )
        return prefix + data.toByteArray()
    }

    /** An archive in memory that counts its range requests and can be made to fail after a number of them. */
    private class MemorySource(private val bytes: ByteArray, var failAfter: Int = Int.MAX_VALUE) : RangeSource {
        var requests = 0
        override fun read(offset: Long, length: Long): ByteArray {
            if (requests >= failAfter) throw IOException("Wi-Fi dropped")
            requests++
            val end = minOf(bytes.size.toLong(), offset + length).toInt()
            return bytes.copyOfRange(offset.toInt(), end)
        }
    }

    // Around Melbourne, but any box works.
    private val box = Bbox(144.5, -38.2, 145.5, -37.5)

    private fun extract(source: RangeSource, area: Bbox = box, maxZoom: Int = 6): File {
        val plan = PmtilesExtract.plan(source, area, maxZoom)
        val out = File(dir, "map.pmtiles")
        ExtractRun(plan, out, File(dir, "map.progress")).run(source)
        return out
    }

    @Test
    fun theSourceArchiveIsReadableAndNeedsLeafDirectories() {
        val reader = PmtilesReader(MemorySource(world))
        assertTrue(reader.header.leafLength > 0)
        assertContentEquals("5/12/9".toByteArray(), reader.tile(Tile(5, 12, 9)))
        assertContentEquals(sea, reader.tile(Tile(7, 3, 100)))
    }

    @Test
    fun everyTileOfTheAreaUpToMaxZoomIsInTheExtractWithItsBytes() {
        val out = PmtilesReader(FileRangeSource(extract(MemorySource(world))))
        for (id in TileCover.ids(box, 0, 6)) {
            val t = TileId.toTile(id)
            assertContentEquals(contentOf(t), out.tile(t), "tile $t")
        }
    }

    @Test
    fun tilesOutsideTheAreaOrAboveMaxZoomAreLeftOut() {
        val out = PmtilesReader(FileRangeSource(extract(MemorySource(world))))
        assertNull(out.tile(Tile(6, 0, 0)))
        assertNull(out.tile(Tile(7, 115, 78))) // inside the box, but deeper than asked
        assertEquals(0, out.header.minZoom)
        assertEquals(6, out.header.maxZoom)
        assertEquals(box, out.header.bounds)
        assertEquals(TileCover.count(box, 0, 6), out.header.addressedTiles)
    }

    @Test
    fun maxZoomIsCappedAtTheSourcesOwn() {
        val out = PmtilesReader(FileRangeSource(extract(MemorySource(world), maxZoom = 15)))
        assertEquals(7, out.header.maxZoom)
    }

    @Test
    fun sharedTilesAreStoredOnce() {
        // A box out at sea at zooms 6–7: many tiles, one stored copy.
        val atSea = Bbox(-170.0, -10.0, -150.0, 10.0)
        val file = extract(MemorySource(world), atSea, maxZoom = 7)
        val out = PmtilesReader(FileRangeSource(file))
        assertContentEquals(sea, out.tile(Tile(7, 4, 60)))
        val seaTiles = TileCover.count(atSea, 6, 7)
        assertTrue(seaTiles > 10)
        assertEquals(out.header.addressedTiles - seaTiles + 1, out.header.tileContents)
    }

    @Test
    fun theEstimateIsTheFinalSizeExactly() {
        val source = MemorySource(world)
        val plan = PmtilesExtract.plan(source, box, 6)
        val out = File(dir, "map.pmtiles")
        ExtractRun(plan, out, File(dir, "map.progress")).run(source)
        assertEquals(plan.totalBytes, out.length())
        assertEquals(TileCover.count(box, 0, 6), plan.addressedTiles)
    }

    @Test
    fun tileDataComesInFewRequests() {
        val source = MemorySource(world)
        val plan = PmtilesExtract.plan(source, Bbox(100.0, -45.0, 160.0, -5.0), 7)
        assertTrue(plan.fetches.size < plan.addressedTiles / 4, "${plan.fetches.size} requests for ${plan.addressedTiles} tiles")
    }

    @Test
    fun aDownloadCutOffPartWayResumesWhereItStoppedAndEndsTheSame() {
        val wholeArea = Bbox(100.0, -45.0, 160.0, -5.0)
        val reference = File(dir, "reference.pmtiles").also {
            val s = MemorySource(world)
            ExtractRun(PmtilesExtract.plan(s, wholeArea, 7, maxRequest = 64), it, File(dir, "reference.progress")).run(s)
        }

        val source = MemorySource(world)
        val plan = PmtilesExtract.plan(source, wholeArea, 7, maxRequest = 64)
        assertTrue(plan.fetches.size > 4, "want several requests, got ${plan.fetches.size}")
        val out = File(dir, "map.pmtiles")
        val progress = File(dir, "map.progress")
        source.failAfter = source.requests + 3
        assertFailsWith<IOException> { ExtractRun(plan, out, progress).run(source) }

        // The plan is saved and read back, as the phone does across a restart.
        val saved = File(dir, "map.plan").also { f -> f.outputStream().use(plan::writeTo) }
        val reloaded = saved.inputStream().use(ExtractPlan::readFrom)
        val requestsBefore = source.requests
        source.failAfter = Int.MAX_VALUE
        val seen = mutableListOf<Long>()
        ExtractRun(reloaded, out, progress).run(source) { done, _ -> seen += done }

        assertContentEquals(reference.readBytes(), out.readBytes())
        // It carried on rather than starting again: fewer requests than a whole run, and progress never went back.
        assertTrue(source.requests - requestsBefore < plan.fetches.size)
        assertEquals(seen.sorted(), seen)
    }

    @Test
    fun aSourceThatChangedUnderAPausedDownloadIsRefused() {
        val source = MemorySource(world)
        val plan = PmtilesExtract.plan(source, box, 6, maxRequest = 64)
        val out = File(dir, "map.pmtiles")
        val progress = File(dir, "map.progress")
        source.failAfter = source.requests + 2
        assertFailsWith<IOException> { ExtractRun(plan, out, progress).run(source) }

        val rebuilt = buildArchive(maxZoom = 6)
        assertFailsWith<SourceChanged> { ExtractRun(plan, out, progress).run(MemorySource(rebuilt)) }
    }

    @Test
    fun theMetadataIsCopied() {
        val out = PmtilesReader(FileRangeSource(extract(MemorySource(world))))
        assertEquals("""{"name":"test world"}""", out.metadataJson())
    }

    @Test
    fun aBigExtractSplitsItsDirectoryIntoLeavesAndStaysReadable() {
        // The whole made-up world: 21,845 tiles, too many entries for the 16 KiB root.
        val everywhere = Bbox(-179.9, -85.0, 179.9, 85.0)
        val out = PmtilesReader(FileRangeSource(extract(MemorySource(world), everywhere, maxZoom = 7)))
        assertTrue(out.header.leafLength > 0)
        assertTrue(out.header.rootOffset + out.header.rootLength <= Header.FIRST_FETCH)
        assertNotNull(out.tile(Tile(7, 127, 127)))
        assertContentEquals("7/100/20".toByteArray(), out.tile(Tile(7, 100, 20)))
    }
}
