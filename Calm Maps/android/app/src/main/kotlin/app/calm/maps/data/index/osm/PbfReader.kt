package app.calm.maps.data.index.osm

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.util.zip.Inflater

/** One OpenStreetMap node with its tags. */
class OsmNode(val id: Long, val lat: Double, val lon: Double, val tags: Map<String, String>)

/** One way: its tags and node ids (refs), in order. */
class OsmWay(val id: Long, val tags: Map<String, String>, val refs: LongArray)

/** One relation: its tags and members (way members' ids and roles; node and relation members are left out). */
class OsmRelation(val id: Long, val tags: Map<String, String>, val wayIds: LongArray, val wayRoles: Array<String>)

/** What the file's header says: its replication timestamp (seconds) when it has one. */
class OsmHeader(val replicationTimestamp: Long?, val source: String?)

/**
 * A small reader for OpenStreetMap's `.osm.pbf` format (the files BBBike and Geofabrik publish), written here instead
 * of pulling in protobuf-java: blobs are zlib or raw, blocks hold plain nodes, dense nodes, ways and relations.
 * Relations are read only when asked for ([wantRelations]): suburb boundaries for the street lines.
 *
 * Memory stays small: one block (at most 32 MB uncompressed by the format's rules, usually about 1 MB) at a time.
 * [read] calls back for each node and way; set [wantNodes] / [wantWays] false to skip decoding the other kind.
 */
