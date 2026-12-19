package app.calm.maps.core.offline

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class VarintTest {
    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    @Test
    fun smallNumbersTakeOneByte() {
        assertContentEquals(bytes(0x00), Varint.encode(0))
        assertContentEquals(bytes(0x7f), Varint.encode(127))
    }

    @Test
    fun largerNumbersUseSevenBitsPerByteLowFirst() {
        // Protocol Buffers' worked example: 300 is AC 02.
        assertContentEquals(bytes(0xac, 0x02), Varint.encode(300))
        assertContentEquals(bytes(0x80, 0x01), Varint.encode(128))
    }

    @Test
    fun theLargestUnsignedValueRoundTrips() {
        val max = -1L // 2^64 - 1 as an unsigned value
        val encoded = Varint.encode(max)
        assertEquals(10, encoded.size)
        assertEquals(max, Varint.Reader(encoded).next())
    }

    @Test
    fun aReaderReadsValuesInOrder() {
        val reader = Varint.Reader(bytes(0xac, 0x02, 0x05, 0x80, 0x01))
        assertEquals(300, reader.next())
        assertEquals(5, reader.next())
        assertEquals(128, reader.next())
    }

    @Test
    fun aTruncatedVarintIsAnError() {
        assertFailsWith<MalformedArchive> { Varint.Reader(bytes(0xac)).next() }
    }
}
