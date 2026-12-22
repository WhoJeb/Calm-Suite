package app.calm.maps.data.osmnotes

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** How posting a note went. */
sealed interface PostResult {
    /** OpenStreetMap has it: [noteId] and its public page [url]. */
    data class Posted(val noteId: Long, val url: String) : PostResult

    /** No signal, a timeout, too many requests or a server fault: keep it and try later. */
    data class Retry(val reason: String) : PostResult

    /** OpenStreetMap won't take it (for example a moderation zone, where anonymous notes aren't allowed). */
    data class Refused(val code: Int, val reason: String) : PostResult
}

/** Posts one anonymous note. The app's only way to write to OpenStreetMap; tests use a fake, never the real one. */
fun interface OsmNotesApi {
    suspend fun post(note: OsmNoteDraft): PostResult
}

/**
 * [OsmNotesApi] over OpenStreetMap's API 0.6 (wiki.openstreetmap.org/wiki/API_v0.6, "Create a new note", read
 * 2026-12-19): `POST /api/0.6/notes.json` with `lat`, `lon` and `text`, no sign-in. Anonymous notes are allowed;
 * 403 means the spot is in a moderation zone, where only signed-in users may add notes; 400 means no text.
 *
 * Every call publishes a public note, so nothing constructs this but [OsmNotes.get] on the phone.
 */
class HttpOsmNotesApi(private val apiBase: String = API_BASE) : OsmNotesApi {
    override suspend fun post(note: OsmNoteDraft): PostResult = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("lat", note.lat)
            put("lon", note.lon)
            put("text", note.text)
        }.toString()
        val connection = try {
            URL("$apiBase/api/0.6/notes.json").openConnection() as HttpURLConnection
        } catch (e: IOException) {
            return@withContext PostResult.Retry(e.message ?: "Can't reach OpenStreetMap")
        }
        try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            connection.outputStream.use { it.write(body.toByteArray()) }
            val code = connection.responseCode
            if (code in 200..299) {
                val text = connection.inputStream.bufferedReader().use { it.readText() }
                val id = noteId(text) ?: return@withContext PostResult.Retry("OpenStreetMap's answer had no note id")
                PostResult.Posted(id, noteUrl(id))
            } else {
                val message = connection.errorStream?.bufferedReader()?.use { it.readText() }?.take(200).orEmpty()
                classify(code, message)
            }
        } catch (e: IOException) {
            PostResult.Retry(e.message ?: "Can't reach OpenStreetMap")
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        const val API_BASE = "https://api.openstreetmap.org"
        private const val TIMEOUT_MS = 15_000
        private const val USER_AGENT = "CalmMaps/0.1 (personal maps app; Android)"

        fun noteUrl(id: Long) = "https://www.openstreetmap.org/note/$id"

        /** The note id from the JSON answer: a GeoJSON Feature with `properties.id`. */
        fun noteId(json: String): Long? = runCatching {
            Json.parseToJsonElement(json).jsonObject["properties"]?.let { it as? JsonObject }?.get("id")?.jsonPrimitive?.longOrNull
        }.getOrNull()

        /** Too many requests and server faults are worth another go later; other refusals aren't. */
        fun classify(code: Int, message: String): PostResult = when {
            code == 408 || code == 429 || code >= 500 -> PostResult.Retry("OpenStreetMap answered $code")
            code == 403 -> PostResult.Refused(code, "OpenStreetMap only takes notes from signed-in mappers here")
            else -> PostResult.Refused(code, message.ifBlank { "OpenStreetMap answered $code" })
        }
    }
}
