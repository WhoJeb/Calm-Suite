package app.calm.maps.data.index

import android.content.Context
import android.util.Log
import app.calm.maps.data.index.gnaf.GnafAddressesBuilder
import app.calm.maps.data.offline.TransferHost
import kotlinx.coroutines.CancellationException
import java.io.IOException

/**
 * Builds the home state's addresses ([HomeAddresses]) for [app.calm.maps.data.offline.DownloadJobService]: reads the
 * state's files out of G-NAF's national zip and builds `gnaf.sqlite` beside the old one, which keeps working until
 * the new one replaces it.
 *
 * Stopped (Wi-Fi lost, the job's time up, the mobile data switch changed, the app killed), it carries on when it runs
 * again: each zip entry is saved to disk byte by byte as it arrives, the staging file keeps the entries already staged,
 * and only the joins start over ([GnafAddressesBuilder.buildState]). A dropped connection is retried with back-off.
 */
class HomeAddressesRun(context: Context, private val host: TransferHost) {
    private val addresses = HomeAddresses.get(context)

    suspend fun run(): TransferHost.Result {
        if (addresses.status.value.state == HomeAddressState.NONE) return TransferHost.Result.DONE // deleted meanwhile
        // Get pins the state, so these are known; if not (cleared meanwhile), there's nothing to build.
        val state = addresses.stateCode ?: return TransferHost.Result.DONE
        val file = addresses.file ?: return TransferHost.Result.DONE
        val work = addresses.workDir ?: return TransferHost.Result.DONE
        if (file.parentFile?.apply { mkdirs() }?.usableSpace?.let { it < HomeAddresses.NEEDED_FREE_BYTES } == true) {
            addresses.failed("Needs about ${HomeAddresses.NEEDED_FREE_BYTES / 1_000_000_000.0} GB free while it builds")
            return TransferHost.Result.FAILED
        }
        showProgress(0, 0)
        return try {
            val result = GnafAddressesBuilder(AndroidSql, homeState = { state }).buildState(
                state, file, work,
                progress = { done, total ->
                    addresses.running(done, total)
                    showProgress(done, total)
                },
                isStopped = { host.isStopped },
            )
            addresses.finished(result.sizeBytes, result.version)
            TransferHost.Result.DONE
        } catch (e: CancellationException) {
            addresses.waiting(null)
            if (host.isStopped) TransferHost.Result.RETRY else throw e
        } catch (e: IOException) {
            Log.i(TAG, "Addresses paused: ${e.message}")
            addresses.waiting("Waiting for a connection")
            TransferHost.Result.RETRY
        } catch (e: Exception) {
            Log.w(TAG, "Addresses failed", e)
            addresses.failed(e.message ?: "Couldn't be built")
            TransferHost.Result.FAILED
        }
    }

    private fun showProgress(done: Long, total: Long) {
        val percent = if (total > 0) (done * 100 / total).toInt() else 0
        host.progress(
            addresses.stateName?.let { "Getting $it's addresses" } ?: "Getting addresses",
            if (total > 0) "$percent% · best while charging" else "Starting · best while charging",
            done, total,
        )
    }

    private companion object {
        const val TAG = "HomeAddresses"
    }
}
