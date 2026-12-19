package app.calm.maps.data.index

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import app.calm.maps.MainActivity
import app.calm.maps.data.index.gnaf.GnafAddressesBuilder
import kotlinx.coroutines.CancellationException
import java.io.IOException

/**
 * Builds the home state's addresses ([HomeAddresses]) as a foreground `dataSync` job with a progress notification:
 * reads the state's files out of G-NAF's national zip and builds `gnaf.sqlite` beside the old one, which keeps working
 * until the new one replaces it. Stopped (Wi-Fi lost, the mobile data switch changed), it starts again from the
 * beginning when it can; a dropped connection is retried with back-off.
 */
class HomeAddressesWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val addresses = HomeAddresses.get(context)

    override suspend fun doWork(): Result {
        if (addresses.file.parentFile?.apply { mkdirs() }?.usableSpace?.let { it < HomeAddresses.NEEDED_FREE_BYTES } == true) {
            addresses.failed("Needs about ${HomeAddresses.NEEDED_FREE_BYTES / 1_000_000_000.0} GB free while it builds")
            return Result.failure()
        }
        showProgress(0, 0)
        return try {
            val result = GnafAddressesBuilder(AndroidSql).buildState(
                addresses.stateCode, addresses.file, addresses.workDir,
                progress = { done, total ->
                    addresses.running(done, total)
                    showProgress(done, total)
                },
                isStopped = { isStopped },
            )
            addresses.finished(result.sizeBytes, result.version)
            Result.success()
        } catch (e: CancellationException) {
            addresses.waiting(null)
            throw e
        } catch (e: IOException) {
            Log.i(TAG, "Addresses paused: ${e.message}")
            addresses.waiting("Waiting for a connection")
            Result.retry()
        } catch (e: Exception) {
            Log.w(TAG, "Addresses failed", e)
            addresses.failed(e.message ?: "Couldn't be built")
            Result.failure()
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(0, 0)

    private suspend fun showProgress(done: Long, total: Long) {
        runCatching { setForeground(foregroundInfo(done, total)) }
            .onFailure { Log.i(TAG, "No foreground notification: ${it.message}") }
    }

    private fun foregroundInfo(done: Long, total: Long): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Address downloads", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Progress while your state's addresses are downloaded for exact address search"
            },
        )
        val open = PendingIntent.getActivity(
            applicationContext, 0, Intent(applicationContext, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val percent = if (total > 0) (done * 100 / total).toInt() else 0
        val notification = Notification.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Getting ${addresses.stateName}'s addresses")
            .setContentText(if (total > 0) "$percent% · best while charging" else "Starting · best while charging")
            .setProgress(100, percent, total <= 0)
            .setOngoing(true)
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .build()
        return ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    companion object {
        private const val CHANNEL_ID = "address-downloads"
        private const val NOTIFICATION_ID = 0x6e4f
        private const val TAG = "HomeAddresses"
    }
}
