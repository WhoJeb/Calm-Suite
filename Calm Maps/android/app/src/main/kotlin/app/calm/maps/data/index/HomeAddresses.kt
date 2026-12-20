package app.calm.maps.data.index

import android.content.Context
import android.util.Log
import app.calm.maps.core.geo.AuState
import app.calm.maps.data.index.gnaf.GnafAddressesBuilder
import app.calm.maps.data.offline.DownloadJobs
import app.calm.maps.data.offline.JobReconcile
import app.calm.maps.data.settings.HomeStates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Clock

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
 * The home state's G-NAF addresses (ADR 0005 decision 5) as a download the user asks for: `addresses/<state>/gnaf.sqlite`
 * (Victoria's: about 475 MB, built on the phone by [HomeAddressesRun] from about 250 MB read out of the national zip).
 *
 * Which state: the home state ([HomeStates], worked out, never assumed) until the user taps Get; from then on the file's
 * own state, kept until the file is deleted, so a new home state never deletes or rebuilds addresses by itself (ADR 0005
 * amendment 2026-12-20 (2)). Null while no home state is known and nothing is on the phone.
 * Nothing is
 * fetched until the user taps Get, which schedules a user-initiated data transfer job ([DownloadJobs]), so the build
 * isn't cut off after Android's 10 minutes. Like city downloads it waits for Wi-Fi unless the downloads screen's mobile
 * data switch is on; it doesn't need charging, but it is best done on charge (about a minute of hard work on a Mac,
 * longer on a phone).
 *
 * The state lives in shared preferences (no Room table): the worker writes it and the screen watches [status].
 */
