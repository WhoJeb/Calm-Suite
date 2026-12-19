package app.calm.maps.data.alongroute

import app.calm.maps.core.offline.Bbox
import app.calm.maps.core.place.Place
import app.calm.maps.core.search.ParsedQuery
import app.calm.maps.data.search.OnlineUnavailable
import app.calm.maps.data.search.PhotonCandidateSource
import app.calm.maps.data.search.PhotonJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * Photon asked for one box of the road ahead at a time (search along the route, outside city downloads).
 *
 * A category ("servo", "toilets") is asked with Photon's category filter, `include=osm.amenity.fuel`, and no text:
 * Photon accepts that ("q parameter is required when no include categories are specified") and returns every
 * matching OSM object in the box, where a text search for "Petrol station" found none (tried 2026-12-19 over Coburg:
 * 24 servos against 0). Anything else is asked as typed. Both are boxed with `bbox`.
 *
 * Fair use (photon.komoot.io: "please be fair - extensive usage will be throttled"): the caller asks a few boxes per
 * search, answers are cached by URL for the session, and requests go one at a time at least [MIN_GAP_MS] apart.
 */
class PhotonAlongRoute(
    private val baseUrl: String = PhotonCandidateSource.BASE_URL,
    private val userAgent: String = PhotonCandidateSource.USER_AGENT,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val get: suspend (url: String, userAgent: String) -> String = ::httpGet,
) {
    private val cache = object : LinkedHashMap<String, List<Place>>(CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Place>>?) = size > CACHE_SIZE
    }
    private val turn = Mutex()
    private var lastRequestAt = Long.MIN_VALUE / 2

    /** The request for [query] inside [box]; null when there is nothing to ask. */
    fun url(query: ParsedQuery, box: Bbox): String? {
        val categories = if (query.isCategorySearch && query.brands.isEmpty()) {
            query.categories.flatMap(PhotonJson::osmTagsFor).map { "osm." + it.replace(':', '.') }
        } else {
            emptyList()
        }
        val text = when {
            categories.isNotEmpty() -> query.words.filter { !query.isOptional(it) }.joinToString(" ")
            query.brands.isNotEmpty() && !query.hasAddressParts -> (query.brands.take(1) + query.words).joinToString(" ")
            else -> query.raw
        }.trim()
        if (text.isEmpty() && categories.isEmpty()) return null
        return buildString {
            append(baseUrl).append("/api?")
            if (text.isNotEmpty()) append("q=").append(encode(text)).append('&')
            if (categories.isNotEmpty()) append("include=").append(encode(categories.joinToString(","))).append('&')
            append("bbox=").append(coord(box.west)).append(',').append(coord(box.south)).append(',')
                .append(coord(box.east)).append(',').append(coord(box.north))
            append("&lang=en&limit=").append(LIMIT)
        }
    }

    /** Places for [query] in [box]. Throws [OnlineUnavailable] without signal. */
    suspend fun find(query: ParsedQuery, box: Bbox): List<Place> {
        val url = url(query, box) ?: return emptyList()
        synchronized(cache) { cache[url] }?.let { return it }
        val places = turn.withLock {
            synchronized(cache) { cache[url] }?.let { return@withLock it }
            val wait = lastRequestAt + MIN_GAP_MS - nowMillis()
            if (wait > 0) delay(wait)
            lastRequestAt = nowMillis()
            PhotonJson.parse(get(url, userAgent)).also { synchronized(cache) { cache[url] = it } }
        }
        return places
    }

    companion object {
        /** One for the app, so the cache and the spacing between requests are shared. */
        val shared: PhotonAlongRoute by lazy { PhotonAlongRoute() }

        const val LIMIT = 50
        const val MIN_GAP_MS = 1_000L
        private const val CACHE_SIZE = 64
        private const val TIMEOUT_MS = 8_000

        private fun encode(s: String) = URLEncoder.encode(s, "UTF-8")
        private fun coord(d: Double) = String.format(Locale.ROOT, "%.4f", d)

        private suspend fun httpGet(url: String, userAgent: String): String = withContext(Dispatchers.IO) {
            val connection = try {
                URL(url).openConnection() as HttpURLConnection
            } catch (e: IOException) {
                throw OnlineUnavailable("Can't reach Photon", e)
            }
            try {
                connection.connectTimeout = TIMEOUT_MS
                connection.readTimeout = TIMEOUT_MS
                connection.setRequestProperty("User-Agent", userAgent)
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
