package app.calm.maps.core.offline

import app.calm.maps.core.geo.LatLng
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class HeaderTest {
    private val header = Header(
        rootOffset = 127, rootLength = 300, metadataOffset = 427, metadataLength = 50,
        leafOffset = 477, leafLength = 1000, tileDataOffset = 1477, tileDataLength = 123_456_789_012,
        addressedTiles = 20_000, tileEntries = 15_000, tileContents = 14_000, clustered = true,
        internalCompression = Compression.GZIP, tileCompression = Compression.GZIP, tileType = TileType.MVT,
        minZoom = 0, maxZoom = 15,
        bounds = Bbox(west = 144.5, south = -38.2, east = 145.5, north = -37.5),
        centerZoom = 12, center = LatLng(-37.8136, 144.9631),
    )

    @Test
    fun isTheSpecs127ByteLayout() {
        val bytes = header.encode()
        assertEquals(127, bytes.size)
        assertEquals("PMTiles", String(bytes, 0, 7, Charsets.US_ASCII))
        assertEquals(3, bytes[7].toInt())
        val le = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(127L, le.getLong(8))
        assertEquals(123_456_789_012L, le.getLong(64))
        assertEquals(1, bytes[96].toInt()) // clustered
        assertEquals(2, bytes[97].toInt()) // gzip directories
        assertEquals(1, bytes[99].toInt()) // MVT
        assertEquals(15, bytes[101].toInt())
        assertEquals(1_445_000_000, le.getInt(102)) // west, in units of 1e-7 degrees
        assertEquals(-382_000_000, le.getInt(106)) // south
        assertEquals(12, bytes[118].toInt())
    }

    @Test
    fun decodesWhatItEncodes() {
        assertEquals(header, Header.decode(header.encode()))
    }

    @Test
    fun refusesSomethingThatIsntPmTilesThree() {
        assertFailsWith<MalformedArchive> { Header.decode(ByteArray(127)) }
        val v2 = header.encode().also { it[7] = 2 }
        assertFailsWith<MalformedArchive> { Header.decode(v2) }
        assertFailsWith<MalformedArchive> { Header.decode(header.encode().copyOf(100)) }
    }
}
