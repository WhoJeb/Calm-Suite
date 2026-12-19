package app.calm.maps.data.index

import app.calm.maps.data.offline.CityBuildJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

/**
 * Runs a blocking index build for a city download's [CityBuildJob]: the build reports a 0–1 fraction from its own
 * thread, which reaches the job's (suspending) progress as thousandths, twice a second. The build stops with a
 * [CancellationException] at its next report once the job is stopped or cancelled; the download job runs it again later.
 */
internal suspend fun <T> CityBuildJob.runReporting(build: (report: (Float) -> Unit) -> T): T =
    runReporting(progress, isStopped, build)

/** [CityBuildJob.runReporting] for any job: [progress] gets thousandths, and [isStopped] stops the build. */
internal suspend fun <T> runReporting(
    progress: suspend (done: Long, total: Long) -> Unit,
    isStopped: () -> Boolean,
    build: (report: (Float) -> Unit) -> T,
): T = coroutineScope {
    val latest = AtomicInteger(0)
    val ticker = launch {
        var sent = -1
        while (isActive) {
            val now = latest.get()
            if (now != sent) {
                progress(now.toLong(), STEPS)
                sent = now
            }
            delay(500)
        }
    }
    try {
        withContext(Dispatchers.IO) {
            val running = coroutineContext.job
            build { fraction ->
                latest.set((fraction.coerceIn(0f, 1f) * STEPS).toInt())
                if (isStopped() || !running.isActive) throw CancellationException("Stopped")
            }
        }
    } finally {
        ticker.cancel()
    }
}

private const val STEPS = 1000L
