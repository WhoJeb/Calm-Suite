package app.calm.maps.data.offline

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import app.calm.maps.MainActivity
import app.calm.maps.data.index.HomeAddressesRun
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Runs the downloads the user starts (ADR 0005 amendment of 2026-12-19): a city download ([CityDownloadRun]) or the
 * home state's addresses ([HomeAddressesRun]), as [DownloadJobs] scheduled them, usually as user-initiated data
 * transfer jobs.
 *
 * A user-initiated job must show its notification within a few seconds of starting ([setNotification], done first
 * thing); Android lists it in the Task Manager, guarantees it about 6 hours and lets it run up to 12, with no 10-minute
 * limit and no foreground service. A plain job (scheduled while the app was in the background) gets the same
 * notification but is stopped after about 10 minutes; it then runs again and carries on from its checkpoints.
 *
 * [onStopJob] (constraint lost, time up, replaced, cancelled) flags the run to stop at its next check and asks for
 * the job to run again. If the user stops it from the Task Manager, Android ends the process without calling
 * [onStopJob] and drops the job; the downloads screen then shows it stopped ([JobReconcile]).
 */
class DownloadJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val running = ConcurrentHashMap<Int, Running>()

    private inner class Running(val params: JobParameters) : TransferHost {
        @Volatile var stopped = false
        var job: Job? = null
        private val kind = params.extras.getString(KEY_KIND)
        private var lastText: String? = null
        private var lastShownAt = 0L

        override val isStopped: Boolean get() = stopped

        override fun progress(title: String, text: String, done: Long, total: Long) {
            val now = SystemClock.elapsedRealtime()
            // Once a second at most, and only when it says something new.
            val line = "$title|$text|${if (total > 0) done * 100 / total else -1}"
            if (line == lastText || (now - lastShownAt < 1_000 && lastText != null && total > 0 && done < total)) return
            lastText = line
            lastShownAt = now
            show(title, text, done, total)
        }

        override fun expectBytes(download: Long) {
            runCatching { updateEstimatedNetworkBytes(params, download.coerceAtLeast(0), 0) }
        }

        fun show(title: String, text: String, done: Long, total: Long) {
            runCatching {
                setNotification(params, notificationId(params.jobId), notification(kind, title, text, done, total), JOB_END_NOTIFICATION_POLICY_REMOVE)
            }.onFailure { Log.w(TAG, "No notification for job ${params.jobId}: ${it.message}") }
        }
    }

    override fun onStartJob(params: JobParameters): Boolean {
        val kind = params.extras.getString(KEY_KIND)
        Log.i(TAG, "Job ${params.jobId} ($kind) starts; user-initiated: ${params.isUserInitiatedJob}")
        val run = Running(params)
        run.show(titleFor(kind), "Starting", 0, 0)
        running[params.jobId] = run
        run.job = scope.launch {
            // A job scheduled again while its last run is still winding down waits for it: never two runs on one folder.
            val result = locks.getOrPut(params.jobId) { Mutex() }.withLock {
                if (run.stopped) return@withLock TransferHost.Result.RETRY
                runCatching {
                    when (kind) {
                        KIND_CITY -> CityDownloadRun(applicationContext, run).run(
                            params.extras.getString(KEY_CITY) ?: return@runCatching TransferHost.Result.FAILED,
                            params.extras.getLong(KEY_REQUESTED_AT),
                        )
                        KIND_HOME_ADDRESSES -> HomeAddressesRun(applicationContext, run).run()
                        else -> TransferHost.Result.FAILED
                    }
                }.getOrElse { e ->
                    Log.w(TAG, "Job ${params.jobId} ($kind) ended", e)
                    if (run.stopped) TransferHost.Result.RETRY else TransferHost.Result.FAILED
                }
            }
            if (running.remove(params.jobId, run) && !run.stopped) {
                Log.i(TAG, "Job ${params.jobId} ($kind): $result")
                jobFinished(params, result == TransferHost.Result.RETRY)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        Log.i(TAG, "Job ${params.jobId} stopped: reason ${params.stopReason}")
        val run = running.remove(params.jobId) ?: return true
        run.stopped = true
        run.job?.cancel()
        // Run again later, from the checkpoints. A cancelled job (the download deleted) isn't rescheduled whatever this says.
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun titleFor(kind: String?) = if (kind == KIND_HOME_ADDRESSES) "Getting addresses" else "Downloading"

    private fun notification(kind: String?, title: String, text: String, done: Long, total: Long): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = if (kind == KIND_HOME_ADDRESSES) {
            NotificationChannel(ADDRESSES_CHANNEL_ID, "Address downloads", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Progress while your state's addresses are downloaded for exact address search"
            }
        } else {
            NotificationChannel(CityDownloadRun.CHANNEL_ID, "City downloads", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Progress while a city is downloaded for offline use"
            }
        }
        manager.createNotificationChannel(channel)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val percent = if (total > 0) (done * 100 / total).toInt() else 0
        return Notification.Builder(this, channel.id)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setProgress(100, percent, total <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .build()
    }

    companion object {
        /** The JobScheduler namespace of these jobs, so their ids never meet WorkManager's. */
        const val NAMESPACE = "calm-downloads"
        const val KEY_KIND = "kind"
        const val KEY_CITY = "city"
        const val KEY_REQUESTED_AT = "requestedAt"
        const val KIND_CITY = "city"
        const val KIND_HOME_ADDRESSES = "home-addresses"
        private const val ADDRESSES_CHANNEL_ID = "address-downloads"
        private const val TAG = "DownloadJobs"

        /** One lock per job id for the life of the process ([onStartJob]). */
        private val locks = ConcurrentHashMap<Int, Mutex>()

        /** Each job's notification id: its own, so two downloads at once show two notifications. */
        private fun notificationId(jobId: Int) = 0x5000 + (jobId and 0xFFFF)
    }
}
