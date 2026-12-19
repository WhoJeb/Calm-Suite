package app.calm.maps.core.offline

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import kotlin.math.floor
import kotlin.math.ln

/**
 * Cuts a city's map out of a remote PMTiles archive (ADR 0005 decision 2.1): pure Kotlin, following the PMTiles v3
 * spec and `pmtiles extract`'s method. [plan] reads only the header and the directories it needs, and works out the
 * new archive's front (header, directories, metadata) and the range requests for its tile data. [ExtractRun] then
 * fetches the tile data, resumably.
 *
 * The plan knows the finished file's size exactly before any tile is downloaded, which is the download screen's
 * size estimate (ADR 0005 decision 8).
 */
object PmtilesExtract {
    /** The size of each request for leaf directories; they're small and read once, at planning. */
    private const val LEAF_REQUEST = 4L * 1024 * 1024

    fun plan(
        source: RangeSource,
        area: Bbox,
        maxZoom: Int,
        minZoom: Int = 0,
        overfetch: Double = FetchPlan.DEFAULT_OVERFETCH,
        maxRequest: Long = FetchPlan.DEFAULT_MAX_REQUEST,
    ): ExtractPlan {
        val first = source.read(0, Header.FIRST_FETCH.toLong())
        val header = Header.decode(first)
        fun read(offset: Long, length: Long): ByteArray =
            if (offset + length <= first.size) first.copyOfRange(offset.toInt(), (offset + length).toInt()) else source.read(offset, length)

        val lo = maxOf(minZoom, header.minZoom)
        val hi = minOf(maxZoom, header.maxZoom)
        require(lo <= hi) { "The map build has zooms ${header.minZoom}–${header.maxZoom}, not $minZoom–$maxZoom" }
        val wanted = TileCover.ids(area, lo, hi)

        // Walk the directories, reading only leaves that hold a wanted tile, and clip each tile entry to the area.
        val clipped = ArrayList<Entry>()
        var leaves = ArrayList<Pair<Entry, Long>>()
        fun visit(directory: List<Entry>, end: Long) {
            for ((i, e) in directory.withIndex()) {
                val next = if (i + 1 < directory.size) directory[i + 1].tileId else end
                if (e.isLeaf) {
                    if (anyWanted(wanted, e.tileId, next)) leaves += e to next
                } else {
                    clip(e, wanted, clipped)
                }
            }
        }
        visit(Directory.decode(read(header.rootOffset, header.rootLength), header.internalCompression), Long.MAX_VALUE)
        var depth = 0
        while (leaves.isNotEmpty()) {
            if (++depth > 4) throw MalformedArchive("Leaf directories nested too deep")
            val pending = leaves.distinctBy { it.first.offset }.sortedBy { it.first.offset }
            leaves = ArrayList()
            val spans = pending.map { ByteSpan(header.leafOffset + it.first.offset, it.first.length.toLong()) }
            var k = 0
            for (fetch in FetchPlan.merge(spans, overfetch, LEAF_REQUEST)) {
                val bytes = source.read(fetch.span.offset, fetch.span.length)
                for (piece in fetch.pieces) {
                    val start = (piece.offset - fetch.span.offset).toInt()
                    if (start + piece.length > bytes.size) throw MalformedArchive("Leaf directory cut short")
                    val leaf = bytes.copyOfRange(start, start + piece.length.toInt())
                    visit(Directory.decode(leaf, header.internalCompression), pending[k++].second)
                }
            }
        }
        clipped.sortBy { it.tileId }

        // Each stored tile once, in the source's order, which keeps the new archive clustered.
        val stored = clipped.distinctBy { it.offset }.sortedBy { it.offset }
        val newOffset = HashMap<Long, Long>(stored.size * 2)
        var tileBytes = 0L
        for (e in stored) {
            newOffset[e.offset] = tileBytes
            tileBytes += e.length
        }
        val entries = ArrayList<Entry>(clipped.size)
        for (e in clipped) {
            val moved = e.copy(offset = newOffset.getValue(e.offset))
            val last = entries.lastOrNull()
            if (last != null && last.endId == moved.tileId && last.offset == moved.offset && last.length == moved.length) {
                entries[entries.size - 1] = last.copy(runLength = last.runLength + moved.runLength)
            } else {
                entries += moved
            }
        }

        val metadata = if (header.metadataLength > 0) read(header.metadataOffset, header.metadataLength) else ByteArray(0)
        val prefix = ArchiveLayout.build(
            entries = entries, tileDataLength = tileBytes, tileContents = stored.size.toLong(), metadata = metadata,
            internalCompression = header.internalCompression, tileCompression = header.tileCompression, tileType = header.tileType,
            minZoom = lo, maxZoom = hi, bounds = area, center = area.center, centerZoom = centerZoom(area, lo, hi),
            clustered = header.clustered,
        )
        val fetches = FetchPlan.merge(
            stored.map { ByteSpan(header.tileDataOffset + it.offset, it.length.toLong()) }, overfetch, maxRequest,
        )
        return ExtractPlan(
            sourceHeader = first.copyOf(Header.LENGTH), prefix = prefix, fetches = fetches,
            addressedTiles = entries.sumOf { it.runLength.toLong() },
        )
    }