class PbfReader(
    private val wantNodes: Boolean = true,
    private val wantWays: Boolean = true,
    private val wantRelations: Boolean = false,
) {
    private var onRelation: (OsmRelation) -> Unit = {}

    /** Called for every node, tagged or not, without building an [OsmNode]: for looking up way coordinates. */
    private var onCoord: ((id: Long, lat: Double, lon: Double) -> Unit)? = null

    /**
     * Reads the whole file. [onNode] gets tagged nodes only; [onCoord], if given, gets every node's position cheaply.
     * [onBlock] reports how many file bytes have been read, for progress.
     */
    fun read(
        input: InputStream,
        onHeader: (OsmHeader) -> Unit = {},
        onNode: (OsmNode) -> Unit = {},
        onWay: (OsmWay) -> Unit = {},
        onCoord: ((id: Long, lat: Double, lon: Double) -> Unit)? = null,
        onBlock: (bytesRead: Long) -> Unit = {},
        onRelation: (OsmRelation) -> Unit = {},
    ) {
        this.onCoord = onCoord
        this.onRelation = onRelation
        val data = DataInputStream(input.buffered(1 shl 16))
        var bytesRead = 0L
        val inflater = Inflater()
        try {
            while (true) {
                val headerLength = try {
                    data.readInt()
                } catch (_: EOFException) {
                    break
                }
                if (headerLength !in 1..64 * 1024) throw IOException("Bad blob header length $headerLength")
                val headerBytes = ByteArray(headerLength).also { data.readFully(it) }
                var type = ""
                var dataSize = 0
                Proto(headerBytes).forEach { field, p ->
                    when (field) {
                        1 -> type = p.string()
                        3 -> dataSize = p.varint().toInt()
                        else -> p.skip()
                    }
                }
                val blobBytes = ByteArray(dataSize).also { data.readFully(it) }
                bytesRead += 4 + headerLength + dataSize
                val block = unpack(blobBytes, inflater)
                when (type) {
                    "OSMHeader" -> onHeader(header(block))
                    "OSMData" -> primitiveBlock(block, onNode, onWay)
                }
                onBlock(bytesRead)
            }
        } finally {
            inflater.end()
        }
    }

    private fun unpack(blob: ByteArray, inflater: Inflater): ByteArray {
        var raw: ByteArray? = null
        var rawSize = 0
        var zlib: ByteArray? = null
        Proto(blob).forEach { field, p ->
            when (field) {
                1 -> raw = p.bytes()
                2 -> rawSize = p.varint().toInt()
                3 -> zlib = p.bytes()
                else -> {
                    if (field in 4..7) throw IOException("Unsupported PBF compression (field $field)")
                    p.skip()
                }
            }
        }
        raw?.let { return it }
        val z = zlib ?: return ByteArray(0)
        inflater.reset()
        inflater.setInput(z)
        val out = ByteArray(rawSize)
        var n = 0
        while (n < rawSize) {
            val r = inflater.inflate(out, n, rawSize - n)
            if (r == 0 && (inflater.finished() || inflater.needsInput())) break
            n += r
        }
        if (n != rawSize) throw IOException("Blob inflated to $n bytes, expected $rawSize")
        return out
    }

    private fun header(block: ByteArray): OsmHeader {
        var timestamp: Long? = null
        var source: String? = null
        Proto(block).forEach { field, p ->
            when (field) {
                17 -> source = p.string()
                32 -> timestamp = p.varint()
                else -> p.skip()
            }
        }
        return OsmHeader(timestamp, source)
    }

    private fun primitiveBlock(block: ByteArray, onNode: (OsmNode) -> Unit, onWay: (OsmWay) -> Unit) {
        var strings: Array<String> = emptyArray()
        val groups = ArrayList<Pair<Int, Int>>()
        var granularity = 100L
        var latOffset = 0L
        var lonOffset = 0L
        Proto(block).forEach { field, p ->
            when (field) {
                1 -> strings = stringTable(p.bytes())
                2 -> groups += p.span()
                17 -> granularity = p.varint()
                19 -> latOffset = p.varint()
                20 -> lonOffset = p.varint()
                else -> p.skip()
            }
        }
        val geo = Geo(granularity, latOffset, lonOffset)
        for ((start, end) in groups) {
            Proto(block, start, end).forEach { field, p ->
                when (field) {
                    1 -> if (wantNodes) node(p.subProto(), strings, geo, onNode) else p.skip()
                    2 -> if (wantNodes) dense(p.subProto(), strings, geo, onNode) else p.skip()
                    3 -> if (wantWays) way(p.subProto(), strings, onWay) else p.skip()
                    4 -> if (wantRelations) relation(p.subProto(), strings) else p.skip()
                    else -> p.skip()
                }
            }
        }
    }

    private class Geo(val granularity: Long, val latOffset: Long, val lonOffset: Long) {
        fun lat(v: Long) = (latOffset + granularity * v) * 1e-9
        fun lon(v: Long) = (lonOffset + granularity * v) * 1e-9
    }

    private fun stringTable(bytes: ByteArray): Array<String> {
        val out = ArrayList<String>()
        Proto(bytes).forEach { field, p -> if (field == 1) out += p.string() else p.skip() }
        return out.toTypedArray()
    }

    private fun node(p: Proto, strings: Array<String>, geo: Geo, onNode: (OsmNode) -> Unit) {
        var id = 0L
        var keys = LongArray(0)
        var vals = LongArray(0)
        var lat = 0L
        var lon = 0L
        p.forEach { field, q ->
            when (field) {
                1 -> id = zigzag(q.varint())
                2 -> keys = q.packed()
                3 -> vals = q.packed()
                8 -> lat = zigzag(q.varint())
                9 -> lon = zigzag(q.varint())
                else -> q.skip()
            }
        }
        onCoord?.invoke(id, geo.lat(lat), geo.lon(lon))
        if (keys.isEmpty()) return
        val tags = HashMap<String, String>(keys.size * 2)
        for (i in keys.indices) tags[strings[keys[i].toInt()]] = strings[vals[i].toInt()]
        onNode(OsmNode(id, geo.lat(lat), geo.lon(lon), tags))
    }

    private fun dense(p: Proto, strings: Array<String>, geo: Geo, onNode: (OsmNode) -> Unit) {
        var ids = LongArray(0)
        var lats = LongArray(0)
        var lons = LongArray(0)
        var keysVals = LongArray(0)
        p.forEach { field, q ->
            when (field) {
                1 -> ids = q.packed()
                8 -> lats = q.packed()
                9 -> lons = q.packed()
                10 -> keysVals = q.packed()
                else -> q.skip()
            }
        }
        var id = 0L
        var lat = 0L
        var lon = 0L
        var kv = 0
        for (i in ids.indices) {
            id += zigzag(ids[i])
            lat += zigzag(lats[i])
            lon += zigzag(lons[i])
            var tags: HashMap<String, String>? = null
            if (keysVals.isNotEmpty()) {
                while (kv < keysVals.size && keysVals[kv] != 0L) {
                    val k = strings[keysVals[kv].toInt()]
                    val v = strings[keysVals[kv + 1].toInt()]
                    (tags ?: HashMap<String, String>(8).also { tags = it })[k] = v
                    kv += 2
                }
                kv++ // the 0 that ends this node's tags
            }
            onCoord?.invoke(id, geo.lat(lat), geo.lon(lon))
            val t = tags ?: continue
            onNode(OsmNode(id, geo.lat(lat), geo.lon(lon), t))
        }
    }

    private fun way(p: Proto, strings: Array<String>, onWay: (OsmWay) -> Unit) {
        var id = 0L
        var keys = LongArray(0)
        var vals = LongArray(0)
        var refs = LongArray(0)
        p.forEach { field, q ->
            when (field) {
                1 -> id = q.varint()
                2 -> keys = q.packed()
                3 -> vals = q.packed()
                8 -> refs = q.packed()
                else -> q.skip()
            }
        }
        var r = 0L
        for (i in refs.indices) {
            r += zigzag(refs[i])
            refs[i] = r
        }
        val tags = HashMap<String, String>(keys.size * 2)
        for (i in keys.indices) tags[strings[keys[i].toInt()]] = strings[vals[i].toInt()]
        onWay(OsmWay(id, tags, refs))
    }

    private fun relation(p: Proto, strings: Array<String>) {
        var id = 0L
        var keys = LongArray(0)
        var vals = LongArray(0)
        var roles = LongArray(0)
        var memids = LongArray(0)
        var types = LongArray(0)
        p.forEach { field, q ->
            when (field) {
                1 -> id = q.varint()
                2 -> keys = q.packed()
                3 -> vals = q.packed()
                8 -> roles = q.packed()
                9 -> memids = q.packed()
                10 -> types = q.packed()
                else -> q.skip()
            }
        }
        val tags = HashMap<String, String>(keys.size * 2)
        for (i in keys.indices) tags[strings[keys[i].toInt()]] = strings[vals[i].toInt()]
        val wayIds = ArrayList<Long>()
        val wayRoles = ArrayList<String>()
        var m = 0L
        for (i in memids.indices) {
            m += zigzag(memids[i])
            if (types.getOrNull(i) == 1L) {
                wayIds += m
                wayRoles += roles.getOrNull(i)?.let { strings[it.toInt()] }.orEmpty()
            }
        }
        onRelation(OsmRelation(id, tags, wayIds.toLongArray(), wayRoles.toTypedArray()))
    }

    private fun zigzag(v: Long): Long = (v ushr 1) xor -(v and 1)
}

