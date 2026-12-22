package app.calm.maps.data.offline

/**
 * What a download run ([CityDownloadRun], the home state's addresses) needs from the job running it
 * ([DownloadJobService]): whether to stop, somewhere to show progress, and somewhere to say how much it will fetch.
 */
interface TransferHost {
    /** True once the job has been stopped (constraints lost, time up, replaced, cancelled): stop at the next check. */
    val isStopped: Boolean

    /** The job's notification: [title] and [text], and a bar of [done] out of [total] (indeterminate when 0). */
    fun progress(title: String, text: String, done: Long, total: Long)

    /** How many bytes are still to download, once known, so JobScheduler can judge the network. */
    fun expectBytes(download: Long) {}

    /** How a run ended. */
    enum class Result {
        /** Finished, or nothing left to do. */
        DONE,

        /** Stopped or cut off: run again later, carrying on from the checkpoints. */
        RETRY,

        /** Failed for good; the row says why and offers Try again. */
        FAILED,
    }
}
