package app.calm.maps.core.offline

import app.calm.maps.core.geo.LatLng
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToLong

/** PMTiles v3 tile types (header byte 99). Protomaps' basemap is [MVT]. */
enum class TileType(val code: Int) {
    UNKNOWN(0), MVT(1), PNG(2), JPEG(3), WEBP(4), AVIF(5);

    companion object {
        fun of(code: Int): TileType = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

/**
 * The fixed 127-byte header at the start of every PMTiles v3 archive: where the root directory, metadata, leaf
 * directories and tile data are, how many tiles there are, and the archive's zooms, bounds and centre.
 * Offsets and lengths are in bytes from the start of the file.
 */
data class Header(
    val rootOffset: Long,
    val rootLength: Long,
    val metadataOffset: Long,
    val metadataLength: Long,
    val leafOffset: Long,
    val leafLength: Long,
    val tileDataOffset: Long,
    val tileDataLength: Long,
    val addressedTiles: Long,
    val tileEntries: Long,
    val tileContents: Long,
    val clustered: Boolean,
    val internalCompression: Compression,
    val tileCompression: Compression,
    val tileType: TileType,
    val minZoom: Int,
    val maxZoom: Int,
    val bounds: Bbox,
    val centerZoom: Int,
    val center: LatLng,
) {
    fun encode(): ByteArray {
        val b = ByteBuffer.allocate(LENGTH).order(ByteOrder.LITTLE_ENDIAN)
        b.put(MAGIC).put(3)
        for (v in listOf(rootOffset, rootLength, metadataOffset, metadataLength, leafOffset, leafLength,
            tileDataOffset, tileDataLength, addressedTiles, tileEntries, tileContents)) b.putLong(v)
        b.put(if (clustered) 1 else 0)
        b.put(internalCompression.code.toByte()).put(tileCompression.code.toByte()).put(tileType.code.toByte())
        b.put(minZoom.toByte()).put(maxZoom.toByte())
        b.putInt(e7(bounds.west)).putInt(e7(bounds.south)).putInt(e7(bounds.east)).putInt(e7(bounds.north))
        b.put(centerZoom.toByte()).putInt(e7(center.lng)).putInt(e7(center.lat))
        return b.array()
    }

    companion object {
        const val LENGTH = 127

        /** The spec's promise: header and root directory are within the first 16 KiB, so one request reads both. */
        const val FIRST_FETCH = 16_384

        private val MAGIC = "PMTiles".toByteArray(Charsets.US_ASCII)

        fun decode(bytes: ByteArray): Header {
            if (bytes.size < LENGTH) throw MalformedArchive("Header is ${bytes.size} bytes, not $LENGTH")
            if (!bytes.copyOfRange(0, 7).contentEquals(MAGIC)) throw MalformedArchive("Not a PMTiles archive")
            if (bytes[7].toInt() != 3) throw MalformedArchive("PMTiles version ${bytes[7]}, not 3")
            val b = ByteBuffer.wrap(bytes, 0, LENGTH).order(ByteOrder.LITTLE_ENDIAN)
            b.position(8)
            val longs = LongArray(11) { b.long }
            val clustered = b.get().toInt() == 1
            val internal = Compression.of(b.get().toInt())
            val tile = Compression.of(b.get().toInt())
            val type = TileType.of(b.get().toInt())
            val minZoom = b.get().toInt() and 0xff
            val maxZoom = b.get().toInt() and 0xff
            val w = deg(b.int); val s = deg(b.int); val e = deg(b.int); val n = deg(b.int)
            val centerZoom = b.get().toInt() and 0xff
            val cLng = deg(b.int); val cLat = deg(b.int)
            val bounds = try {
                Bbox(w, s, e, n)
            } catch (x: IllegalArgumentException) {
                throw MalformedArchive("Bad bounds: ${x.message}")
            }
            val center = LatLng.orNull(cLat, cLng) ?: throw MalformedArchive("Bad centre $cLat,$cLng")
            return Header(
                longs[0], longs[1], longs[2], longs[3], longs[4], longs[5], longs[6], longs[7], longs[8], longs[9], longs[10],
                clustered, internal, tile, type, minZoom, maxZoom, bounds, centerZoom, center,
            )
        }

        private fun e7(degrees: Double): Int = (degrees * 10_000_000).roundToLong().toInt()
        private fun deg(e7: Int): Double = e7 / 10_000_000.0
    }
}
