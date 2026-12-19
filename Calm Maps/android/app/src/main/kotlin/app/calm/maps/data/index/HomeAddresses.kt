package app.calm.maps.data.index

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import app.calm.maps.core.geo.AuState
import app.calm.maps.data.index.gnaf.GnafAddressesBuilder
import app.calm.maps.data.index.gnaf.GnafStates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Clock
import java.util.concurrent.TimeUnit

/** Where the home state's addresses are: not on the phone, waiting, building, on the phone, or failed. */
enum class HomeAddressState { NONE, QUEUED, RUNNING, READY, FAILED }

/**
 * The home state's addresses as the downloads screen shows them. [version] is the G-NAF release (`2026-11`) of the
 * file on the phone; [newerRelease] is a newer one data.gov.au lists, once checked. While an update runs, the old file
 * keeps working, so [sizeBytes], [version] and [updatedAt] describe it.
 */
data class HomeAddressStatus(
    val state: HomeAddressState = HomeAddressState.NONE,
    val done: Long = 0,
    val total: Long = 0,
    val sizeBytes: Long = 0,
    val version: String? = null,
    val updatedAt: Long = 0,
    val error: String? = null,
    val newerRelease: String? = null,
) {
    /** A file is on the phone (possibly being replaced by a newer one). */
    val onPhone: Boolean get() = sizeBytes > 0
}

/**
 * The home state's G-NAF addresses (ADR 0005 decision 5) as a download the user asks for: `addresses/VIC/gnaf.sqlite`,
 * about 475 MB, built on the phone by [HomeAddressesWorker] from about 250 MB read out of the national zip. Nothing is
 * fetched until the user taps Get. Like city downloads it waits for Wi-Fi unless the downloads screen's mobile data
 * switch is on; it doesn't need charging, but it is best done on charge (about a minute of hard work on a Mac, longer
 * on a phone).
 *
 * The state lives in shared preferences (no Room table): the worker writes it and the screen watches [status].
 */
