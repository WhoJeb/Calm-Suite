package app.calm.maps.core.offline

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Writes the map file an [ExtractPlan] describes into [output], resumably (ADR 0005 decision 2: a download that
 * stops picks up where it was). After each request the file is synced and [progressFile] records how many requests
 * are done and how long the file is; a later run cuts the file back to that length and carries on from there.
 * The tile data comes in the plan's order, so the file is always the plan's prefix plus the first N requests' pieces.
 */
class ExtractRun(private val plan: ExtractPlan, private val output: File, private val progressFile: File) {
    private data class Progress(val nextFetch: Int, val length: Long)

    /**
     * Fetches what's left. Returns true when the file is complete, false if [isStopped] said to stop first.
     * Throws [IOException] when the source can't be read (the caller retries later), and [SourceChanged] when the
     * source isn't the archive the plan was made from (the caller must plan again and start over).
     */
    fun run(
        source: RangeSource,
        isStopped: () -> Boolean = { false },
        onProgress: (bytesDone: Long, bytesTotal: Long) -> Unit = { _, _ -> },
    ): Boolean {
        if (!source.read(0, Header.LENGTH.toLong()).contentEquals(plan.sourceHeader)) throw SourceChanged()
        var progress = readProgress()?.takeIf { output.exists() && output.length() >= it.length }
        if (progress == null) {
            output.parentFile?.mkdirs()
            output.writeBytes(plan.prefix)
            progress = Progress(0, plan.prefix.size.toLong())
            saveProgress(progress)
        }
        RandomAccessFile(output, "rw").use { file ->
            file.setLength(progress.length)
            file.seek(progress.length)
            onProgress(progress.length, plan.totalBytes)
            for (i in progress.nextFetch until plan.fetches.size) {
                if (isStopped()) return false
                val fetch = plan.fetches[i]
                val bytes = source.read(fetch.span.offset, fetch.span.length)
                if (bytes.size.toLong() != fetch.span.length) {
                    throw IOException("Got ${bytes.size} of ${fetch.span.length} bytes from the map build")
                }
                for (piece in fetch.pieces) file.write(bytes, (piece.offset - fetch.span.offset).toInt(), piece.length.toInt())
                file.fd.sync()
                saveProgress(Progress(i + 1, file.length()))
                onProgress(file.length(), plan.totalBytes)
            }
            check(file.length() == plan.totalBytes) { "Map file is ${file.length()} bytes, planned ${plan.totalBytes}" }
        }
        return true
    }

    private fun readProgress(): Progress? = runCatching {
        val (next, length) = progressFile.readText().trim().split(' ').map(String::toLong)
        Progress(next.toInt(), length)
    }.getOrNull()

    /** Written beside and renamed over, so a kill mid-write leaves the old record. */
    private fun saveProgress(p: Progress) {
        val tmp = File(progressFile.path + ".tmp")
        tmp.writeText("${p.nextFetch} ${p.length}")
        if (!tmp.renameTo(progressFile)) {
            progressFile.delete()
            if (!tmp.renameTo(progressFile)) throw IOException("Can't save download progress")
        }
    }
}
