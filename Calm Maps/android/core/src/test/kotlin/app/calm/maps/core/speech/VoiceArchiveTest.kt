package app.calm.maps.core.speech

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Unpacking a downloaded voice (ADR 0010 decision 4). */
class VoiceArchiveTest {
    private val pack = VoicePack(
        id = "test", name = "Test", description = "", url = "https://example.invalid/vits-test.tar.bz2",
        bytes = 1, sha256 = "00".repeat(32), folder = "vits-test", model = "test.onnx", credit = "",
    )
    private val scratch: File = Files.createTempDirectory("voice-archive").toFile()

    @AfterTest
    fun cleanUp() {
        scratch.deleteRecursively()
    }

    /** A `.tar.bz2` holding [files] (name to text) and the directories named in [dirs]. */
    private fun archive(files: Map<String, String>, dirs: List<String> = emptyList()): ByteArray {
        val bytes = ByteArrayOutputStream()
        TarArchiveOutputStream(BZip2CompressorOutputStream(bytes)).use { tar ->
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            dirs.forEach { tar.putArchiveEntry(TarArchiveEntry("$it/")); tar.closeArchiveEntry() }
            files.forEach { (name, text) ->
                val data = text.toByteArray()
                tar.putArchiveEntry(TarArchiveEntry(name).apply { size = data.size.toLong() })
                tar.write(data)
                tar.closeArchiveEntry()
            }
        }
        return bytes.toByteArray()
    }

    private val voiceFiles = mapOf(
        "vits-test/test.onnx" to "model",
        "vits-test/tokens.txt" to "tokens",
        "vits-test/MODEL_CARD" to "card",
        "vits-test/espeak-ng-data/en_dict" to "english",
        "vits-test/espeak-ng-data/de_dict" to "german",
        "vits-test/espeak-ng-data/yue_dict" to "cantonese",
        "vits-test/espeak-ng-data/phondata" to "phonemes",
        "vits-test/espeak-ng-data/lang/gmw/en-GB-x-rp" to "rp",
        "vits-test/espeak-ng-data/voices/!v/f1" to "variant",
    )

    @Test
    fun `other languages' dictionaries are left out, everything else is kept`() {
        assertTrue(VoiceArchive.keep("vits-test/espeak-ng-data/en_dict"))
        assertFalse(VoiceArchive.keep("vits-test/espeak-ng-data/de_dict"))
        assertTrue(VoiceArchive.keep("vits-test/espeak-ng-data/phondata"))
        assertTrue(VoiceArchive.keep("vits-test/espeak-ng-data/lang/gmw/en-GB-x-rp"))
        assertTrue(VoiceArchive.keep("vits-test/test.onnx"))
    }

    @Test
    fun `unpacks the voice's folder and returns it`() {
        val dir = VoiceArchive.unpack(ByteArrayInputStream(archive(voiceFiles, dirs = listOf("vits-test"))), scratch, pack)
        assertEquals(File(scratch, "vits-test").canonicalFile, dir.canonicalFile)
        assertEquals("model", File(dir, "test.onnx").readText())
        assertEquals("english", File(dir, "espeak-ng-data/en_dict").readText())
        assertEquals("rp", File(dir, "espeak-ng-data/lang/gmw/en-GB-x-rp").readText())
        assertEquals("variant", File(dir, "espeak-ng-data/voices/!v/f1").readText())
        assertFalse(File(dir, "espeak-ng-data/de_dict").exists())
        assertFalse(File(dir, "espeak-ng-data/yue_dict").exists())
    }

    @Test
    fun `an entry that would land outside the folder is refused`() {
        val evil = archive(voiceFiles + ("vits-test/../../evil.txt" to "boo"))
        assertFailsWith<IOException> { VoiceArchive.unpack(ByteArrayInputStream(evil), scratch, pack) }
        assertFalse(File(scratch.parentFile, "evil.txt").exists())
    }

    @Test
    fun `an archive without the voice's model is refused`() {
        val wrong = archive(mapOf("vits-other/other.onnx" to "x"))
        assertFailsWith<IOException> { VoiceArchive.unpack(ByteArrayInputStream(wrong), scratch, pack) }
    }

    @Test
    fun `a file that isn't bzip2 is refused`() {
        assertFailsWith<IOException> { VoiceArchive.unpack(ByteArrayInputStream("not an archive".toByteArray()), scratch, pack) }
    }
}
