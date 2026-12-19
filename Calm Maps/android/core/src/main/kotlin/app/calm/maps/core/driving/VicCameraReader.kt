package app.calm.maps.core.driving

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.Instant

/**
 * Victoria (Cameras Save Lives, Department of Justice and Community Safety), the home state. Both lists are
 * data.vic.gov.au datasets under CC BY 4.0:
 *
 * - **Fixed cameras** ("Road Safety Camera Network - Fixed Camera Locations"): the dataset's own spreadsheet is from
 *   January 2023, and it points to the "Find a road safety camera" map for current data. That map reads a public
 *   search index on vic.gov.au; [FIXED_URL] with [FIXED_QUERY] asks it for every camera, as JSON with coordinates.
 *   It is the site's own endpoint rather than a published file, so its shape may change without notice: the reader
 *   fails loudly when it does, and the app keeps the last good copy.
 * - **Mobile camera sites** ("Road Safety Camera Network - Mobile Camera Locations"): a spreadsheet published each
 *   month, linked from [MOBILE_PAGE_URL] under a new name each time ([findMobileListUrl]). Each row names a street
 *   and suburb, so the sites are unmatched streets until city downloads can place them (ADR 0008 point 3).
 */
object VicCameraReader {
    const val FIXED_URL = "https://www.vic.gov.au/api/tide/elasticsearch/content-vic__production__sdp_data_pipelines_scl/_search"

    /** Every camera, only the fields the reader uses (the index holds about 350). */
    const val FIXED_QUERY =
        """{"size":2000,"_source":["camera_id","offence_location","site_type","camera_type","status","latitude","longitude","street","suburb"],"query":{"match_all":{}}}"""

    const val MOBILE_PAGE_URL = "https://www.vic.gov.au/approved-mobile-camera-locations"

    private val SITE_TYPES = mapOf(
        // Victoria's intersection cameras may detect red-light and speed offences.
        "INTERSECTION" to AlertType.RED_LIGHT_SPEED,
        "FREEWAY" to AlertType.FIXED,
        "HIGHWAY" to AlertType.FIXED,
        "POINT-TO-POINT" to AlertType.POINT_TO_POINT_ZONE,
    )

    /** Cameras in use: "commissioned", or no status given. Anything else (pre-commissioned, decommissioned) is left out. */
    private fun inUse(status: String) = status.isEmpty() || status.equals("commissioned", ignoreCase = true)

    fun readFixed(bytes: ByteArray, fetchedAt: Instant, licence: Licence = Licence.CC_BY_4_0): List<Alert> {
        val listName = "VIC fixed road safety cameras"
        val root = try {
            Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: throw CameraListFormatException("$listName: not the expected JSON")
        val hits = ((root["hits"] as? JsonObject)?.get("hits") as? JsonArray)
            ?: throw CameraListFormatException("$listName: no hits.hits list")

        return hits.mapNotNull { hit ->
            val source = (hit as? JsonObject)?.get("_source") as? JsonObject
                ?: throw CameraListFormatException("$listName: a hit without _source")
            fun field(name: String, required: Boolean = true): String {
                val value = (source[name] as? JsonPrimitive)?.contentOrNull?.trim()
                if (value == null && required) throw CameraListFormatException("$listName: missing field $name; found ${source.keys}")
                return value.orEmpty()
            }
            val id = field("camera_id")
            val siteType = field("site_type")
            val lat = field("latitude")
            val lng = field("longitude")
            val label = field("offence_location")
            if (!inUse(field("status", required = false))) return@mapNotNull null
            val at = coordinate(lat, lng) ?: return@mapNotNull null
            Alert(
                id = "vic-fixed:$id",
                type = SITE_TYPES[siteType.uppercase()] ?: AlertType.FIXED,
                shape = AlertShape.Point(at),
                validity = Validity.ALWAYS,
                source = AlertSource.VIC,
                licence = licence,
                fetchedAt = fetchedAt,
                label = label,
            )
        }.distinctBy { it.id }
    }

    /** The month's mobile list, linked from [MOBILE_PAGE_URL] as `/sites/default/files/<yyyy-mm>/Mobile-Camera-Locations-<Month>-<yyyy>.xlsx`. */
    fun findMobileListUrl(page: ByteArray): String? {
        val href = Regex("""href="([^"]*Mobile-Camera-Locations[^"]*\.xlsx)"""", RegexOption.IGNORE_CASE)
            .find(page.toString(Charsets.UTF_8))?.groupValues?.get(1) ?: return null
        return when {
            href.startsWith("https://") -> href
            href.startsWith("/") -> "https://www.vic.gov.au$href"
            else -> null
        }
    }

    /**
     * The monthly spreadsheet: a title row, then LOCATION, SUBURB, Reason Code, Audit Date, then one row per site,
     * then a legend of reason codes (rows with no suburb, left out).
     */
    fun readMobileSites(bytes: ByteArray, fetchedAt: Instant, licence: Licence = Licence.CC_BY_4_0): List<Alert> {
        val listName = "VIC mobile camera locations"
        val rows = readXlsxFirstSheet(bytes, listName)
        val headerAt = rows.indexOfFirst { row -> row.any { it.trim().equals("LOCATION", true) } && row.any { it.trim().equals("SUBURB", true) } }
        if (headerAt < 0) throw CameraListFormatException("$listName: no LOCATION and SUBURB header")
        val header = rows[headerAt].map { it.trim().uppercase() }
        val street = header.indexOf("LOCATION")
        val suburb = header.indexOf("SUBURB")

        return rows.drop(headerAt + 1).mapNotNull { row ->
            val s = row.getOrNull(street).orEmpty().trim()
            val place = titleCase(row.getOrNull(suburb).orEmpty().trim())
            if (s.isEmpty() || place.isEmpty()) return@mapNotNull null
            Alert(
                id = "vic-mobile:$s|$place",
                type = AlertType.MOBILE_APPROVED_SITE,
                shape = AlertShape.StreetInSuburb(s, listOf(place)),
                validity = Validity.ALWAYS,
                source = AlertSource.VIC,
                licence = licence,
                fetchedAt = fetchedAt,
                label = "$s, $place",
            )
        }.distinctBy { it.id }
    }
}

/** "GOLDEN SQUARE" → "Golden Square"; "ST KILDA EAST" → "St Kilda East". */
internal fun titleCase(text: String): String =
    text.lowercase().split(' ').joinToString(" ") { word ->
        word.split('-').joinToString("-") { part -> part.replaceFirstChar { it.titlecase() } }
    }
