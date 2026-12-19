package app.calm.maps.data.driving

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * What the phone knows about one published file.
 *
 * @property fetchedAtMs when the last good copy was downloaded (null: never).
 * @property checkedAtMs when the server last confirmed that copy is current (a download or a "not modified").
 * @property url the address the copy came from (Victoria's mobile list moves every month).
 * @property stale the last try failed or the file's format changed; the last good copy is still used.
 */
@Serializable
data class FeedRecord(
    val fetchedAtMs: Long? = null,
    val checkedAtMs: Long? = null,
    val etag: String? = null,
    val lastModified: String? = null,
    val url: String? = null,
    val stale: Boolean = false,
    val error: String? = null,
)

@Serializable
private data class StatusFile(val feeds: Map<String, FeedRecord> = emptyMap())

/**
 * The last good copy of each camera list, as downloaded, plus a small status file, in plain files under [dir]
 * (`filesDir/driving/`). Raw copies, not parsed Alerts: a fixed reader in an app update reads the same copy again.
 * Kept on the phone only (the app has backups off).
 */
class CameraListStore(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val statusFile get() = File(dir, "camera-lists.json")
    private fun copyFile(feedId: String) = File(dir, "lists/$feedId.bin")

    @Synchronized
    fun records(): Map<String, FeedRecord> =
        runCatching { json.decodeFromString<StatusFile>(statusFile.readText()).feeds }.getOrDefault(emptyMap())

    @Synchronized
    fun saveRecord(feedId: String, record: FeedRecord) {
        writeAtomically(statusFile, json.encodeToString(StatusFile(records() + (feedId to record))).toByteArray())
    }

    fun readCopy(feedId: String): ByteArray? = copyFile(feedId).takeIf { it.isFile }?.readBytes()

    fun writeCopy(feedId: String, bytes: ByteArray) = writeAtomically(copyFile(feedId), bytes)

    /** Forgets a file the phone no longer needs (an old year of camera use): its copy and its status. */
    @Synchronized
    fun remove(feedId: String) {
        copyFile(feedId).delete()
        val records = records()
        if (feedId in records) writeAtomically(statusFile, json.encodeToString(StatusFile(records - feedId)).toByteArray())
    }

    /** Write then rename, so a crash mid-write never leaves half a list where the last good copy was. */
    private fun writeAtomically(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.delete()
            check(tmp.renameTo(target)) { "Couldn't save ${target.name}" }
        }
    }
}
