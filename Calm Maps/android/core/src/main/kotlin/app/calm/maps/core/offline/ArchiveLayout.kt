package app.calm.maps.core.offline

import app.calm.maps.core.geo.LatLng
import java.io.ByteArrayOutputStream

/**
 * Lays out the front of a new PMTiles v3 archive, everything before the tile data: header, root directory,
 * metadata, leaf directories. The tile data follows, in the offsets the [entries] give.
 *
 * Directories are split the way go-pmtiles does it: everything in the root if it fits in the first 16 KiB with the
 * header; otherwise leaves of 4,096 entries or more, growing by a fifth until the root of leaf pointers fits.
 */
object ArchiveLayout {
    private const val ROOT_ROOM = Header.FIRST_FETCH - Header.LENGTH

    fun build(
        entries: List<Entry>,
        tileDataLength: Long,
        tileContents: Long,
        metadata: ByteArray,
        internalCompression: Compression,
        tileCompression: Compression,
        tileType: TileType,
        minZoom: Int,
        maxZoom: Int,
        bounds: Bbox,
        center: LatLng,
        centerZoom: Int,
        clustered: Boolean = true,
    ): ByteArray {
        val (root, leaves) = directories(entries, internalCompression)
        val header = Header(
            rootOffset = Header.LENGTH.toLong(), rootLength = root.size.toLong(),
            metadataOffset = (Header.LENGTH + root.size).toLong(), metadataLength = metadata.size.toLong(),
            leafOffset = (Header.LENGTH + root.size + metadata.size).toLong(), leafLength = leaves.size.toLong(),
            tileDataOffset = (Header.LENGTH + root.size + metadata.size + leaves.size).toLong(), tileDataLength = tileDataLength,
            addressedTiles = entries.sumOf { it.runLength.toLong() }, tileEntries = entries.size.toLong(), tileContents = tileContents,
            clustered = clustered, internalCompression = internalCompression, tileCompression = tileCompression, tileType = tileType,
            minZoom = minZoom, maxZoom = maxZoom, bounds = bounds, centerZoom = centerZoom, center = center,
        )
        val out = ByteArrayOutputStream(Header.LENGTH + root.size + metadata.size + leaves.size)
        out.write(header.encode())
        out.write(root)
        out.write(metadata)
        out.write(leaves)
        return out.toByteArray()
    }

    /** The root directory's bytes and the leaf directories' bytes (empty when everything fits in the root). */
    fun directories(entries: List<Entry>, compression: Compression): Pair<ByteArray, ByteArray> {
        if (entries.size < 16_384) {
            val root = Directory.encode(entries, compression)
            if (root.size <= ROOT_ROOM) return root to ByteArray(0)
        }
        var leafSize = maxOf(4096f, entries.size / 3500f)
        while (true) {
            val leaves = ByteArrayOutputStream()
            val pointers = ArrayList<Entry>()
            var i = 0
            while (i < entries.size) {
                val end = minOf(entries.size, i + leafSize.toInt())
                val leaf = Directory.encode(entries.subList(i, end), compression)
                pointers += Entry(entries[i].tileId, leaves.size().toLong(), leaf.size, 0)
                leaves.write(leaf)
                i = end
            }
            val root = Directory.encode(pointers, compression)
            if (root.size <= ROOT_ROOM) return root to leaves.toByteArray()
            leafSize *= 1.2f
        }
    }
}
