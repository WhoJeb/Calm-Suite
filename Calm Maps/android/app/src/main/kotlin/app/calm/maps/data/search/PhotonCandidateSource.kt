package app.calm.maps.data.search

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Categories
import app.calm.maps.core.place.Place
import app.calm.maps.core.search.Candidate
import app.calm.maps.core.search.ParsedQuery
import app.calm.maps.core.search.SearchLayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * The online search layer: komoot's public Photon (ADR 0006 decision 2.3, ADR 0003 decision 4). Asked only after
 * typing pauses (the screen debounces: 400 ms, 3+ characters), with the search point as its `lat`/`lon` bias and
 * English names. A category query asks with Photon's own `osm_tag` filter, never the slang word.
 *
 * Fair use (photon.komoot.io, checked 2026-12-19): "You can use the API for your project, but please be fair -
 * extensive usage will be throttled", with no promise of availability. So: a plain User-Agent naming the app,
 * answers cached for the session, and no requests while the user is still typing.
 *
 * Network trouble throws [OnlineUnavailable]; search then shows own places only.
 */
class PhotonCandidateSource(
    private val baseUrl: String = BASE_URL,
    private val userAgent: String = USER_AGENT,
    private val get: suspend (url: String, userAgent: String) -> String = ::httpGet,
) : CandidateSource {
    private val cache = object : LinkedHashMap<String, List<Place>>(CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Place>>?) = size > CACHE_SIZE
    }

    override suspend fun find(query: ParsedQuery, searchPoint: LatLng): List<Candidate> {
        val url = searchUrl(query, searchPoint) ?: return emptyList()
        return fetch(url).map { Candidate(it, SearchLayer.ONLINE) }
    }

    override suspend fun near(point: LatLng, radiusMetres: Double): List<Place> =
        fetch(reverseUrl(point, radiusMetres)).filter { Geo.distanceMetres(point, it.point) <= radiusMetres }

    /** `…/api?q=…&lat=…&lon=…&lang=en&limit=15`, with `osm_tag` filters for a category query. Null for nothing to ask. */
    fun searchUrl(query: ParsedQuery, searchPoint: LatLng): String? {
        // A category ("servo") is asked with Photon's category filter and only the leftover words (a suburb) as
        // text: text like "Petrol station" only finds places named that way (24 servos vs 0 over Coburg).
        val categories = if (query.isCategorySearch && query.brands.isEmpty()) {
            query.categories.flatMap(PhotonJson::osmTagsFor).map { "osm." + it.replace(':', '.') }
        } else {
            emptyList()
        }
        val text = when {
            categories.isNotEmpty() -> query.words.joinToString(" ")
            // A brand ("maccas"): the brand's own name instead of the slang.
            query.brands.isNotEmpty() && !query.hasAddressParts -> (query.brands.take(1) + query.words).joinToString(" ")
            else -> query.raw
        }.trim()
        if (text.isEmpty() && categories.isEmpty()) return null
        return buildString {
            append(baseUrl).append("/api?")
            if (text.isNotEmpty()) append("q=").append(encode(text)).append('&')
            if (categories.isNotEmpty()) append("include=").append(encode(categories.joinToString(","))).append('&')
            append("lat=").append(coord(searchPoint.lat)).append("&lon=").append(coord(searchPoint.lng))
            append("&lang=en&limit=").append(LIMIT)
            // A category on its own ("servo") means near here: the bias alone doesn't keep it local (it once
            // found petrol stations in Myanmar), so box it in. With a suburb named, don't.
            if (categories.isNotEmpty() && query.words.isEmpty() && !query.hasAddressParts) {
                append("&bbox=").append(coord(searchPoint.lng - NEARBY_BOX_DEGREES)).append(',')
                    .append(coord(searchPoint.lat - NEARBY_BOX_DEGREES)).append(',')
                    .append(coord(searchPoint.lng + NEARBY_BOX_DEGREES)).append(',')
                    .append(coord(searchPoint.lat + NEARBY_BOX_DEGREES))
            }
        }
    }

    /** `…/reverse?lat=…&lon=…&lang=en&limit=5&radius=…` (Photon's radius is in kilometres). */
    fun reverseUrl(point: LatLng, radiusMetres: Double): String =
        "$baseUrl/reverse?lat=${coord(point.lat)}&lon=${coord(point.lng)}&lang=en&limit=$REVERSE_LIMIT" +
            "&radius=${String.format(Locale.ROOT, "%.3f", radiusMetres / 1000.0)}"

    private suspend fun fetch(url: String): List<Place> {
        synchronized(cache) { cache[url] }?.let { return it }
        val places = PhotonJson.parse(get(url, userAgent))
        synchronized(cache) { cache[url] = places }
        return places
    }

    companion object {
        const val BASE_URL = "https://photon.komoot.io"

        /** Names the app only; no personal details (Photon asks for fair use, not contact). */
        const val USER_AGENT = "CalmMaps/0.1 (Android)"

        const val LIMIT = 15

        /** Half the side of the box a nearby category search is kept to: about 25 km each way. */
        const val NEARBY_BOX_DEGREES = 0.25
        const val REVERSE_LIMIT = 5
        private const val CACHE_SIZE = 64
        private const val TIMEOUT_MS = 8_000

        private fun encode(s: String) = URLEncoder.encode(s, "UTF-8")
        private fun coord(d: Double) = String.format(Locale.ROOT, "%.5f", d)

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
