package app.calm.maps.core.offline

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DirectoryTest {
    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    private val entries = listOf(
        Entry(tileId = 0, offset = 0, length = 100, runLength = 1),
        Entry(tileId = 1, offset = 100, length = 50, runLength = 1),
        Entry(tileId = 5, offset = 10, length = 20, runLength = 3),
    )

    @Test
    fun encodesColumnsOfVarintsAsTheSpecLaysThemOut() {
        // Count; ID deltas (0, 1, 4); run lengths; lengths; offsets as offset+1, or 0 for "straight after the last".
        val expected = bytes(0x03, 0x00, 0x01, 0x04, 0x01, 0x01, 0x03, 0x64, 0x32, 0x14, 0x01, 0x00, 0x0b)
        assertContentEquals(expected, Directory.encode(entries, Compression.NONE))
    }

    @Test
    fun decodesWhatItEncodes() {
        assertEquals(entries, Directory.decode(Directory.encode(entries, Compression.NONE), Compression.NONE))
        assertEquals(entries, Directory.decode(Directory.encode(entries, Compression.GZIP), Compression.GZIP))
    }

    @Test
    fun aRunLengthOfZeroIsALeafDirectory() {
        val leaf = Entry(tileId = 4096, offset = 0, length = 900, runLength = 0)
        val decoded = Directory.decode(Directory.encode(listOf(leaf), Compression.GZIP), Compression.GZIP).single()
        assertTrue(decoded.isLeaf)
    }

    @Test
    fun gzipIsSmallerForALongDirectory() {
        val long = (0 until 2000).map { Entry(it.toLong(), it * 300L, 300, 1) }
        assertTrue(Directory.encode(long, Compression.GZIP).size < Directory.encode(long, Compression.NONE).size / 4)
    }

    @Test
    fun compressionThePhoneCantReadIsAnError() {
        assertFailsWith<MalformedArchive> { Directory.encode(entries, Compression.BROTLI) }
    }
}
