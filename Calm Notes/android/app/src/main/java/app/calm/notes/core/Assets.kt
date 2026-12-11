package app.calm.notes.core

import java.io.File
import java.security.MessageDigest

/**
 * The phone's copy of asset files (images, attachments), named by their SHA-256
 * (spec §9 assets). It is two things at once:
 *
 * - the **upload queue's source**: a picture added on the phone is written here
 *   first; the sync round uploads it (PUT) before pushing the block that shows it;
 * - the **offline cache**: a picture another device added is fetched once
 *   (GET) when a page shows it, then read from here, so pages look the same
 *   with no connection.
 *
 * Files are sharded by the first two hex characters, like the server's store,
 * so no folder grows to thousands of entries.
 */
class AssetCache(private val root: File) {
    fun file(sha: String): File = File(File(root, sha.take(2)), sha)

    fun has(sha: String) = isSha256(sha) && file(sha).isFile

    fun read(sha: String): ByteArray? = if (has(sha)) file(sha).readBytes() else null

    /** Store bytes under their own hash; returns the hash. */
    fun put(bytes: ByteArray): String {
        val sha = sha256(bytes)
        write(sha, bytes)
        return sha
    }

    /** Store bytes that should hash to `sha` (from the server); refuses corrupt data. */
    fun writeChecked(sha: String, bytes: ByteArray) {
        require(sha256(bytes) == sha) { "asset $sha: the bytes don't match their hash" }
        write(sha, bytes)
    }

    private fun write(sha: String, bytes: ByteArray) {
        val f = file(sha)
        if (f.isFile) return
        f.parentFile?.mkdirs()
        // Write to a temp name first, so a crash never leaves a half file under the real name.
        val tmp = File(f.parentFile, "$sha.tmp")
        tmp.writeBytes(bytes)
        tmp.renameTo(f)
    }

    companion object {
        fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        fun isSha256(s: String) = s.length == 64 && s.all { it in '0'..'9' || it in 'a'..'f' }
    }
}
