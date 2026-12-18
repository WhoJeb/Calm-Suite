package app.calm.calendar.data

import android.content.Context
import android.os.Build
import android.util.Log
import app.calm.calendar.core.Calendar
import app.calm.calendar.core.EntityKind
import app.calm.calendar.core.Event
import app.calm.calendar.core.EventChanges
import app.calm.calendar.core.Override
import app.calm.calendar.core.Scope
import app.calm.calendar.core.Seed
import app.calm.calendar.core.SeriesEdit
import app.calm.calendar.core.Store
import app.calm.calendar.core.Undo
import app.calm.calendar.core.Writer
import app.calm.calendar.reminders.ReminderScheduler
import app.calm.calendar.sync.HttpSyncApi
import app.calm.calendar.sync.Keys
import app.calm.calendar.sync.LiveStream
import app.calm.calendar.sync.SyncEngine
import app.calm.calendar.sync.SyncOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

/** Everything the UI shows, loaded in one go (the data set is small). */
data class Snapshot(
    val calendars: List<Calendar> = emptyList(),
    val events: List<Event> = emptyList(),
    val overrides: List<Override> = emptyList(),
    val outboxCount: Int = 0,
    val serverUrl: String = Keys.DEFAULT_SERVER,
    val paired: Boolean = false,
    val lastSync: String? = null,
    val status: String? = null,
    val weekStartMonday: Boolean = true,
    val syncing: Boolean = false,
    /** False until the first load from the store (cold start). */
    val loaded: Boolean = false,
) {
    val liveCalendars get() = calendars.filter { it.isLive() }.sortedWith(compareBy({ it.sortOrder }, { it.name }))
    val hiddenIds get() = calendars.filter { it.hidden }.map { it.id }.toSet()
    fun calendar(id: String) = calendars.firstOrNull { it.id == id }
}

/** A request to open one occurrence's editor (from a reminder notification). */
data class OpenRequest(val eventId: String, val recurrenceId: String?, val date: LocalDate?)

