package app.calm.maps.data.osmnotes

import android.content.Context
import android.content.SharedPreferences
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Clock
import java.util.UUID
import java.util.concurrent.TimeUnit

/** What happened to a report the user sent. */
sealed interface SendOutcome {
    /** Posted: [url] is the note's public page. */
    data class Sent(val url: String) : SendOutcome

    /** No signal (or OpenStreetMap busy): kept on the phone and sent when it can be. */
    data object Queued : SendOutcome

    /** OpenStreetMap won't take it; [reason] in words. */
    data class Refused(val reason: String) : SendOutcome
}

/** Where the waiting notes are kept between app runs: one JSON string. */
interface OutboxStore {
    fun read(): String?
    fun write(json: String)
}

class PrefsOutboxStore(private val prefs: SharedPreferences) : OutboxStore {
    override fun read(): String? = prefs.getString(KEY, null)
    override fun write(json: String) {
        prefs.edit().putString(KEY, json).apply()
    }

    private companion object {
        const val KEY = "outbox"
    }
}

/**
 * Reports to OpenStreetMap (spec "Report a problem to OpenStreetMap"): posts a note at once when it can, else keeps it
 * on the phone and [schedule]s a send for when there's signal. Notes OpenStreetMap refuses are dropped (it said why at
 * the time, or the user wasn't waiting); notes it took are remembered by id and link, the last [SENT_KEPT].
 */
class OsmNoteOutbox(
    private val api: OsmNotesApi,
    private val store: OutboxStore,
    private val clock: Clock,
    private val schedule: () -> Unit,
) {
    @Serializable
    private data class Saved(val pending: List<OsmNoteDraft> = emptyList(), val sent: List<SentOsmNote> = emptyList())

    private val lock = Mutex()
    private var saved: Saved = load()
    private val pendingFlow = MutableStateFlow(saved.pending)
    private val sentFlow = MutableStateFlow(saved.sent)

    /** Notes waiting for signal, oldest first. */
    val pending: StateFlow<List<OsmNoteDraft>> = pendingFlow.asStateFlow()

    /** Notes OpenStreetMap took, newest first. */
    val sent: StateFlow<List<SentOsmNote>> = sentFlow.asStateFlow()

    /** A new note at ([lat], [lon]) saying [text]. */
    fun draft(lat: Double, lon: Double, text: String) =
        OsmNoteDraft(UUID.randomUUID().toString(), lat, lon, text, clock.millis())

    /** Posts [note] now, or keeps it for later. */
    suspend fun send(note: OsmNoteDraft): SendOutcome = lock.withLock {
        when (val result = api.post(note)) {
            is PostResult.Posted -> {
                remember(note, result)
                SendOutcome.Sent(result.url)
            }
            is PostResult.Retry -> {
                update(saved.copy(pending = saved.pending.filter { it.id != note.id } + note))
                schedule()
                SendOutcome.Queued
            }
            is PostResult.Refused -> SendOutcome.Refused(result.reason)
        }
    }

    /** Tries every waiting note, oldest first. True when none are left waiting. */
    suspend fun sendPending(): Boolean = lock.withLock {
        for (note in saved.pending) {
            when (val result = api.post(note)) {
                is PostResult.Posted -> remember(note, result)
                is PostResult.Refused -> update(saved.copy(pending = saved.pending - note))
                is PostResult.Retry -> return@withLock false // still no signal: leave the rest for next time
            }
        }
        saved.pending.isEmpty()
    }

    private fun remember(note: OsmNoteDraft, posted: PostResult.Posted) {
        val sent = (listOf(SentOsmNote(posted.noteId, posted.url, clock.millis())) + saved.sent).take(SENT_KEPT)
        update(Saved(pending = saved.pending.filter { it.id != note.id }, sent = sent))
    }

    private fun update(next: Saved) {
        saved = next
        store.write(json.encodeToString(Saved.serializer(), next))
        pendingFlow.value = next.pending
        sentFlow.value = next.sent
    }

    private fun load(): Saved = store.read()?.let { runCatching { json.decodeFromString(Saved.serializer(), it) }.getOrNull() } ?: Saved()

    companion object {
        const val SENT_KEPT = 20
        private val json = Json { ignoreUnknownKeys = true }
    }
}

/** Sends the waiting notes once the phone has signal; WorkManager runs it again with backoff while they still wait. */
class OsmNoteSendWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        if (OsmNotes.get(applicationContext).sendPending()) Result.success() else Result.retry()

    companion object {
        const val WORK_NAME = "calm-maps-osm-notes"
    }
}

/** The app's one outbox, posting through the real OpenStreetMap API. */
object OsmNotes {
    @Volatile private var shared: OsmNoteOutbox? = null

    fun get(context: Context): OsmNoteOutbox = shared ?: synchronized(this) {
        shared ?: run {
            val app = context.applicationContext
            OsmNoteOutbox(
                api = HttpOsmNotesApi(),
                store = PrefsOutboxStore(app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)),
                clock = Clock.systemUTC(),
                schedule = { scheduleSend(app) },
            )
        }.also { shared = it }
    }

    private fun scheduleSend(app: Context) {
        val request = OneTimeWorkRequestBuilder<OsmNoteSendWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork(OsmNoteSendWorker.WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    private const val PREFS_NAME = "calm_maps_osm_notes"
}
