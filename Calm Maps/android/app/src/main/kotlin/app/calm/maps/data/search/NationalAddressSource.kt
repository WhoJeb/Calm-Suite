package app.calm.maps.data.search

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.search.Candidate
import app.calm.maps.core.search.ParsedQuery
import app.calm.maps.core.search.SearchLayer
import app.calm.maps.core.search.StreetTypes
import app.calm.maps.data.index.IndexText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
import java.util.Locale

/**
 * Every Australian street address, online (ADR 0006 amendment 2026-12-22): G-NAF as the Digital Atlas of Australia's
 * free "National Address Points" service (Geoscience Australia, CC BY 4.0, no key). It is what makes the state address
 * download optional: Photon only knows the houses OpenStreetMap has.
 *
 * Asked only for a typed house number and street. The service answers exact numbers and names in about 0.2 s but takes
 * 10 s or more over anything looser (measured 2026-12-22), so a query is always an exact number and street name with
 * either a suburb (found anywhere in Australia), a postcode, or a box around the search point.
 */
class NationalAddressSource(private val get: suspend (url: String) -> String = ::httpGet) : CandidateSource {

    override suspend fun find(query: ParsedQuery, searchPoint: LatLng): List<Candidate> {
        val urls = searchUrls(query, searchPoint)
        if (urls.isEmpty()) return emptyList()
        val places = coroutineScope { urls.map { async { parse(get(it)) } }.awaitAll() }.flatten()
        return pickUnits(places, query.unit).map { Candidate(it, SearchLayer.ONLINE) }
    }

    override suspend fun near(point: LatLng, radiusMetres: Double): List<Place> {
        if (!inAustralia(point)) return emptyList()
        return parse(get(url("1=1", box(point, radiusMetres / 111_000.0))))
            .filter { Geo.distanceMetres(point, it.point) <= radiusMetres }
            .sortedBy { Geo.distanceMetres(point, it.point) }
    }

    /**
     * The requests for a typed address: none without a number and a name. Which words are the street and which the
     * suburb isn't known ("14 st kilda hawthorn"), so every split is asked in one request; the words as a street alone
     * are a second one, kept near [searchPoint] or to the typed postcode.
     */
    fun searchUrls(query: ParsedQuery, searchPoint: LatLng): List<String> {
        val number = query.houseNumber?.let { Regex("^\\d+").find(it)?.value } ?: return emptyList()
        val words = query.words.filter { it.all(Char::isLetterOrDigit) }
        if (words.isEmpty()) return emptyList()
        val fixed = buildString {
            append("NUMBER_FIRST=").append(number)
            query.streetType?.let(StreetTypes::fullName)?.let { append(" AND STREET_TYPE='").append(it.uppercase()).append('\'') }
            query.state?.takeIf { s -> s.all(Char::isLetter) }?.let { append(" AND STATE='").append(it).append('\'') }
            query.postcode?.takeIf { p -> p.all(Char::isDigit) }?.let { append(" AND POSTCODE='").append(it).append('\'') }
        }
        val urls = mutableListOf<String>()
        val splits = (1 until words.size).joinToString(" OR ") { k ->
            "(STREET_NAME='${name(words.take(k))}' AND LOCALITY_NAME LIKE '${name(words.drop(k))}%')"
        }
        if (splits.isNotEmpty()) urls += url("$fixed AND ($splits)")
        val street = "$fixed AND STREET_NAME='${name(words)}'"
        when {
            query.postcode != null -> urls += url(street)
            inAustralia(searchPoint) -> urls += url(street, box(searchPoint, NEARBY_BOX_DEGREES))
        }
        return urls
    }

    /** G-NAF writes names in capitals, with "Mt" spelled out. */
    private fun name(words: List<String>) = words.joinToString(" ") { if (it == "mt") "MOUNT" else it.uppercase() }

    private fun box(p: LatLng, degrees: Double) =
        String.format(Locale.ROOT, "%.5f,%.5f,%.5f,%.5f", p.lng - degrees * 1.25, p.lat - degrees, p.lng + degrees * 1.25, p.lat + degrees)

    private fun url(where: String, box: String? = null) = buildString {
        append(BASE_URL).append("/query?f=json&returnGeometry=true&outSR=4326&resultRecordCount=").append(LIMIT)
        append("&outFields=").append(FIELDS).append("&where=").append(URLEncoder.encode(where, "UTF-8"))
        if (box != null) {
            append("&geometryType=esriGeometryEnvelope&inSR=4326&spatialRel=esriSpatialRelIntersects&geometry=")
            append(URLEncoder.encode(box, "UTF-8"))
        }
    }

    /** One row per building, unless a unit was typed: then that unit, or the building if it isn't listed. */
    private fun pickUnits(places: List<Place>, unit: String?): List<Place> =
        places.groupBy { it.address.copy(unit = null, unitType = null, level = null).addressKey }.values.map { same ->
            unit?.let { typed -> same.firstOrNull { it.address.unit.equals(typed, ignoreCase = true) } }
                ?: same.firstOrNull { it.address.unit == null && it.address.level == null }
                ?: same.first().let { it.copy(address = it.address.copy(unit = null, unitType = null, level = null), sourceId = null) }
        }

