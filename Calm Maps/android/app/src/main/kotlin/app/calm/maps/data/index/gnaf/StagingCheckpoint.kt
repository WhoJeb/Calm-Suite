package app.calm.maps.data.index.gnaf

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * How far a G-NAF build's staging has got ([GnafIndexBuilder.build]), kept beside the staging file so a stopped build
 * carries on: which of the state's files are staged, which one was being staged when it stopped, the bytes read so
 * far (for progress), and the id prefixes seen, since staged rows are keyed by them.
 */
@Serializable
internal data class StagingCheckpoint(
    /** The release, state and box this staging is for; another build starts over. */
    val key: String,
    val staged: Set<String> = emptySet(),
    val current: String? = null,
    val stagedBytes: Long = 0,
    val prefixes: Map<String, Int> = emptyMap(),
) {
    class Store(private val file: File) {
        fun load(): StagingCheckpoint? = runCatching { json.decodeFromString(serializer(), file.readText()) }.getOrNull()

        /** Written to a temporary file and renamed, so a stop mid-write leaves the last checkpoint whole. */
        fun save(checkpoint: StagingCheckpoint) {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(json.encodeToString(serializer(), checkpoint))
            if (!tmp.renameTo(file)) error("Can't save the G-NAF checkpoint")
        }

        fun delete() {
            file.delete()
            File(file.path + ".tmp").delete()
        }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
