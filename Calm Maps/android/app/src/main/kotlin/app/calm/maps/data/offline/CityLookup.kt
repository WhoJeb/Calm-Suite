package app.calm.maps.data.offline

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.offline.Bbox
import app.calm.maps.data.search.OnlineUnavailable
import app.calm.maps.data.search.PhotonCandidateSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** A place that can be downloaded: its name, where it is, and the area to cut. */
data class CityCandidate(val name: String, val detail: String, val center: LatLng, val area: Bbox)

/**
 * Finds a city, region or state by name for "Add a city", on the same Photon service as online search
 * ([PhotonCandidateSource]'s host and User-Agent, the same fair use). Unlike search it asks only for areas (cities,
 * counties, states, districts) and keeps Photon's `extent`, the place's bounding box. A place without one gets a
 * box of a size that suits its kind. [at] names the town a point is in the same way, for "Suggested".
 */
class CityLookup(
    private val get: suspend (url: String) -> String = ::httpGet,
) {
    suspend fun find(name: String): List<CityCandidate> {
        val q = name.trim()
        if (q.length < 2) return emptyList()
        val url = buildString {
            append(PhotonCandidateSource.BASE_URL).append("/api?q=").append(URLEncoder.encode(q, "UTF-8"))
            append("&lang=en&limit=").append(LIMIT)
            for (layer in LAYERS) append("&layer=").append(layer)
        }
        return parse(get(url))
    }

    /** The town or city [point] is in or nearest (within [REVERSE_RADIUS_KM]), with its box; null if there's none. */
    suspend fun at(point: LatLng): CityCandidate? {
        val url = buildString {
            append(PhotonCandidateSource.BASE_URL).append("/reverse?lat=").append(coord(point.lat)).append("&lon=").append(coord(point.lng))
            append("&lang=en&limit=1&radius=").append(REVERSE_RADIUS_KM)
            for (layer in REVERSE_LAYERS) append("&layer=").append(layer)
        }
        return parse(get(url)).firstOrNull()
    }

    companion object {
        private const val LIMIT = 8
        private val LAYERS = listOf("city", "county", "state", "district", "locality")

        /** A reverse lookup asks for towns and cities (Photon files towns and villages as `city`), then counties. */
        private val REVERSE_LAYERS = listOf("city", "county")
        const val REVERSE_RADIUS_KM = 30

        private fun coord(v: Double) = String.format(java.util.Locale.ROOT, "%.4f", v)
        private const val TIMEOUT_MS = 8_000

        /** Box sizes (metres each way) for places Photon gives no extent for. */
        private fun radiusFor(type: String?): Double = when (type) {
            "state" -> 200_000.0
            "county" -> 40_000.0
            "city" -> 15_000.0
            "district", "locality" -> 4_000.0
            else -> 10_000.0
        }

        fun parse(body: String): List<CityCandidate> {
            val features = Json.parseToJsonElement(body).jsonObject["features"]?.jsonArray ?: return emptyList()
            return features.mapNotNull { f ->
                val obj = f.jsonObject
                val p = obj["properties"]?.jsonObject ?: return@mapNotNull null
                val name = p.text("name") ?: return@mapNotNull null
                val coords = obj["geometry"]?.jsonObject?.get("coordinates")?.jsonArray ?: return@mapNotNull null
                val center = LatLng.orNull(
                    coords.getOrNull(1)?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null,
                    coords.getOrNull(0)?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null,
                ) ?: return@mapNotNull null
                val area = extent(p) ?: Bbox.around(center, radiusFor(p.text("type")))
                val detail = listOfNotNull(p.text("state")?.takeIf { it != name }, p.text("country")?.takeIf { it != name }).joinToString(", ")
                CityCandidate(name, detail, center, area)
            }
        }

        /** Photon's `extent` is `[west, north, east, south]`; take min and max so either order works. */
        private fun extent(p: JsonObject): Bbox? {
            val e = p["extent"]?.jsonArray?.mapNotNull { it.jsonPrimitive.doubleOrNull } ?: return null
            if (e.size != 4) return null
            return runCatching { Bbox(minOf(e[0], e[2]), minOf(e[1], e[3]), maxOf(e[0], e[2]), maxOf(e[1], e[3])) }.getOrNull()
        }

        private fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }

        private suspend fun httpGet(url: String): String = withContext(Dispatchers.IO) {
            val connection = try {
                URL(url).openConnection() as HttpURLConnection
            } catch (e: IOException) {
                throw OnlineUnavailable("Can't reach Photon", e)
            }
            try {
                connection.connectTimeout = TIMEOUT_MS
                connection.readTimeout = TIMEOUT_MS
                connection.setRequestProperty("User-Agent", PhotonCandidateSource.USER_AGENT)
                connection.setRequestProperty("Accept", "application/json")
                val code = connection.responseCode
                if (code !in 200..299) throw OnlineUnavailable("Photon answered $code")
                connection.inputStream.bufferedReader().use { it.readText() }
            } catch (e: IOException) {
                throw OnlineUnavailable("Can't reach Photon", e)
            } finally {
                connection.disconnect()
            }
        }
    }
}
