package app.calm.notes.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.calm.notes.CalmApp
import java.util.concurrent.TimeUnit

/**
 * Background sync through WorkManager, which runs it even when the app isn't
 * open and only when there is a network:
 * - every 15 minutes (the shortest period Android allows);
 * - once, shortly after a local edit (a safety net: the app pushes 1.5 s after
 *   an edit itself, but if it is closed first, this still sends the edit).
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repo = (applicationContext as CalmApp).repository
        return when (repo.sync()) {
            is SyncOutcome.Offline -> Result.retry()
            else -> Result.success()
        }
    }

    companion object {
        private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(network).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("calm-notes-sync", ExistingPeriodicWorkPolicy.KEEP, req)
        }

        /** After an edit: one sync about 10 s later unless one is already waiting (REPLACE would keep postponing it). */
        fun enqueueSafetyNet(context: Context) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>().setInitialDelay(10, TimeUnit.SECONDS).setConstraints(network).build()
            WorkManager.getInstance(context).enqueueUniqueWork("calm-notes-after-edit", ExistingWorkPolicy.KEEP, req)
        }
    }
}
