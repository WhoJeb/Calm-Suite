package app.calm.maps.data.offline.routes

import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Packs a finished tile folder into `routes.tar`, the one file a route area keeps (ADR 0005 decision 1: Valhalla's
 * `tile_extract`), laid out as Valhalla's own `valhalla_build_extract` writes it: a plain ustar archive whose first
 * entry, `index.bin`, lists every tile's data offset, graph id and size, so the router finds tiles without scanning
 * the archive. Tiles are named by their path in the folder (`2/000/519/120.gph`).
 *
 * Each tile is deleted once it's in the archive, so packing needs about one tile's room on top of the tiles, not a
 * second copy of them.
 */
object RouteTar {
    private const val BLOCK = 512
    const val INDEX_FILE = "index.bin"
    private const val INDEX_ENTRY = 16 // uint64 offset, uint32 tile id, uint32 size, little-endian

    /** A tile in the folder: its archive name and graph id. */
    data class Tile(val file: File, val name: String, val id: Long)

    /** The tiles under [tileDir] in archive order (levels 0–2; Valhalla's working files are left out). */
    fun tilesIn(tileDir: File): List<Tile> =
        listOf("0", "1", "2").flatMap { level ->
            File(tileDir, level).walkTopDown().filter { it.isFile && it.name.endsWith(".gph") }.map { f ->
                val name = f.relativeTo(tileDir).invariantSeparatorsPath
                Tile(f, name, graphId(name))
            }.toList()
        }.sortedBy { it.name }

    /** `2/000/519/120.gph` → level 2, tile 519120: Valhalla's graph id `level | tile << 3`. */
    fun graphId(name: String): Long {
        val parts = name.removeSuffix(".gph").split('/')
        val level = parts.first().toLong()
        val tile = parts.drop(1).joinToString("").toLong()
        return level or (tile shl 3)
    }

    /**
     * Writes [tiles] to [out] (replacing it), deleting each tile file once written when [deleteTiles]. [progress] gets
     * tiles done of the total. Returns the archive's size.
     */
    fun write(tiles: List<Tile>, out: File, deleteTiles: Boolean = true, progress: (Int, Int) -> Unit = { _, _ -> }): Long {
        require(tiles.isNotEmpty()) { "No route tiles were built" }
        require(tiles.all { it.name.length < 100 }) { "A tile name is too long for a tar header" }
        val indexSize = tiles.size.toLong() * INDEX_ENTRY
        // Every offset is known before writing: a header block, then the data padded to whole blocks.
        var offset = BLOCK + padded(indexSize)
        val index = ByteBuffer.allocate(indexSize.toInt()).order(ByteOrder.LITTLE_ENDIAN)
        val sizes = tiles.map { it.file.length() }
        for ((tile, size) in tiles.zip(sizes)) {
            index.putLong(offset + BLOCK)
            index.putInt(tile.id.toInt())
            index.putInt(size.toInt())
            offset += BLOCK + padded(size)
        }
        out.delete()
        FileOutputStream(out).buffered(1 shl 16).use { os ->
            entry(os, INDEX_FILE, index.array())
            tiles.forEachIndexed { i, tile ->
                header(os, tile.name, sizes[i])
                tile.file.inputStream().use { it.copyTo(os, 1 shl 16) }
                pad(os, sizes[i])
                if (deleteTiles) tile.file.delete()
                progress(i + 1, tiles.size)
            }
            os.write(ByteArray(BLOCK * 2)) // end of archive
        }
        return out.length()
    }

    private fun entry(os: OutputStream, name: String, data: ByteArray) {
        header(os, name, data.size.toLong())
        os.write(data)
        pad(os, data.size.toLong())
    }

    private fun padded(size: Long) = (size + BLOCK - 1) / BLOCK * BLOCK

    private fun pad(os: OutputStream, size: Long) {
        val extra = (padded(size) - size).toInt()
        if (extra > 0) os.write(ByteArray(extra))
    }

    /** A ustar header block for a regular file. */
    internal fun header(os: OutputStream, name: String, size: Long) {
        val h = ByteArray(BLOCK)
        fun put(at: Int, text: String) = text.toByteArray(Charsets.US_ASCII).copyInto(h, at)
        put(0, name)
        put(100, "0000644\u0000")
        put(108, "0000000\u0000")
        put(116, "0000000\u0000")
        put(124, size.toString(8).padStart(11, '0') + "\u0000")
        put(136, "00000000000\u0000")
        h[156] = '0'.code.toByte()
        put(257, "ustar\u0000")
        put(263, "00")
        // The checksum is the byte sum with its own field read as spaces.
        for (i in 148 until 156) h[i] = ' '.code.toByte()
        val sum = h.sumOf { it.toInt() and 0xff }
        put(148, sum.toString(8).padStart(6, '0') + "\u0000 ")
        os.write(h)
    }
}
