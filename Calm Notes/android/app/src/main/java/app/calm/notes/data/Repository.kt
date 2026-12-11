package app.calm.notes.data

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Log
import app.calm.notes.core.AssetCache
import app.calm.notes.core.Capture
import app.calm.notes.core.DatabaseData
import app.calm.notes.core.Notes
import app.calm.notes.core.NotesStore
import app.calm.notes.core.RowPatch
import app.calm.notes.core.SearchResult
import app.calm.notes.core.Sidebar
import app.calm.notes.core.Table
import app.calm.notes.core.str
import app.calm.notes.core.newId
import app.calm.notes.sync.HttpNotesApi
import app.calm.notes.sync.Keys
import app.calm.notes.sync.LiveStream
import app.calm.notes.sync.SyncEngine
import app.calm.notes.sync.SyncOutcome
import app.calm.notes.sync.SyncWorker
import app.calm.notes.widget.TodayWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File

/** Everything the app-wide screens show, loaded in one go (the data set is small). */
data class Snapshot(
    val sidebar: Sidebar = Sidebar(),
    val outboxCount: Int = 0,
    val serverUrl: String = Keys.DEFAULT_SERVER,
    val paired: Boolean = false,
    val lastSync: String? = null,
    val status: String? = null,
    val syncing: Boolean = false,
    /** "switchboard" (default) or "paper". */
    val theme: String = "switchboard",
    /** False until the first load from the store (cold start). */
    val loaded: Boolean = false,
)

/**
 * App-wide data access: the only place screens reach the notes, the writer and
 * sync. Everything here runs off the main thread.
 *
 * Sync triggers (spec §9, "Client sync round"):
 * - launch and every resume (MainActivity);
 * - 1.5 s after the last local edit (a debounced coroutine), with a WorkManager
 *   one-time job as a safety net in case the app is closed before that;
 * - every 15 minutes (WorkManager, network required);
 * - while the app is visible, the server's SSE stream nudges a pull within a second.
 */
