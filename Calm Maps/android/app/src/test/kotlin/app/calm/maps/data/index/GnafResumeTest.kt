package app.calm.maps.data.index

import app.calm.maps.data.index.gnaf.ByteRanges
import app.calm.maps.data.index.gnaf.FileRanges
import app.calm.maps.data.index.gnaf.GnafIndexBuilder
import app.calm.maps.data.index.gnaf.RangedZip
import app.calm.maps.data.index.gnaf.ZipWalk
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files

/**
 * A G-NAF build that is stopped part-way (Wi-Fi lost, the job stopped, the app killed) carries on from its staging
 * file: the state's files already staged aren't read again, a file cut off mid-way is staged again from its start, and
 * the result is the same file an uninterrupted build makes. A build for another release starts over.
 */
class GnafResumeTest {
    private val dir = Files.createTempDirectory("gnaf-resume").toFile()
    private val sample = File(dir, "sample.zip").also { f ->
        GnafResumeTest::class.java.getResourceAsStream("/index/gnaf-vic-sample.zip")!!.use { input -> f.outputStream().use { input.copyTo(it) } }
    }
    private val zip = RangedZip(FileRanges(sample))
    private val meta = mapOf("gnaf_release" to "2026-11", "gnaf_url" to "https://example.invalid/nov26.zip")
    private val expected = zip.entries.sumOf { it.size }

    private fun stateFile(name: String) = name.substringAfterLast('/').startsWith("VIC_")

    /** Builds into [out] with [work] as its working folder; [use] sees each entry on its way to the builder. */
    private fun build(out: File, work: File, meta: Map<String, String> = this.meta, use: (String, InputStream) -> InputStream = { _, s -> s }) =
        GnafIndexBuilder("VIC", JdbcSql, work).build(out, meta, expected, {}) { wanted, take ->
            ZipWalk.ranged(zip, wanted) { name, size, stream -> take(name, size, use(name, stream)) }
        }

    private fun rows(f: File) = JdbcSql.read(f).use { db ->
        db.list("SELECT a.source_id, a.unit, a.number_first, a.lat, s.name, l.name FROM address a JOIN street s ON s.id = a.street_id " +
            "JOIN locality l ON l.id = s.locality_id ORDER BY a.source_id") { r -> (0..5).joinToString(" ") { r.string(it).orEmpty() } }
    }

    /** Lets [bytes] of the stream through, then drops the connection. */
    private class CutOff(input: InputStream, private var bytes: Int) : FilterInputStream(input) {
        override fun read(): Int = if (bytes-- <= 0) throw IOException("Connection dropped") else super.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (bytes <= 0) throw IOException("Connection dropped")
            return super.read(b, off, minOf(len, bytes)).also { if (it > 0) bytes -= it }
        }
    }

    @Test
    fun `a build cut off mid-file carries on from the files already staged and builds the same file`() {
        val whole = File(dir, "whole.sqlite").also { build(it, File(dir, "work-whole")) }

        val work = File(dir, "work")
        val out = File(dir, "gnaf.sqlite")
        val firstRun = mutableListOf<String>()
        var stateFiles = 0
        try {
            build(out, work) { name, stream ->
                firstRun += name
                if (stateFile(name) && ++stateFiles == 3) CutOff(stream, 300) else stream
            }
            fail("The first run should have been cut off")
        } catch (_: IOException) {
        }
        assertFalse(out.exists())
        val stagedBefore = firstRun.filter(::stateFile).dropLast(1)
        assertEquals(2, stagedBefore.size)

        val secondRun = mutableListOf<String>()
        build(out, work) { name, stream -> secondRun += name; stream }

        assertTrue("staged files read again: $secondRun", secondRun.none { it in stagedBefore })
        assertTrue("the cut-off file is read again", firstRun.filter(::stateFile).last() in secondRun)
        assertEquals(rows(whole), rows(out))
        assertEquals(177, rows(out).size)
        assertTrue("the staging is gone once built", work.listFiles().orEmpty().none { it.name.startsWith("gnaf-staging") })
    }

    @Test
    fun `a build for another release starts over`() {
        val work = File(dir, "work")
        val out = File(dir, "gnaf.sqlite")
        var stateFiles = 0
        try {
            build(out, work) { name, stream -> if (stateFile(name) && ++stateFiles == 3) CutOff(stream, 0) else stream }
            fail("The first run should have been cut off")
        } catch (_: IOException) {
        }
        val secondRun = mutableListOf<String>()
        build(out, work, meta + ("gnaf_url" to "https://example.invalid/feb27.zip")) { name, stream -> secondRun += name; stream }
        assertEquals(zip.entries.count { GnafIndexBuilder("VIC", JdbcSql, work).wants(it.name) && !it.name.endsWith("/") }, secondRun.size)
        assertEquals(177, rows(out).size)
    }

    /** The zip's bytes, whose reads can be cut off after [dropAfter] bytes, as a dropped connection would. */
    private class Dropping(private val file: FileRanges) : ByteRanges {
        var dropAfter: Long? = null
        override val length: Long get() = file.length
        override fun open(from: Long, toExclusive: Long): InputStream {
            val limit = dropAfter ?: return file.open(from, toExclusive)
            return CutOff(file.open(from, toExclusive), limit.toInt())
        }
    }

    @Test
    fun `an entry saved to disk part-way is finished from where it stopped and reads the same`() {
        val bytes = Dropping(FileRanges(sample))
        val zip = RangedZip(bytes)
        val entry = zip.entries.filter(::stateEntry).maxBy { it.compressedSize }
        val saved = File(dir, "entry.z")
        bytes.dropAfter = entry.compressedSize * 4 / 10
        try {
            zip.save(entry, saved)
            fail("The connection should have dropped")
        } catch (_: IOException) {
        }
        val kept = saved.length()
        assertTrue("kept $kept", kept in 1 until entry.compressedSize)

        bytes.dropAfter = null
        assertTrue(zip.save(entry, saved))
        assertEquals(entry.compressedSize, saved.length())
        assertArrayEquals(zip.open(entry).use { it.readBytes() }, zip.openSaved(entry, saved).use { it.readBytes() })
    }

    private fun stateEntry(e: app.calm.maps.data.index.gnaf.ZipEntryInfo) = stateFile(e.name) && !e.name.endsWith("/")
}
