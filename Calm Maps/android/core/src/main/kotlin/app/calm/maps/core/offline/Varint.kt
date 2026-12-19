package app.calm.maps.core.offline

import java.io.ByteArrayOutputStream

/** A PMTiles file (or part of one) that doesn't follow the v3 spec. */
class MalformedArchive(message: String) : Exception(message)

/**
 * Unsigned LEB128 varints, as PMTiles v3 directories use them (the same as Protocol Buffers'): seven bits per byte,
 * lowest first, the top bit set on every byte but the last. Values are unsigned 64-bit, held in a [Long].
 */
object Varint {
    fun encode(value: Long): ByteArray = ByteArrayOutputStream(10).also { write(it, value) }.toByteArray()

    fun write(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while (v and 0x7fL.inv() != 0L) {
            out.write(((v and 0x7f) or 0x80).toInt())
            v = v ushr 7
        }
        out.write(v.toInt())
    }

    /** Reads varints one after another from [bytes]. */
    class Reader(private val bytes: ByteArray, private var position: Int = 0) {
        /** The next [count] raw bytes, for formats that mix varints with byte strings. */
        fun take(count: Int): ByteArray {
            if (count < 0 || position + count > bytes.size) throw MalformedArchive("$count bytes run past the end of the buffer")
            return bytes.copyOfRange(position, position + count).also { position += count }
        }

        fun next(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                if (position >= bytes.size) throw MalformedArchive("Varint runs past the end of the buffer")
                if (shift > 63) throw MalformedArchive("Varint longer than 10 bytes")
                val b = bytes[position++].toInt() and 0xff
                result = result or ((b and 0x7f).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
            }
        }
    }
}
