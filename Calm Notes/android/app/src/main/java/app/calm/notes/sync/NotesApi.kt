package app.calm.notes.sync

import app.calm.notes.core.NotesJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** One answer to a pushed mutation (spec §9). */
data class PushResult(
    val mutationId: String,
    /** applied | merged | duplicate | restored | ignored_deleted | rejected */
    val status: String,
    val row: JsonObject?,
    val error: String?,
    /** Rows the server changed besides this one (cascades, restores, conflict copies, home fixes). */
    val extraRows: List<Change>,
)

data class Change(val table: String, val row: JsonObject)
data class PullPage(val changes: List<Change>, val cursor: String, val hasMore: Boolean)
data class Registration(val deviceId: String, val token: String)

/** A non-2xx answer: `{"error": {"kind", "message"}}`. */
class HttpError(val code: Int, val kind: String, message: String) : IOException("$kind ($code): $message")

/**
 * The HTTP calls of spec §9, nothing else (no database access here, so the
 * sync engine can be tested against a fake server):
 *
 * - `POST /v1/devices` pairing, the same pairing code flow as Calm Calendar and Calm Time
 * - `POST /v1/devices/{id}/revoke` unpairing
 * - `POST /v1/notes/sync/push`, `GET /v1/notes/sync/pull`
 * - `PUT` / `GET /v1/notes/assets/{sha256}`
 */
interface NotesApi {
    fun register(name: String, platform: String, pairingCode: String): Registration
    fun revoke(token: String, deviceId: String)
    fun push(token: String, mutations: List<JsonObject>): List<PushResult>
    fun pull(token: String, since: String, limit: Int = 500): PullPage
    fun putAsset(token: String, sha256: String, mime: String, bytes: ByteArray)
    fun getAsset(token: String, sha256: String): ByteArray
}

class HttpNotesApi(baseUrl: String, private val client: OkHttpClient = defaultClient()) : NotesApi {
    private val base = baseUrl.trim().trimEnd('/')
    private val jsonType = "application/json".toMediaType()

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS) // pictures can be large
            .build()
    }

    private fun url(path: String) = try { "$base$path".toHttpUrl() } catch (e: IllegalArgumentException) { throw IOException("bad server address $base") }

    private fun send(req: Request): ByteArray {
        client.newCall(req).execute().use { res ->
            val body = res.body?.bytes() ?: ByteArray(0)
            if (!res.isSuccessful) {
                val err = runCatching { NotesJson.parseToJsonElement(String(body)).jsonObject["error"]!!.jsonObject }.getOrNull()
                throw HttpError(
                    res.code,
                    err?.get("kind")?.jsonPrimitive?.contentOrNull ?: if (res.code == 401) "unauthorized" else "server",
                    err?.get("message")?.jsonPrimitive?.contentOrNull ?: res.message,
                )
            }
            return body
        }
    }

    private fun json(req: Request): JsonObject = try {
        NotesJson.parseToJsonElement(String(send(req))).jsonObject
    } catch (e: IOException) {
        throw e
    } catch (e: Exception) {
        throw IOException("malformed response from server")
    }

    private fun authed(token: String, b: Request.Builder) = b.header("Authorization", "Bearer $token")

    override fun register(name: String, platform: String, pairingCode: String): Registration {
        val body = buildJsonObject { put("name", name); put("platform", platform); put("pairing_code", pairingCode) }
        val o = json(Request.Builder().url(url("/v1/devices")).post(body.toString().toRequestBody(jsonType)).build())
        return Registration(o["device_id"]!!.jsonPrimitive.content, o["token"]!!.jsonPrimitive.content)
    }

    override fun revoke(token: String, deviceId: String) {
        val u = url("/v1/devices").newBuilder().addPathSegment(deviceId).addPathSegment("revoke").build()
        send(authed(token, Request.Builder().url(u)).post(ByteArray(0).toRequestBody(jsonType)).build())
    }

    override fun push(token: String, mutations: List<JsonObject>): List<PushResult> {
        val body = JsonObject(mapOf("mutations" to JsonArray(mutations)))
        val o = json(authed(token, Request.Builder().url(url("/v1/notes/sync/push"))).post(body.toString().toRequestBody(jsonType)).build())
        return (o["results"] as? JsonArray ?: JsonArray(emptyList())).map {
            val r = it.jsonObject
            PushResult(
                mutationId = r["mutation_id"]?.jsonPrimitive?.contentOrNull ?: "",
                status = r["status"]?.jsonPrimitive?.contentOrNull ?: "",
                row = r["row"] as? JsonObject,
                error = (r["error"] as? JsonPrimitive)?.contentOrNull ?: (r["error"] as? JsonObject)?.toString(),
                extraRows = changes(r["extra_rows"]),
            )
        }
    }

    private fun changes(e: JsonElement?): List<Change> = (e as? JsonArray ?: JsonArray(emptyList())).mapNotNull {
        val c = it as? JsonObject ?: return@mapNotNull null
        Change(c["table"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null, c["row"] as? JsonObject ?: return@mapNotNull null)
    }

    override fun pull(token: String, since: String, limit: Int): PullPage {
        val u = url("/v1/notes/sync/pull").newBuilder().addQueryParameter("since", since).addQueryParameter("limit", limit.toString()).build()
        val o = json(authed(token, Request.Builder().url(u)).get().build())
        return PullPage(
            changes = changes(o["changes"]),
            cursor = o["cursor"]?.jsonPrimitive?.contentOrNull ?: since,
            hasMore = o["has_more"]?.jsonPrimitive?.contentOrNull == "true",
        )
    }

    override fun putAsset(token: String, sha256: String, mime: String, bytes: ByteArray) {
        val u = url("/v1/notes/assets/$sha256")
        send(authed(token, Request.Builder().url(u)).put(bytes.toRequestBody(mime.toMediaTypeOrNull() ?: "application/octet-stream".toMediaType())).build())
    }

    override fun getAsset(token: String, sha256: String): ByteArray =
        send(authed(token, Request.Builder().url(url("/v1/notes/assets/$sha256"))).get().build())
}
