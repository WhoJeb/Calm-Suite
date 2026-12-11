package app.calm.calendar.sync

import app.calm.calendar.core.CalmJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A mutation as sent to POST /v1/sync/push. */
data class WireMutation(
    val mutationId: String,
    val entity: String,
    val id: String,
    val op: String,
    val baseVersion: Long,
    val fields: JsonObject?,
)

data class PushResult(val mutationId: String, val status: String, val row: JsonObject?, val error: String?)
data class PullChange(val entity: String, val row: JsonObject)
data class PullPage(val changes: List<PullChange>, val cursor: String, val hasMore: Boolean)
data class Registration(val deviceId: String, val token: String)

/** A non-2xx answer: `{"error": {"kind", "message"}}`. */
class HttpError(val code: Int, val kind: String, message: String) : IOException("$kind ($code): $message")

/** The wire contract of docs/sync-protocol.md. */
interface SyncApi {
    fun health(): Boolean
    fun register(name: String, platform: String, pairingCode: String): Registration
    fun push(token: String, mutations: List<WireMutation>): List<PushResult>
    fun pull(token: String, since: String, limit: Int = 500): PullPage
    /** POST /v1/devices/{id}/revoke. Returns the server's `revoked_at`. 401 means already revoked. */
    fun revoke(token: String, deviceId: String): String?
}

class HttpSyncApi(
    baseUrl: String,
    private val client: OkHttpClient = defaultClient(),
) : SyncApi {
    private val base = baseUrl.trim().trimEnd('/')
    private val jsonType = "application/json".toMediaType()

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private fun call(req: Request): JsonObject {
        client.newCall(req).execute().use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                val err = runCatching { CalmJson.parseToJsonElement(body).jsonObject["error"]!!.jsonObject }.getOrNull()
                throw HttpError(
                    res.code,
                    err?.get("kind")?.jsonPrimitive?.contentOrNull ?: if (res.code == 401) "unauthorized" else "server",
                    err?.get("message")?.jsonPrimitive?.contentOrNull ?: res.message,
                )
            }
            return try {
                CalmJson.parseToJsonElement(body).jsonObject
            } catch (e: Exception) {
                throw IOException("malformed response from server")
            }
        }
    }

    private fun url(path: String) = "$base$path".toHttpUrl()

    override fun health(): Boolean {
        val o = call(Request.Builder().url(url("/v1/health")).get().build())
        return o["ok"]?.jsonPrimitive?.boolean == true
    }

    override fun register(name: String, platform: String, pairingCode: String): Registration {
        val body = buildJsonObject {
            put("name", name); put("platform", platform); put("pairing_code", pairingCode)
        }
        val o = call(Request.Builder().url(url("/v1/devices")).post(body.toString().toRequestBody(jsonType)).build())
        return Registration(o["device_id"]!!.jsonPrimitive.content, o["token"]!!.jsonPrimitive.content)
    }

    override fun push(token: String, mutations: List<WireMutation>): List<PushResult> {
        val body = buildJsonObject {
            put("mutations", buildJsonArray {
                for (m in mutations) add(buildJsonObject {
                    put("mutation_id", m.mutationId); put("entity", m.entity); put("id", m.id)
                    put("op", m.op); put("base_version", m.baseVersion)
                    if (m.op == "upsert") put("fields", m.fields ?: JsonObject(emptyMap()))
                })
            })
        }
        val o = call(
            Request.Builder().url(url("/v1/sync/push")).header("Authorization", "Bearer $token")
                .post(body.toString().toRequestBody(jsonType)).build(),
        )
        return (o["results"] as? JsonArray ?: JsonArray(emptyList())).map {
            val r = it.jsonObject
            PushResult(
                mutationId = r["mutation_id"]?.jsonPrimitive?.contentOrNull ?: "",
                status = r["status"]?.jsonPrimitive?.contentOrNull ?: "",
                row = r["row"] as? JsonObject,
                error = (r["error"] as? JsonPrimitive)?.contentOrNull ?: r["error"]?.toString(),
            )
        }
    }

    override fun revoke(token: String, deviceId: String): String? {
        val u = url("/v1/devices").newBuilder().addPathSegment(deviceId).addPathSegment("revoke").build()
        val o = call(
            Request.Builder().url(u).header("Authorization", "Bearer $token")
                .post(ByteArray(0).toRequestBody(jsonType)).build(),
        )
        return o["revoked_at"]?.jsonPrimitive?.contentOrNull
    }

    override fun pull(token: String, since: String, limit: Int): PullPage {
        val u = url("/v1/sync/pull").newBuilder().addQueryParameter("since", since)
            .addQueryParameter("limit", limit.toString()).build()
        val o = call(Request.Builder().url(u).header("Authorization", "Bearer $token").get().build())
        val changes = (o["changes"]?.jsonArray ?: JsonArray(emptyList())).mapNotNull {
            val c = it.jsonObject
            val entity = c["entity"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val row = c["row"] as? JsonObject ?: return@mapNotNull null
            PullChange(entity, row)
        }
        return PullPage(
            changes = changes,
            cursor = o["cursor"]?.jsonPrimitive?.contentOrNull ?: since,
            hasMore = o["has_more"]?.jsonPrimitive?.contentOrNull == "true",
        )
    }
}