/** App-wide data access: the only place UI code reaches the writer and sync. */
class Repository(private val context: Context, val store: Store) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val writer = Writer(store)
    private val syncMutex = Mutex()
    private var debounced: Job? = null
    private val _state = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = _state
    private val _openRequest = MutableStateFlow<OpenRequest?>(null)
    /** Set when a notification asks to open an occurrence; the UI clears it once handled. */
    val openRequest: StateFlow<OpenRequest?> = _openRequest
    fun requestOpen(r: OpenRequest?) { _openRequest.value = r }

    fun start() = scope.launch {
        Seed.install(store, LocalDate.now(), ZoneId.systemDefault())
        reload()
        ReminderScheduler.reschedule(context, this@Repository)
    }

    suspend fun reload() = withContext(Dispatchers.IO) {
        val s = Snapshot(
            calendars = store.all(EntityKind.CALENDAR).map { it as Calendar },
            events = store.all(EntityKind.EVENT).map { it as Event },
            overrides = store.all(EntityKind.OVERRIDE).map { it as Override },
            outboxCount = store.outboxCount(),
            serverUrl = store.getValue(Keys.SERVER_URL) ?: Keys.DEFAULT_SERVER,
            paired = store.getValue(Keys.TOKEN) != null,
            lastSync = store.getValue(Keys.LAST_SYNC),
            status = store.getValue(Keys.LAST_STATUS),
            weekStartMonday = store.getValue(Keys.WEEK_START) != "sunday",
            syncing = _state.value.syncing,
            loaded = true,
        )
        _state.value = s
    }

    private fun afterLocalChange() {
        scope.launch {
            reload()
            ReminderScheduler.reschedule(context, this@Repository)
        }
        debounced?.cancel()
        debounced = scope.launch { delay(3000); sync() }
    }

    // ---- writes (all through the writer) ----

    /**
     * One-step undo: every recorded write keeps the writer ops that take it back
     * (core/Undo.kt). A newer write replaces it; undo applies it once.
     */
    private var undoOps: List<Writer.Op>? = null
    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo

    /** Runs [block] in one transaction and remembers how to undo what it changed. */
    private fun <T> recorded(block: () -> T): T = store.transaction {
        val before = Undo.capture(store)
        val r = block()
        val ops = Undo.inverse(before, Undo.capture(store))
        undoOps = ops.ifEmpty { null }
        _canUndo.value = undoOps != null
        r
    }

    /** Undo the last recorded write (create, edit, move, delete). */
    suspend fun undo(): Result<Unit> = io {
        val ops = undoOps ?: error("Nothing to undo")
        undoOps = null
        _canUndo.value = false
        writer.applyLocal(ops)
        Unit
    }

    suspend fun createEvent(e: Event): Result<Event> = io {
        val prepared = SeriesEdit.prepareNew(e)
        recorded { writer.put(prepared) }
        prepared
    }

    suspend fun editEvent(series: Event, recurrenceId: String?, scope: Scope, changes: EventChanges): Result<Unit> = io {
        val ovs = store.all(EntityKind.OVERRIDE).map { it as Override }
        val plan = SeriesEdit.planEdit(series, ovs, recurrenceId, scope, changes)
        recorded { writer.applyLocal(plan.ops) }
        Unit
    }

    suspend fun deleteEvent(series: Event, recurrenceId: String?, scope: Scope): Result<Unit> = io {
        val ovs = store.all(EntityKind.OVERRIDE).map { it as Override }
        val plan = SeriesEdit.planDelete(series, ovs, recurrenceId, scope)
        recorded { writer.applyLocal(plan.ops) }
        Unit
    }

    // ---- calendars ----

    suspend fun putCalendar(c: Calendar): Result<Unit> = io { recorded { writer.put(c.copy(name = c.name.trim())) }; Unit }

    /** Deletes the calendar and (as their own mutations) its events and their overrides. */
    suspend fun deleteCalendar(id: String): Result<Unit> = io { recorded { writer.delete(EntityKind.CALENDAR, id) }; Unit }

    suspend fun setHidden(id: String, hidden: Boolean) = withContext(Dispatchers.IO) {
        writer.setCalendarHidden(id, hidden); reload()
        ReminderScheduler.reschedule(context, this@Repository)
    }

    private suspend fun <T> io(block: () -> T): Result<T> = withContext(Dispatchers.IO) {
        runCatching(block).also {
            if (it.isSuccess) afterLocalChange() else Log.w("CalmCalendar", "write failed", it.exceptionOrNull())
        }
    }

    // ---- settings ----

    /**
     * Switch to another server. A pairing belongs to one server, so if this phone is paired it is
     * unpaired first (revoked on the old server, best effort); the user then pairs with the new one.
     * Returns true when an existing pairing was dropped.
     */
    suspend fun setServerUrl(url: String): Boolean = withContext(Dispatchers.IO) {
        val clean = url.trim().trimEnd('/')
        var dropped = false
        if (clean != (store.getValue(Keys.SERVER_URL) ?: Keys.DEFAULT_SERVER)) {
            if (store.getValue(Keys.TOKEN) != null) {
                stopLive()
                syncMutex.withLock { engine().unpair() }
                dropped = true
            }
            store.setValue(Keys.SERVER_URL, clean)
        }
        reload()
        dropped
    }

    suspend fun setWeekStart(monday: Boolean) = withContext(Dispatchers.IO) {
        store.setValue(Keys.WEEK_START, if (monday) "monday" else "sunday"); reload()
    }

    private fun engine(): SyncEngine {
        val url = store.getValue(Keys.SERVER_URL) ?: Keys.DEFAULT_SERVER
        return SyncEngine(store, writer, HttpSyncApi(url), log = { Log.i("CalmSync", it) })
    }

    suspend fun pair(code: String): SyncOutcome = withContext(Dispatchers.IO) {
        val name = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
        val r = engine().pair(name, code)
        reload()
        if (r is SyncOutcome.Ok) { sync(); startLive() }
        r
    }

    /** Revokes this phone on the server (best effort), then forgets the token. */
    suspend fun unpair(): SyncEngine.Unpaired = withContext(Dispatchers.IO) {
        stopLive()
        val r = syncMutex.withLock { engine().unpair() }
        Log.i("CalmSync", "unpair: $r")
        reload()
        r
    }

    // ---- live updates (foreground only) ----

    private val liveLock = Any()
    private var live: Job? = null
    private var foreground = false
    private var nudged: Job? = null

    /** Called by the process lifecycle: hold the SSE stream only while the app is visible. */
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
        nudged = scope.launch { delay(500); Log.i("CalmLive", "pulling after nudge"); sync() }
    }

    /** One sync round; concurrent callers wait for the running one. */
    suspend fun sync(): SyncOutcome = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            _state.value = _state.value.copy(syncing = true)
            val r = try { engine().sync() } catch (t: Throwable) { SyncOutcome.Failed(t.toString()) }
            Log.i("CalmSync", "sync: $r")
            _state.value = _state.value.copy(syncing = false)
            reload()
            ReminderScheduler.reschedule(context, this@Repository)
            r
        }
    }

    fun syncSoon() { scope.launch { sync() } }

    /** Debug-build test hook (see MainActivity.handleDebug). */
    suspend fun debugCommand(cmd: Map<String, String>) = withContext(Dispatchers.IO) {
        Log.i("CalmDebug", "command: ${cmd.keys}")
        cmd["calm_server_url"]?.let { setServerUrl(it) }
        cmd["calm_pair"]?.let { Log.i("CalmDebug", "pair: ${pair(it)}") }
        cmd["calm_quick_add"]?.let { text ->
            val cals = store.all(EntityKind.CALENDAR).map { it as Calendar }.filter { it.isLive() }
            val p = app.calm.calendar.core.QuickAdd.parse(text, LocalDate.now(), cals.map { app.calm.calendar.core.QuickAdd.Tag(it.id, it.name) })
            val cal = cals.firstOrNull { it.id == p.calendarId } ?: cals.first()
            val zone = ZoneId.systemDefault()
            val e = Event(
                id = java.util.UUID.randomUUID().toString(), calendarId = cal.id, title = p.title, location = p.location,
                allDay = p.allDay,
                start = if (p.allDay) p.date.toString() else app.calm.calendar.core.Time.formatNaive(p.date.atTime(p.start), false),
                end = if (p.allDay) p.endDate.toString() else app.calm.calendar.core.Time.formatNaive(p.endDate.atTime(p.end), false),
                timezone = if (p.allDay) null else zone.id, rrule = p.rrule,
            )
            Log.i("CalmDebug", "quick add ${e.title}: ${createEvent(e)}")
        }
        val from = cmd["calm_edit_from"]
        val to = cmd["calm_edit_to"]
        if (from != null && to != null) {
            val e = store.all(EntityKind.EVENT).map { it as Event }.firstOrNull { it.isLive() && it.title == from }
            if (e != null) Log.i("CalmDebug", "edit: ${editEvent(e, null, Scope.ALL, EventChanges(title = to))}")
            else Log.i("CalmDebug", "edit: no event titled $from")
        }
        if (cmd.containsKey("calm_sync")) Log.i("CalmDebug", "sync: ${sync()}")
        if (cmd.containsKey("calm_notify_test")) {
            // Post the next reminder's notification now (to test where tapping it leads).
            val a = app.calm.calendar.core.ReminderPlan.compute(
                store.all(EntityKind.EVENT).map { it as Event }, store.all(EntityKind.OVERRIDE).map { it as Override },
                java.time.Instant.now(), ZoneId.systemDefault(),
            ).firstOrNull()
            if (a != null) {
                app.calm.calendar.reminders.ReminderReceiver().onReceive(context, ReminderScheduler.alarmIntent(context, a))
                Log.i("CalmDebug", "notified: ${a.title} ${a.eventId} ${a.recurrenceId}")
            } else Log.i("CalmDebug", "notify: no upcoming reminder")
        }
        if (cmd.containsKey("calm_unpair")) Log.i("CalmDebug", "unpair: ${unpair()}")
    }
}