/** A protobuf message reader over a byte range: just varints, length-delimited fields and skipping. */
internal class Proto(private val buf: ByteArray, private var pos: Int = 0, private val end: Int = buf.size) {
    private var wireType = 0

    fun forEach(body: (field: Int, p: Proto) -> Unit) {
        while (pos < end) {
            val key = varint()
            wireType = (key and 7).toInt()
            body((key ushr 3).toInt(), this)
        }
    }

    fun varint(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            val b = buf[pos++].toInt()
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
            if (shift > 63) throw IOException("Bad varint")
        }
    }

    private fun length(): Int = varint().toInt()

    fun span(): Pair<Int, Int> {
        val len = length()
        val start = pos
        pos += len
        return start to pos
    }

    fun bytes(): ByteArray {
        val (s, e) = span()
        return buf.copyOfRange(s, e)
    }

    fun string(): String {
        val (s, e) = span()
        return String(buf, s, e - s, Charsets.UTF_8)
    }

    fun subProto(): Proto {
        val (s, e) = span()
        return Proto(buf, s, e)
    }

    /** A packed repeated varint field (or a single unpacked value). */
    fun packed(): LongArray {
        if (wireType != 2) return longArrayOf(varint())
        val (s, e) = span()
        val sub = Proto(buf, s, e)
        var out = LongArray(16)
        var n = 0
        while (sub.pos < e) {
            if (n == out.size) out = out.copyOf(n * 2)
            out[n++] = sub.varint()
        }
        return out.copyOf(n)
    }

    fun skip() {
        when (wireType) {
            0 -> varint()
            1 -> pos += 8
            2 -> {
                val n = length() // read first: `pos += length()` would add to the old position
                pos += n
            }
            5 -> pos += 4
            else -> throw IOException("Unsupported wire type $wireType")
        }
    }
}
