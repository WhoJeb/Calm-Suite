package app.calm.maps.core.offline

/**
 * Reads single tiles out of a PMTiles v3 archive. MapLibre does the reading on the phone; this is for checking a
 * finished download (ADR 0005 decision 2.6, "open each part") and for tests and the Mac tool.
 */
class PmtilesReader(private val source: RangeSource) {
    private val first: ByteArray = source.read(0, Header.FIRST_FETCH.toLong())
    val header: Header = Header.decode(first)
    private val root: List<Entry> = Directory.decode(slice(header.rootOffset, header.rootLength), header.internalCompression)

    /** The tile's stored bytes (still in the archive's tile compression), or null when the archive doesn't have it. */
    fun tile(tile: Tile): ByteArray? {
        if (tile.z < header.minZoom || tile.z > header.maxZoom) return null
        val id = TileId.of(tile)
        var directory = root
        repeat(MAX_DEPTH) {
            val entry = find(directory, id) ?: return null
            if (!entry.isLeaf) return source.read(header.tileDataOffset + entry.offset, entry.length.toLong())
            directory = Directory.decode(
                source.read(header.leafOffset + entry.offset, entry.length.toLong()), header.internalCompression,
            )
        }
        throw MalformedArchive("Directories nested deeper than $MAX_DEPTH")
    }

    /** The archive's metadata as JSON text. */
    fun metadataJson(): String =
        header.internalCompression.decompress(source.read(header.metadataOffset, header.metadataLength)).toString(Charsets.UTF_8)

    private fun slice(offset: Long, length: Long): ByteArray =
        if (offset + length <= first.size) first.copyOfRange(offset.toInt(), (offset + length).toInt()) else source.read(offset, length)

    companion object {
        private const val MAX_DEPTH = 4

        /** The entry holding [id]: a tile entry whose run covers it, or the leaf whose range it falls in. */
        internal fun find(entries: List<Entry>, id: Long): Entry? {
            var lo = 0
            var hi = entries.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val c = entries[mid].tileId.compareTo(id)
                when {
                    c == 0 -> return entries[mid]
                    c < 0 -> lo = mid + 1
                    else -> hi = mid - 1
                }
            }
            // hi is now the last entry starting before id.
            if (hi < 0) return null
            val e = entries[hi]
            return when {
                e.isLeaf -> e
                id < e.endId -> e
                else -> null
            }
        }
    }
}
