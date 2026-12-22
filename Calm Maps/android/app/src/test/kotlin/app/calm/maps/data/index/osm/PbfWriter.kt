package app.calm.maps.data.index.osm

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.OutputStream
import java.util.zip.Deflater
import kotlin.math.roundToLong

/**
 * Writes a small `.osm.pbf` (one header blob, one data blob: dense nodes, then ways), the way Osmosis and osmium do.
 * Test-only: it cuts the real sample in `test/resources/index/` out of a city extract, and makes tiny files for
 * reader tests.
 */
object PbfWriter {
    fun write(out: OutputStream, nodes: List<OsmNode>, ways: List<OsmWay>, timestamp: Long? = null) {
        val data = DataOutputStream(out)
        val header = Msg().apply {
            string(4, "OsmSchema-V0.6")
            string(4, "DenseNodes")
            string(16, "CalmMaps test PbfWriter")
            timestamp?.let { varint(32, it) }
        }
        blob(data, "OSMHeader", header.bytes())

        val strings = LinkedHashMap<String, Int>().apply { put("", 0) }
        fun s(x: String) = strings.getOrPut(x) { strings.size }

        val dense = Msg()
        val sortedNodes = nodes.sortedBy { it.id }
        val ids = LongArray(sortedNodes.size)
        val lats = LongArray(sortedNodes.size)
        val lons = LongArray(sortedNodes.size)
        val kv = ArrayList<Long>()
        var pid = 0L
        var plat = 0L
        var plon = 0L
        sortedNodes.forEachIndexed { i, n ->
            val lat = (n.lat * 1e7).roundToLong()
            val lon = (n.lon * 1e7).roundToLong()
            ids[i] = zigzag(n.id - pid); pid = n.id
            lats[i] = zigzag(lat - plat); plat = lat
            lons[i] = zigzag(lon - plon); plon = lon
            n.tags.forEach { (k, v) -> kv += s(k).toLong(); kv += s(v).toLong() }
            kv += 0L
        }
        dense.packed(1, ids)
        dense.packed(8, lats)
        dense.packed(9, lons)
        if (kv.any { it != 0L }) dense.packed(10, kv.toLongArray())

        val nodeGroup = Msg().apply { message(2, dense) }
        val wayGroup = Msg()
        for (w in ways.sortedBy { it.id }) {
            val m = Msg()
            m.varint(1, w.id)
            m.packed(2, w.tags.keys.map { s(it).toLong() }.toLongArray())
            m.packed(3, w.tags.values.map { s(it).toLong() }.toLongArray())
            var prev = 0L
            m.packed(8, LongArray(w.refs.size) { i -> zigzag(w.refs[i] - prev).also { prev = w.refs[i] } })
            wayGroup.message(3, m)
        }

        val table = Msg()
        for (str in strings.keys) table.bytes(1, str.toByteArray(Charsets.UTF_8))
        val block = Msg().apply {
            message(1, table)
            message(2, nodeGroup)
            if (ways.isNotEmpty()) message(2, wayGroup)
            varint(17, 100)
        }
        blob(data, "OSMData", block.bytes())
        data.flush()
    }

    private fun blob(out: DataOutputStream, type: String, raw: ByteArray) {
        val deflater = Deflater()
        deflater.setInput(raw)
        deflater.finish()
        val z = ByteArrayOutputStream()
        val buf = ByteArray(1 shl 16)
        while (!deflater.finished()) z.write(buf, 0, deflater.deflate(buf))
        deflater.end()
        val blob = Msg().apply {
            varint(2, raw.size.toLong())
            bytes(3, z.toByteArray())
        }.bytes()
        val header = Msg().apply {
            string(1, type)
            varint(3, blob.size.toLong())
        }.bytes()
        out.writeInt(header.size)
        out.write(header)
        out.write(blob)
    }

    private fun zigzag(v: Long) = (v shl 1) xor (v shr 63)

    private class Msg {
        private val out = ByteArrayOutputStream()

        fun bytes(): ByteArray = out.toByteArray()

        private fun raw(v: Long) {
            var x = v
            while (x and 0x7FL.inv() != 0L) {
                out.write(((x and 0x7F) or 0x80).toInt())
                x = x ushr 7
            }
            out.write(x.toInt())
        }

        fun varint(field: Int, v: Long) {
            raw((field shl 3).toLong())
            raw(v)
        }

        fun bytes(field: Int, b: ByteArray) {
            raw(((field shl 3) or 2).toLong())
            raw(b.size.toLong())
            out.write(b)
        }

        fun string(field: Int, s: String) = bytes(field, s.toByteArray(Charsets.UTF_8))

        fun message(field: Int, m: Msg) = bytes(field, m.bytes())

        fun packed(field: Int, values: LongArray) {
            val inner = Msg()
            values.forEach { inner.raw(it) }
            bytes(field, inner.bytes())
        }
    }
}
