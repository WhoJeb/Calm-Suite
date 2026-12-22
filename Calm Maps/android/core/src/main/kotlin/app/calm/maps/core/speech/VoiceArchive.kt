package app.calm.maps.core.speech

import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

/** Unpacking a downloaded, already-checked voice archive (`.tar.bz2`, ADR 0010 decision 4). */
object VoiceArchive {

    /**
     * Whether to keep an entry. espeak-ng loads only the dictionary of the language it speaks, so the other ~100
     * languages' `*_dict` files (17 MB of a voice's 18 MB of espeak data) are left out.
     */
    fun keep(entryName: String): Boolean {
        val name = entryName.substringAfterLast('/')
        val inEspeakRoot = entryName.substringBeforeLast('/', "").endsWith("espeak-ng-data")
        return !(inEspeakRoot && name.endsWith("_dict") && name != "en_dict")
    }

    /**
     * Unpacks [archive] into [scratch] and returns [VoicePack.folder] inside it. Entries that would land outside
     * [scratch] (`..`, absolute paths) and links are refused; so is an archive without the voice's model.
     */
    fun unpack(archive: InputStream, scratch: File, pack: VoicePack): File {
        scratch.mkdirs()
        val base = scratch.canonicalPath + File.separator
        TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(archive))).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                val target = File(scratch, entry.name)
                if (!(target.canonicalPath + if (entry.isDirectory) File.separator else "").startsWith(base)) {
                    throw IOException("Entry outside the voice folder: ${entry.name}")
                }
                when {
                    entry.isDirectory -> target.mkdirs()
                    entry.isSymbolicLink || entry.isLink -> throw IOException("Link in the voice archive: ${entry.name}")
                    !keep(entry.name) -> continue
                    else -> {
                        target.parentFile?.mkdirs()
                        target.outputStream().use { tar.copyTo(it) }
                    }
                }
            }
        }
        val dir = File(scratch, pack.folder)
        if (!File(dir, pack.model).isFile) throw IOException("No ${pack.folder}/${pack.model} in the archive")
        return dir
    }
}