    /** Whether any of the sorted [wanted] IDs is in [start, end). */
    private fun anyWanted(wanted: LongArray, start: Long, end: Long): Boolean {
        val i = lowerBound(wanted, start)
        return i < wanted.size && wanted[i] < end
    }

    /** Adds the parts of [e]'s run that are wanted, as runs of consecutive wanted IDs. */
    private fun clip(e: Entry, wanted: LongArray, out: MutableList<Entry>) {
        var i = lowerBound(wanted, e.tileId)
        while (i < wanted.size && wanted[i] < e.endId) {
            val start = wanted[i]
            var run = 1
            while (i + 1 < wanted.size && wanted[i + 1] == wanted[i] + 1 && wanted[i + 1] < e.endId) {
                i++
                run++
            }
            out += Entry(start, e.offset, e.length, run)
            i++
        }
    }

    private fun lowerBound(a: LongArray, key: Long): Int {
        var lo = 0
        var hi = a.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (a[mid] < key) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** About the zoom at which the whole area fills a phone screen. */
    private fun centerZoom(area: Bbox, lo: Int, hi: Int): Int {
        val span = (area.east - area.west).coerceAtLeast(1e-6)
        return floor(ln(360.0 / span) / ln(2.0) + 1).toInt().coerceIn(lo, hi)
    }
}

/**
 * Everything needed to write a city's map file, worked out before any tile is fetched: the new archive's front
 * ([prefix]: header, directories, metadata) and the range requests whose [Fetch.pieces], in order, are its tile
 * data. Saved to disk with [writeTo] so a download can carry on after the app is killed.
 */
class ExtractPlan(
    /** The source archive's header when planned; a different header on resume means the build changed. */
    val sourceHeader: ByteArray,
    val prefix: ByteArray,
    val fetches: List<Fetch>,
    /** How many tiles the new archive answers for (z0 to max zoom over the area). */
    val addressedTiles: Long,
) {
    /** The bytes of tile data the new archive holds. */
    val tileBytes: Long = fetches.sumOf { f -> f.pieces.sumOf { it.length } }

    /** The finished file's size, exactly. */
    val totalBytes: Long get() = prefix.size + tileBytes

    /** What the download will pull over the network: the requests, gaps included. */
    val downloadBytes: Long get() = fetches.sumOf { it.span.length }

    fun writeTo(out: OutputStream) {
        val b = ByteArrayOutputStream()
        b.write(MAGIC)
        Varint.write(b, sourceHeader.size.toLong()); b.write(sourceHeader)
        Varint.write(b, prefix.size.toLong()); b.write(prefix)
        Varint.write(b, addressedTiles)
        Varint.write(b, fetches.size.toLong())
        for (f in fetches) {
            Varint.write(b, f.span.offset)
            Varint.write(b, f.span.length)
            Varint.write(b, f.pieces.size.toLong())
            for (p in f.pieces) {
                Varint.write(b, p.offset - f.span.offset)
                Varint.write(b, p.length)
            }
        }
        b.writeTo(out)
    }

    companion object {
        private val MAGIC = "CALMPLAN1\n".toByteArray(Charsets.US_ASCII)

        fun readFrom(input: InputStream): ExtractPlan {
            val bytes = input.readBytes()
            if (bytes.size < MAGIC.size || !bytes.copyOf(MAGIC.size).contentEquals(MAGIC)) throw MalformedArchive("Not a saved extract plan")
            val r = Varint.Reader(bytes, MAGIC.size)
            val sourceHeader = r.take(r.next().toInt())
            val prefix = r.take(r.next().toInt())
            val addressed = r.next()
            val fetches = List(r.next().toInt()) {
                val span = ByteSpan(r.next(), r.next())
                val pieces = List(r.next().toInt()) { ByteSpan(span.offset + r.next(), r.next()) }
                Fetch(span, pieces)
            }
            return ExtractPlan(sourceHeader, prefix, fetches, addressed)
        }
    }
}

/** The remote map build isn't the one a paused download was planned against: plan again from the start. */
class SourceChanged : Exception("The map build changed since this download was planned")
