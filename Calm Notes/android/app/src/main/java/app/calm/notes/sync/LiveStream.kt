package app.calm.notes.sync

// Copied from Calm Calendar's sync/LiveStream.kt (same server, same SSE shape:
// `event: changed`, `data: {"cursor": N}`); only the path is the notes stream,
// /v1/notes/sync/stream. Kept as a copy rather than a shared library because the
// two apps are built separately and this file is small and stable.

import app.calm.notes.core.NotesJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** One dispatched Server-Sent Event. */
data class SseEvent(val event: String, val data: String)

/**
 * A minimal SSE line parser (WHATWG rules that matter here): `:` lines are
 * comments (pings), `event:` sets the type, `data:` lines are joined with `\n`,
 * and a blank line dispatches. Events with no data are dropped.
 */
class SseParser {
    private var event = ""
    private val data = StringBuilder()
    private var hasData = false

    /** Feed one line (without its line ending). Returns an event when a blank line completes one. */
    fun line(raw: String): SseEvent? {
        if (raw.isEmpty()) {
            val out = if (hasData) SseEvent(event.ifEmpty { "message" }, data.toString()) else null
            event = ""; data.setLength(0); hasData = false
            return out
        }
        if (raw.startsWith(":")) return null
        val colon = raw.indexOf(':')
        val field = if (colon < 0) raw else raw.substring(0, colon)
        var value = if (colon < 0) "" else raw.substring(colon + 1)
        if (value.startsWith(" ")) value = value.substring(1)
        when (field) {
            "event" -> event = value
            "data" -> { if (hasData) data.append('\n'); data.append(value); hasData = true }
        }
        return null
    }
}

/** Exponential reconnect delay: 1 s, 2 s, 4 s … capped at 60 s; reset after a good connection. */
class Backoff(private val minMs: Long = 1_000, private val maxMs: Long = 60_000) {
    private var next = minMs
    fun next(): Long = next.also { next = (next * 2).coerceAtMost(maxMs) }
    fun reset() { next = minMs }
}

/**
 * Holds `GET /v1/notes/sync/stream` open while the app is in the foreground and calls
 * [onNudge] when the server reports a cursor newer than the stored one, and once
 * after each reconnect (changes may have been missed while disconnected).
 * Reconnects with [Backoff]; returns when unpaired or the token is refused (401).
 * Cancel the coroutine to stop it (the open call is cancelled with it).
 */
class LiveStream(
    private val config: () -> Pair<String, String>?, // (base URL, token), null when unpaired
    private val storedCursor: () -> String?,
    private val onNudge: () -> Unit,
    private val client: OkHttpClient = defaultClient(),
    private val backoff: Backoff = Backoff(),
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val log: (String) -> Unit = {},
) {
    companion object {
        /** Pings arrive every 25 s, so a 60 s read timeout spots a dead connection. */
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()

        /** Cursors are opaque strings; the server's are integers, so compare numerically when we can. */
        fun isNewer(incoming: String, stored: String?): Boolean {
            if (stored == null) return true
            val a = incoming.toLongOrNull()
            val b = stored.toLongOrNull()
            return if (a != null && b != null) a > b else incoming != stored
        }
    }

    private enum class End { DROPPED, UNAUTHORIZED }

    suspend fun run() {
        var connectedBefore = false
        while (currentCoroutineContext().isActive) {
            val cfg = withContext(Dispatchers.IO) { config() }
            if (cfg == null) { log("live: not paired, not connecting"); return }
            val end = connectOnce(cfg.first, cfg.second) {
                log("live: connected")
                backoff.reset()
                if (connectedBefore) onNudge()
                connectedBefore = true
            }
            if (end == End.UNAUTHORIZED) { log("live: token refused, stopping"); return }
            val wait = backoff.next()
            log("live: disconnected, retrying in ${wait}ms")
            sleep(wait)
        }
    }

    private suspend fun connectOnce(base: String, token: String, onOpen: () -> Unit): End = withContext(Dispatchers.IO) {
        val url = try { "${base.trim().trimEnd('/')}/v1/notes/sync/stream".toHttpUrl() } catch (e: IllegalArgumentException) {
            log("live: bad server URL"); return@withContext End.DROPPED
        }
        val call = client.newCall(
            Request.Builder().url(url).header("Authorization", "Bearer $token").header("Accept", "text/event-stream").get().build(),
        )
        val cancelOnStop = coroutineContext.job.invokeOnCompletion { call.cancel() }
        try {
            call.execute().use { res ->
                if (res.code == 401) return@withContext End.UNAUTHORIZED
                if (!res.isSuccessful) { log("live: HTTP ${res.code}"); return@withContext End.DROPPED }
                onOpen()
                val source = res.body!!.source()
                val parser = SseParser()
                while (true) {
                    ensureActive()
                    val line = source.readUtf8Line() ?: break
                    val ev = parser.line(line) ?: continue
                    if (ev.event != "changed") continue
                    val cursor = runCatching {
                        NotesJson.parseToJsonElement(ev.data).jsonObject["cursor"]?.jsonPrimitive?.contentOrNull
                    }.getOrNull() ?: continue
                    if (isNewer(cursor, storedCursor())) { log("live: changed, cursor $cursor"); onNudge() }
                }
                End.DROPPED
            }
        } catch (e: IOException) {
            ensureActive() // cancelled → CancellationException, not a reconnect
            log("live: $e")
            End.DROPPED
        } finally {
            cancelOnStop.dispose()
        }
    }
}