class HomeAddresses private constructor(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("calm_maps_home_addresses", Context.MODE_PRIVATE)
    private val clock: Clock = Clock.systemDefaultZone()
    private val current = MutableStateFlow(load())

    /** The home state's G-NAF code, and its name for the screen ("Victoria"). */
    val stateCode: String = GnafStates.HOME
    val stateName: String = AuState.fromCode(stateCode)?.fullName ?: stateCode

    /** The file search reads, `addresses/<state>/gnaf.sqlite` under `noBackupFilesDir`. */
    val file: File = File(app.noBackupFilesDir, "addresses/$stateCode/${GnafAddressesBuilder.FILE_NAME}")

    /** Scratch space for the staging file while it builds (also under `noBackupFilesDir`, so it isn't backed up). */
    internal val workDir: File = File(app.noBackupFilesDir, "index-work/addresses-$stateCode")

    val status: StateFlow<HomeAddressStatus> = current.asStateFlow()

    private val tip = MutableStateFlow(!prefs.getBoolean(KEY_TIP_DONE, false))

    /** Home's one-time tip ("Get Victoria's addresses…") hasn't been tapped or dismissed yet. */
    val tipPending: StateFlow<Boolean> = tip.asStateFlow()

    /** The tip was tapped or dismissed: it never shows again. */
    fun tipDone() {
        prefs.edit().putBoolean(KEY_TIP_DONE, true).apply()
        tip.value = false
    }

    /** Starts the download (or an update); [mobileData] lets it run off Wi-Fi. */
    fun get(mobileData: Boolean) {
        save(current.value.copy(state = HomeAddressState.QUEUED, done = 0, total = 0, error = null))
        enqueue(mobileData, ExistingWorkPolicy.KEEP)
    }

    /** Re-queues a waiting or running build under a changed mobile data rule (it starts over from its beginning). */
    fun mobileDataChanged(mobileData: Boolean) {
        val s = current.value.state
        if (s == HomeAddressState.QUEUED || s == HomeAddressState.RUNNING) enqueue(mobileData, ExistingWorkPolicy.REPLACE)
    }

    /** Stops any build and removes the file: search falls back to online addresses. */
    suspend fun delete() {
        // NONE first, so the cancelled worker sees it was deleted rather than paused.
        save(HomeAddressStatus())
        WorkManager.getInstance(app).cancelUniqueWork(WORK_NAME)
        withContext(Dispatchers.IO) {
            file.delete()
            File(file.path + ".part").delete()
            workDir.deleteRecursively()
        }
        save(HomeAddressStatus())
    }

    /** Asks data.gov.au whether a newer G-NAF release than the file's is out (once per screen visit is plenty). */
    suspend fun checkForUpdate() {
        val now = current.value
        if (!now.onPhone || now.version == null) return
        val newest = runCatching { GnafAddressesBuilder(AndroidSql).newestRelease().version }.getOrNull() ?: return
        if (newest > now.version) current.value = current.value.copy(newerRelease = newest)
    }

    /**
     * Picks up a file that appeared without the worker (the debug build trigger), or one that went missing. Run off
     * the main thread.
     */
    fun refreshFromDisk() {
        val s = current.value
        val present = file.isFile
        when {
            present && !s.onPhone -> save(s.copy(state = HomeAddressState.READY, sizeBytes = file.length(), version = readVersion(), updatedAt = file.lastModified()))
            present && s.sizeBytes != file.length() -> save(s.copy(sizeBytes = file.length(), version = readVersion(), updatedAt = file.lastModified()))
            !present && s.onPhone && s.state == HomeAddressState.READY -> save(HomeAddressStatus())
        }
    }

    // ---- For the worker ----------------------------------------------------------------------------------------

    // Each of these leaves a deleted download (NONE) alone: the worker may report once more as it is cancelled.

    internal fun running(done: Long, total: Long) {
        if (current.value.state == HomeAddressState.NONE) return
        save(current.value.copy(state = HomeAddressState.RUNNING, done = done, total = total, error = null), persist = false)
    }

    internal fun waiting(why: String?) {
        if (current.value.state == HomeAddressState.NONE) return
        save(current.value.copy(state = HomeAddressState.QUEUED, error = why))
    }

    internal fun failed(why: String) = save(current.value.copy(state = HomeAddressState.FAILED, error = why))

    internal fun finished(sizeBytes: Long, version: String?) = save(
        HomeAddressStatus(HomeAddressState.READY, sizeBytes = sizeBytes, version = version, updatedAt = clock.millis()),
    )

    private fun readVersion(): String? = runCatching {
        AndroidSql.read(file).use { db -> db.list("SELECT value FROM meta WHERE key = 'gnaf_release'") { it.string(0) }.firstOrNull() }
    }.getOrNull()

    private fun enqueue(mobileData: Boolean, policy: ExistingWorkPolicy) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (mobileData) NetworkType.CONNECTED else NetworkType.UNMETERED)
            .setRequiresStorageNotLow(true)
            .build()
        val request = OneTimeWorkRequestBuilder<HomeAddressesWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork(WORK_NAME, policy, request)
    }

    private fun load(): HomeAddressStatus {
        val s = runCatching { HomeAddressState.valueOf(prefs.getString(KEY_STATE, null) ?: "NONE") }.getOrDefault(HomeAddressState.NONE)
        return HomeAddressStatus(
            // A build that was running when the app died shows as waiting: WorkManager runs it again.
            state = if (s == HomeAddressState.RUNNING) HomeAddressState.QUEUED else s,
            sizeBytes = prefs.getLong(KEY_SIZE, 0),
            version = prefs.getString(KEY_VERSION, null),
            updatedAt = prefs.getLong(KEY_UPDATED, 0),
            error = prefs.getString(KEY_ERROR, null),
        )
    }

    private fun save(s: HomeAddressStatus, persist: Boolean = true) {
        current.value = s
        if (!persist) return
        prefs.edit()
            .putString(KEY_STATE, s.state.name)
            .putLong(KEY_SIZE, s.sizeBytes)
            .putString(KEY_VERSION, s.version)
            .putLong(KEY_UPDATED, s.updatedAt)
            .putString(KEY_ERROR, s.error)
            .apply()
    }

    companion object {
        /** What the screen promises before anything downloads (VIC, November 2026: 475.6 MB built, 247 MB read). */
        const val ESTIMATED_BYTES = 475_000_000L

        /** Room needed while it builds: the staging file, the new file and the old one side by side. */
        const val NEEDED_FREE_BYTES = 1_500_000_000L

        const val WORK_NAME = "home-addresses"
        private const val KEY_STATE = "state"
        private const val KEY_SIZE = "size"
        private const val KEY_VERSION = "version"
        private const val KEY_UPDATED = "updated"
        private const val KEY_ERROR = "error"
        private const val KEY_TIP_DONE = "tip_done"

        @Volatile private var shared: HomeAddresses? = null

        fun get(context: Context): HomeAddresses = shared ?: synchronized(this) {
            shared ?: HomeAddresses(context.applicationContext).also { shared = it }
        }
    }
}