class HomeAddresses private constructor(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("calm_maps_home_addresses", Context.MODE_PRIVATE)
    private val clock: Clock = Clock.systemDefaultZone()
    private val current = MutableStateFlow(load())
    private val jobs = DownloadJobs(app)
    private val homeStates = HomeStates.get(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The state of the file on the phone (or being built), or null when there is none. */
    private val pinned = MutableStateFlow(prefs.getString(KEY_FILE_STATE, null) ?: stateOnDisk())

    /** The G-NAF code (`SA`) of the addresses this row is about: the file's state, else the home state, else null. */
    val state: StateFlow<String?> = combine(pinned, homeStates.current) { p, h -> p ?: h?.state?.code }
        .stateIn(scope, SharingStarted.Eagerly, pinned.value ?: homeStates.current.value?.state?.code)

    val stateCode: String? get() = pinned.value ?: homeStates.current.value?.state?.code

    /** The state's name for the screen ("South Australia"). */
    val stateName: String? get() = stateCode?.let(::nameOf)

    /** The file search reads, `addresses/<state>/gnaf.sqlite` under `noBackupFilesDir`. */
    val file: File? get() = stateCode?.let(::fileFor)

    /** Scratch space for the staging file while it builds (also under `noBackupFilesDir`, so it isn't backed up). */
    internal val workDir: File? get() = stateCode?.let { File(app.noBackupFilesDir, "index-work/addresses-$it") }

    private fun fileFor(code: String) = File(app.noBackupFilesDir, "addresses/$code/${GnafAddressesBuilder.FILE_NAME}")

    /** A file or build left by a version that didn't save its state: the folder's name says which. */
    private fun stateOnDisk(): String? {
        val built = File(app.noBackupFilesDir, "addresses").listFiles()
            ?.firstOrNull { File(it, GnafAddressesBuilder.FILE_NAME).isFile }?.name
        val building = File(app.noBackupFilesDir, "index-work").listFiles()
            ?.firstOrNull { it.isDirectory && it.name.startsWith("addresses-") }?.name?.removePrefix("addresses-")
        return (built ?: building)?.takeIf { AuState.fromCode(it) != null }
    }

    private fun pin(code: String?) {
        pinned.value = code
        prefs.edit().putString(KEY_FILE_STATE, code).apply()
    }

    val status: StateFlow<HomeAddressStatus> = current.asStateFlow()

    private val tip = MutableStateFlow(!prefs.getBoolean(KEY_TIP_DONE, false))

    /** Home's one-time tip ("Get South Australia's addresses…") hasn't been tapped or dismissed yet. */
    val tipPending: StateFlow<Boolean> = tip.asStateFlow()

    /** The tip was tapped or dismissed: it never shows again. */
    fun tipDone() {
        prefs.edit().putBoolean(KEY_TIP_DONE, true).apply()
        tip.value = false
    }

    /** Starts the download (or an update, or carries on after Try again); [mobileData] lets it run off Wi-Fi. */
    fun get(mobileData: Boolean) {
        val code = stateCode ?: return
        pin(code)
        save(current.value.copy(state = HomeAddressState.QUEUED, done = 0, total = 0, error = null))
        // A user-initiated job already waiting or running carries on; otherwise (none, or a plain one) it's scheduled
        // now, from the tap, which is when Android allows a user-initiated one.
        if (jobs.pendingHomeAddresses() != JobReconcile.Pending.USER_INITIATED) jobs.scheduleHomeAddresses(mobileData, stateCode)
    }

    /** Re-queues a waiting or running build under a changed mobile data rule (it carries on from its checkpoints). */
    fun mobileDataChanged(mobileData: Boolean) {
        val s = current.value.state
        if (s == HomeAddressState.QUEUED || s == HomeAddressState.RUNNING) jobs.scheduleHomeAddresses(mobileData, stateCode)
    }

    /** As [app.calm.maps.data.offline.CityDownloads.reconcileJobs], for the home state's addresses. */
    fun reconcileJob(mobileData: Boolean, onScreen: Boolean) {
        val s = current.value.state
        val wants = s == HomeAddressState.QUEUED || s == HomeAddressState.RUNNING
        val action = JobReconcile.decide(wants, jobs.pendingHomeAddresses(), jobs.lastExitUserStopped(), onScreen)
        when (action) {
            JobReconcile.Action.NOTHING -> Unit
            JobReconcile.Action.SCHEDULE -> jobs.scheduleHomeAddresses(mobileData, stateCode)
            JobReconcile.Action.MARK_STOPPED -> failed(JobReconcile.STOPPED)
        }
        if (action != JobReconcile.Action.NOTHING) Log.i("HomeAddresses", "Addresses job: $action")
    }

    /** Stops any build and removes the file: search falls back to online addresses. */
    suspend fun delete() {
        // NONE first, so the cancelled worker sees it was deleted rather than paused.
        save(HomeAddressStatus())
        jobs.cancelHomeAddresses()
        withContext(Dispatchers.IO) {
            file?.let { f ->
                f.delete()
                File(f.path + ".part").delete()
            }
            workDir?.deleteRecursively()
        }
        save(HomeAddressStatus())
        // Nothing on the phone now: the row follows the home state again.
        pin(null)
    }

    /** Asks data.gov.au whether a newer G-NAF release than the file's is out (once per screen visit is plenty). */
    suspend fun checkForUpdate() {
        val now = current.value
        if (!now.onPhone || now.version == null) return
        val newest = runCatching { GnafAddressesBuilder(AndroidSql, homeState = { stateCode }).newestRelease().version }.getOrNull() ?: return
        if (newest > now.version) current.value = current.value.copy(newerRelease = newest)
    }

    /**
     * Picks up a file that appeared without the worker (the debug build trigger), or one that went missing. Run off
     * the main thread.
     */
    fun refreshFromDisk() {
        val s = current.value
        val file = file ?: return
        val present = file.isFile
        when {
            present && !s.onPhone -> {
                pin(stateCode)
                save(s.copy(state = HomeAddressState.READY, sizeBytes = file.length(), version = readVersion(file), updatedAt = file.lastModified()))
            }
            present && s.sizeBytes != file.length() -> save(s.copy(sizeBytes = file.length(), version = readVersion(file), updatedAt = file.lastModified()))
            !present && s.onPhone && s.state == HomeAddressState.READY -> {
                save(HomeAddressStatus())
                pin(null)
            }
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

    private fun readVersion(file: File): String? = runCatching {
        AndroidSql.read(file).use { db -> db.list("SELECT value FROM meta WHERE key = 'gnaf_release'") { it.string(0) }.firstOrNull() }
    }.getOrNull()

    private fun load(): HomeAddressStatus {
        val s = runCatching { HomeAddressState.valueOf(prefs.getString(KEY_STATE, null) ?: "NONE") }.getOrDefault(HomeAddressState.NONE)
        return HomeAddressStatus(
            // A build that was running when the app died shows as waiting: its job runs again (or reconcile sees it gone).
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
        /**
         * What the screen promises before anything downloads, for the states that have been built and measured (VIC,
         * November 2026: 475.6 MB built, 247 MB read). Null for the rest: no size is guessed.
         */
        private val ESTIMATED_BYTES: Map<String, Long> = mapOf("VIC" to 475_000_000L)

        fun estimatedBytes(stateCode: String): Long? = ESTIMATED_BYTES[stateCode]

        /** A G-NAF code's state name ("South Australia"), or the code itself. */
        fun nameOf(code: String): String = AuState.fromCode(code)?.fullName ?: code

        /** Room needed while it builds: the staging file, the new file and the old one side by side. */
        const val NEEDED_FREE_BYTES = 1_500_000_000L

        private const val KEY_STATE = "state"
        private const val KEY_SIZE = "size"
        private const val KEY_VERSION = "version"
        private const val KEY_UPDATED = "updated"
        private const val KEY_ERROR = "error"
        private const val KEY_TIP_DONE = "tip_done"
        private const val KEY_FILE_STATE = "file_state"

        @Volatile private var shared: HomeAddresses? = null

        fun get(context: Context): HomeAddresses = shared ?: synchronized(this) {
            shared ?: HomeAddresses(context.applicationContext).also { shared = it }
        }
    }
}
