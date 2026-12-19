package app.calm.maps.data.offline.routes

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class RouteTarTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `graph ids are level plus the tile number shifted by three`() {
        assertEquals(2L or (519120L shl 3), RouteTar.graphId("2/000/519/120.gph"))
        assertEquals(1L or (18685L shl 3), RouteTar.graphId("1/018/685.gph"))
        assertEquals(0L or (1161L shl 3), RouteTar.graphId("0/001/161.gph"))
    }

    @Test
    fun `the archive is Valhalla's extract layout - index first, every offset pointing at its tile`() {
        val tiles = tmp.newFolder("tiles")
        val contents = mapOf(
            "0/001/161.gph" to ByteArray(700) { 1 },
            "1/018/685.gph" to ByteArray(512) { 2 },
            "2/000/519/120.gph" to ByteArray(3) { 3 },
        )
        for ((name, bytes) in contents) File(tiles, name).apply { parentFile!!.mkdirs() }.writeBytes(bytes)
        File(tiles, "2/000/519/120.gph.tmp").writeBytes(ByteArray(10)) // Valhalla's leftovers aren't packed
        File(tiles, "tile_manifest.json").writeText("{}")

        val list = RouteTar.tilesIn(tiles)
        assertEquals(contents.keys.toList(), list.map { it.name })
        val out = File(tmp.root, "routes.tar")
        RouteTar.write(list, out)
        val bytes = out.readBytes()
        assertEquals(0, bytes.size % 512)
        contents.keys.forEach { assertFalse(it, File(tiles, it).exists()) }

        // Walk the headers like midgard::tar: name, octal size, checksum.
        data class Entry(val name: String, val offset: Int, val size: Int)
        val entries = mutableListOf<Entry>()
        var at = 0
        while (at + 512 <= bytes.size && bytes[at] != 0.toByte()) {
            val h = bytes.copyOfRange(at, at + 512)
            val name = String(h, 0, 100).trimEnd('\u0000')
            val size = String(h, 124, 11).toInt(8)
            val stored = String(h, 148, 6).toInt(8)
            for (i in 148 until 156) h[i] = ' '.code.toByte()
            assertEquals(name, h.sumOf { it.toInt() and 0xff }, stored)
            assertEquals('0'.code.toByte(), h[156])
            entries += Entry(name, at + 512, size)
            at += 512 + (size + 511) / 512 * 512
        }
        assertEquals(listOf(RouteTar.INDEX_FILE) + contents.keys, entries.map { it.name })

        val index = ByteBuffer.wrap(bytes, entries[0].offset, entries[0].size).order(ByteOrder.LITTLE_ENDIAN)
        for (e in entries.drop(1)) {
            assertEquals(e.offset.toLong(), index.long)
            assertEquals(RouteTar.graphId(e.name).toInt(), index.int)
            assertEquals(e.size, index.int)
            assertArrayEquals(contents[e.name], bytes.copyOfRange(e.offset, e.offset + e.size))
        }
    }
}