    /** @throws OnlineUnavailable when the service sends an error instead of addresses (it does so with a 200). */
    private fun parse(body: String): List<Place> {
        val features = runCatching { json.parseToJsonElement(body).jsonObject["features"]!!.jsonArray }
            .getOrElse { throw OnlineUnavailable("The address service sent no addresses", it) }
        return features.mapNotNull { runCatching { place(it.jsonObject) }.getOrNull() }
    }

    private fun place(f: JsonObject): Place? {
        val a = f["attributes"]!!.jsonObject
        val g = f["geometry"]!!.jsonObject
        fun s(key: String) = a[key]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
        fun number(part: String) = s(part)?.let { s("${part}_PREFIX").orEmpty() + it + s("${part}_SUFFIX").orEmpty() }
        val point = LatLng.orNull(g["y"]?.jsonPrimitive?.doubleOrNull ?: return null, g["x"]?.jsonPrimitive?.doubleOrNull ?: return null) ?: return null
        val first = number("NUMBER_FIRST")
        val street = s("STREET_NAME") ?: return null
        return Place(
            point = point,
            address = Address(
                unit = number("FLAT_NUMBER"),
                unitType = s("FLAT_TYPE")?.lowercase(),
                level = number("LEVEL_NUMBER"),
                houseNumber = number("NUMBER_LAST")?.let { "$first-$it" } ?: first,
                street = IndexText.streetDisplay(title(street), s("STREET_TYPE")?.let(StreetTypes::short), s("STREET_SUFFIX")?.let(StreetTypes::suffix)),
                locality = s("LOCALITY_NAME")?.let(::title),
                state = s("STATE"),
                postcode = s("POSTCODE"),
            ),
            source = PlaceSource.GNAF,
            sourceId = s("ADDRESS_DETAIL_PID"),
        )
    }

    /** `KING WILLIAM` as "King William", `O'CONNELL` as "O'Connell". */
    private fun title(s: String) = Regex("[A-Za-z]+").replace(s.lowercase()) { m ->
        val afterApostrophe = m.range.first > 0 && s[m.range.first - 1] == '\''
        if (afterApostrophe && m.value.length == 1) m.value else m.value.replaceFirstChar(Char::uppercase)
    }

    companion object {
        const val BASE_URL =
            "https://services-ap1.arcgis.com/ypkPEy1AmwPKGNNv/arcgis/rest/services/national_address_points/FeatureServer/0"

        /** With no suburb typed, how far north and south of the search point a street is looked for: about 65 km. */
        const val NEARBY_BOX_DEGREES = 0.6
        private const val LIMIT = 60

        /** Shorter than Photon's: the list waits for both, and a normal answer takes under a second. */
        private const val TIMEOUT_MS = 4_000
        private const val FIELDS = "ADDRESS_DETAIL_PID,FLAT_TYPE,FLAT_NUMBER_PREFIX,FLAT_NUMBER,FLAT_NUMBER_SUFFIX," +
            "LEVEL_NUMBER_PREFIX,LEVEL_NUMBER,LEVEL_NUMBER_SUFFIX,NUMBER_FIRST_PREFIX,NUMBER_FIRST,NUMBER_FIRST_SUFFIX," +
            "NUMBER_LAST_PREFIX,NUMBER_LAST,NUMBER_LAST_SUFFIX,STREET_NAME,STREET_TYPE,STREET_SUFFIX,LOCALITY_NAME,STATE,POSTCODE"
        private val json = Json { ignoreUnknownKeys = true }

        private fun inAustralia(p: LatLng) = p.lat in -44.0..-9.0 && p.lng in 112.0..154.5

        private suspend fun httpGet(url: String): String = withContext(Dispatchers.IO) {
            try {
                val connection = URL(url).openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = TIMEOUT_MS
                    connection.readTimeout = TIMEOUT_MS
                    connection.setRequestProperty("User-Agent", PhotonCandidateSource.USER_AGENT)
                    if (connection.responseCode !in 200..299) throw OnlineUnavailable("The address service answered ${connection.responseCode}")
                    connection.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    connection.disconnect()
                }
            } catch (e: IOException) {
                throw OnlineUnavailable("Can't reach the address service", e)
            }
        }
    }
}

/**
 * Online layers asked at the same time as one. A layer that can't answer is left out; only when none can is the whole
 * layer [OnlineUnavailable].
 */
class OnlineLayers(private vararg val layers: CandidateSource) : CandidateSource {
    override suspend fun find(query: ParsedQuery, searchPoint: LatLng): List<Candidate> {
        val found = all { it.find(query, searchPoint) }
        // One house from both: G-NAF's point wins. OpenStreetMap's can be further off than the usual duplicate check allows.
        val listed = found.filter { it.place.source == PlaceSource.GNAF }.mapTo(mutableSetOf()) { house(it.place) }
        return found.filter { it.place.source == PlaceSource.GNAF || it.place.isNamedPlace || house(it.place) !in listed }
    }

    private fun house(p: Place) = p.address.copy(postcode = null).addressKey

    override suspend fun near(point: LatLng, radiusMetres: Double) = all { it.near(point, radiusMetres) }

    private suspend fun <T> all(ask: suspend (CandidateSource) -> List<T>): List<T> = coroutineScope {
        val answers = layers.map { layer ->
            async {
                try {
                    Result.success(ask(layer))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: OnlineUnavailable) {
                    Result.failure(e)
                }
            }
        }.awaitAll()
        if (answers.all { it.isFailure }) throw answers.first().exceptionOrNull()!!
        answers.flatMap { it.getOrDefault(emptyList()) }
    }
}