class Repository(private val context: Context, val store: NotesStore, val assets: AssetCache) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val notes = Notes(store)
    private val syncMutex = Mutex()
    private var debounced: Job? = null

    private val _state = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = _state

    /** Pages whose content changed because of a sync (open screens refresh; "*tree" = the tree). */
    private val _remote = MutableSharedFlow<Set<String>>(extraBufferCapacity = 16)
    val remoteChanges: SharedFlow<Set<String>> = _remote

    fun start() = scope.launch { reload() }

    suspend fun reload() = withContext(Dispatchers.IO) {
        _state.value = Snapshot(
            sidebar = notes.sidebar(),
            outboxCount = store.outboxCount(),
            serverUrl = store.getValue(Keys.SERVER_URL) ?: Keys.DEFAULT_SERVER,
            paired = store.getValue(Keys.TOKEN) != null,
            lastSync = store.getValue(Keys.LAST_SYNC),
            status = store.getValue(Keys.LAST_STATUS),
            syncing = _state.value.syncing,
            theme = store.getValue(Keys.THEME) ?: "switchboard",
            loaded = true,
        )
    }

    /** After any local write: refresh what screens show, push soon, keep the widget current. */
    private fun afterLocalChange() {
        scope.launch { reload() }
        debounced?.cancel()
        debounced = scope.launch { delay(1500); sync() }
        SyncWorker.enqueueSafetyNet(context)
        TodayWidget.refresh(context)
    }

    private suspend fun <T> write(block: () -> T): Result<T> = withContext(Dispatchers.IO) {
        runCatching(block).also {
            if (it.isSuccess) afterLocalChange() else Log.w("CalmNotes", "write failed", it.exceptionOrNull())
        }
    }

    // ---------------------------------------------------------------- reading

    suspend fun page(id: String): JsonObject? = withContext(Dispatchers.IO) { notes.page(id) }
    suspend fun blocks(id: String): List<JsonObject> = withContext(Dispatchers.IO) { notes.blocks(id) }
    /** A page's blocks including tombstones (for the editor's applyRemote). */
    suspend fun blocksForRemote(id: String): List<JsonObject> = withContext(Dispatchers.IO) { store.blocksOf(id) }
    suspend fun database(id: String): DatabaseData? = withContext(Dispatchers.IO) { notes.database(id) }
    suspend fun viewRows(db: DatabaseData, config: JsonObject) = withContext(Dispatchers.IO) { notes.viewRows(db, config) }
    suspend fun search(q: String): List<SearchResult> = withContext(Dispatchers.IO) { notes.search(q) }
    suspend fun pageSummaries(): List<JsonObject> = withContext(Dispatchers.IO) { notes.pageSummaries() }
    suspend fun breadcrumb(id: String) = withContext(Dispatchers.IO) { notes.breadcrumb(id) }
    suspend fun isFavourite(id: String) = withContext(Dispatchers.IO) { notes.isFavourite(id) }
    suspend fun trash() = withContext(Dispatchers.IO) { notes.trash() }
    suspend fun properties(databaseId: String) = withContext(Dispatchers.IO) { notes.database(databaseId)?.properties ?: emptyList() }

    // ---------------------------------------------------------------- writing

    /**
     * Patches from the editor bridge: saved (row + outbox entry, one transaction)
     * the moment they arrive, so nothing typed is lost if the app is killed.
     */
    fun applyEditorPatches(patches: List<RowPatch>) {
        scope.launch {
            write { notes.writer.apply(patches) }
        }
    }

    suspend fun createPage(parent: String?, title: String = "") = write { notes.createPage(parent, title) }
    suspend fun createDatabase(parent: String?, title: String) = write { notes.createDatabase(parent, title) }
    suspend fun createRow(databaseId: String, title: String, values: Map<String, JsonElement> = emptyMap()) = write { notes.createRow(databaseId, title, values) }
    suspend fun dailyNote() = write { notes.dailyNote() }
    suspend fun setTitle(id: String, title: String) = write { notes.setTitle(id, title) }
    suspend fun setProperty(pageId: String, propertyId: String, value: JsonElement?) = write { notes.setProperty(pageId, propertyId, value) }
    suspend fun setProperties(pageId: String, values: Map<String, JsonElement?>) = write { notes.setProperties(pageId, values) }
    suspend fun setViewConfig(viewId: String, config: JsonObject) = write { notes.setViewConfig(viewId, config) }
    suspend fun deletePage(id: String) = write { notes.deletePage(id) }
    suspend fun restorePage(id: String) = write { notes.restorePage(id) }
    suspend fun toggleFavourite(id: String) = write { notes.toggleFavourite(id) }
    suspend fun capture(pageId: String, items: List<Capture>) = write { notes.append(pageId, items) }

    // ---------------------------------------------------------------- assets

    /**
     * Copy a picked or shared picture into the asset cache and describe it. The
     * caller adds the `assets` row and the block (in one write) — the file is
     * uploaded by the next sync round before that block is pushed.
     */
    suspend fun importImage(uri: Uri): Capture.Image? = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: "image"
            importBytes(bytes, mime, name)
        }.onFailure { Log.w("CalmNotes", "image import failed", it) }.getOrNull()
    }

    fun importBytes(bytes: ByteArray, mime: String, name: String): Capture.Image {
        val sha = assets.put(bytes)
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        return Capture.Image(sha, mime, bytes.size.toLong(), name, opts.outWidth.takeIf { it > 0 }, opts.outHeight.takeIf { it > 0 })
    }

    /** The `assets` row for an imported picture (the editor then inserts the block). */
    suspend fun addAssetRow(img: Capture.Image) = write {
        notes.writer.apply(RowPatch.upsert(Table.ASSETS, newId(), "sha256" to img.sha256, "mime" to img.mime, "bytes" to img.bytes,
            "filename" to img.filename, "width" to img.width, "height" to img.height))
    }

    /** An asset's bytes for the WebView: the cache, else fetched once from the server (then cached). Blocking. */
    fun assetBytes(sha: String): ByteArray? = assets.read(sha) ?: runCatching { engine().fetchAsset(sha) }
        .onFailure { Log.i("CalmNotes", "asset $sha not available: $it") }.getOrNull()

    fun assetMime(sha: String): String =
        store.where(Table.ASSETS, "sha256", sha).firstOrNull()?.str("mime") ?: "application/octet-stream"

    // ---------------------------------------------------------------- settings

    suspend fun setServerUrl(url: String) = withContext(Dispatchers.IO) {
        store.setValue(Keys.SERVER_URL, url.trim().trimEnd('/')); reload()
    }

    suspend fun setTheme(theme: String) = withContext(Dispatchers.IO) { store.setValue(Keys.THEME, theme); reload() }

    private fun engine(): SyncEngine {
        val url = store.getValue(Keys.SERVER_URL) ?: Keys.DEFAULT_SERVER
        return SyncEngine(store, notes.writer, HttpNotesApi(url), assets, log = { Log.i("CalmSync", it) })
    }

    suspend fun pair(code: String): SyncOutcome = withContext(Dispatchers.IO) {
        val name = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
        val r = syncMutex.withLock { engine().pair(name, code) }
        reload()
        if (r is SyncOutcome.Ok) { sync(); startLive() }
        r
    }

    suspend fun unpair(): SyncEngine.Unpaired = withContext(Dispatchers.IO) {
        stopLive()
        val r = syncMutex.withLock { engine().unpair() }
        reload()
        r
    }

    /** One sync round; concurrent callers wait for the running one. Cancelling the caller doesn't cut a round short. */
    suspend fun sync(): SyncOutcome = scope.async {
        syncMutex.withLock {
            _state.value = _state.value.copy(syncing = true)
            val r = try { engine().sync() } catch (t: Throwable) { SyncOutcome.Failed(t.toString()) }
            Log.i("CalmSync", "sync: $r")
            _state.value = _state.value.copy(syncing = false)
            reload()
            if (r is SyncOutcome.Ok && r.changedPages.isNotEmpty()) {
                _remote.tryEmit(r.changedPages)
                TodayWidget.refresh(context)
            }
            if (r is SyncOutcome.Unauthorized) stopLive()
            r
        }
    }.await()

    fun syncSoon() { scope.launch { sync() } }

    // ---------------------------------------------------------------- live updates (foreground only)

    private val liveLock = Any()
    private var live: Job? = null
    private var foreground = false
    private var nudged: Job? = null

    fun setForeground(fg: Boolean) {
        synchronized(liveLock) { foreground = fg }
        if (fg) startLive() else stopLive()
    }

    private fun startLive() = synchronized(liveLock) {
        if (!foreground || live?.isActive == true) return@synchronized
        live = scope.launch {
            LiveStream(
                config = { store.getValue(Keys.TOKEN)?.let { t -> (store.getValue(Keys.SERVER_URL) ?: Keys.DEFAULT_SERVER) to t } },
                storedCursor = { store.getValue(Keys.CURSOR) },
                onNudge = ::nudge,
                log = { Log.i("CalmLive", it) },
            ).run()
        }
    }

    private fun stopLive() = synchronized(liveLock) {
        live?.cancel(); live = null
        nudged?.cancel(); nudged = null
    }

    /** The server reported a change: pull soon (debounced, so a burst of changes is one round). */
    private fun nudge() = synchronized(liveLock) {
        nudged?.cancel()
        nudged = scope.launch { delay(500); sync() }
    }

    companion object {
        fun assetsDir(context: Context) = File(context.filesDir, "assets")
    }
}
