package app.calm.maps.core.driving

import app.calm.maps.core.geo.LatLng
import java.time.Instant

/*
 * State readers (ADR 0008 point 2): bytes in, Alerts out, pure. Each is tested against a saved copy of
 * that state's real file in src/test/resources/driving/. A changed header throws
 * CameraListFormatException so the app keeps the last good copy and marks the state stale.
 */

/** "Alchera Dr (Captain Cook Hwy)" → "Alchera Dr"; "Sandgate Rd [NB]" → "Sandgate Rd". */
private fun bareStreet(street: String): String =
    street.replace(Regex("""\s*[(\[][^)\]]*[)\]]"""), "").trim()

/** "Street, Suburb [tag]" → street-in-suburb, splitting at the last comma. */
private fun streetInSuburb(descriptor: String): AlertShape.StreetInSuburb {
    val comma = descriptor.lastIndexOf(',')
    if (comma < 0) return AlertShape.StreetInSuburb(bareStreet(descriptor), emptyList())
    val suburb = bareStreet(descriptor.substring(comma + 1))
    return AlertShape.StreetInSuburb(bareStreet(descriptor.substring(0, comma)), listOfNotNull(suburb.ifEmpty { null }))
}

/**
 * A published coordinate pair, or null when either is missing or can't be a coordinate. A whole number that
 * lost its decimal point (an ACT row gives `-35292233` for -35.292233) is read with the point put back after
 * Australia's usual two latitude or three longitude digits.
 */
internal fun coordinate(lat: String, lng: String): LatLng? {
    val la = axis(lat, integerDigits = 2, limit = 90.0) ?: return null
    val ln = axis(lng, integerDigits = 3, limit = 180.0) ?: return null
    return LatLng.orNull(la, ln)
}

private fun axis(text: String, integerDigits: Int, limit: Double): Double? {
    val value = text.trim().toDoubleOrNull() ?: return null
    if (kotlin.math.abs(value) <= limit) return value
    val digits = text.trim().removePrefix("-")
    if (!digits.all { it.isDigit() } || digits.length <= integerDigits) return null
    val repaired = "${digits.substring(0, integerDigits)}.${digits.substring(integerDigits)}".toDouble()
    return if (text.trim().startsWith("-")) -repaired else repaired
}

/**
 * Queensland Police Service lists on data.qld.gov.au, CC BY 4.0, updated quarterly:
 * "Active mobile speed camera sites" and "Road Safety Camera Trailer Sites".
 * Only Active sites are read; Parked sites aren't in use.
 */
object QldCameraReader {
    fun readMobileSites(bytes: ByteArray, fetchedAt: Instant, licence: Licence = Licence.CC_BY_4_0): List<Alert> {
        val table = CsvTable(
            bytes,
            listOf("Site Number", "Site Type", "Site Status", "Primary Descriptor"),
            "QLD mobile speed camera sites",
        )
        return table.records
            .filter { it("Site Status").equals("Active", ignoreCase = true) }
            .map { row ->
                Alert(
                    id = "qld-mobile:${row("Site Number")}",
                    type = AlertType.MOBILE_APPROVED_SITE,
                    shape = streetInSuburb(row("Primary Descriptor")),
                    validity = Validity.ALWAYS,
                    source = AlertSource.QLD,
                    licence = licence,
                    fetchedAt = fetchedAt,
                    label = row("Primary Descriptor"),
                    schoolZone = row("Site Type").equals("School", ignoreCase = true),
                )
            }
    }

    fun readTrailerSites(bytes: ByteArray, fetchedAt: Instant, licence: Licence = Licence.CC_BY_4_0): List<Alert> {
        val table = CsvTable(
            bytes,
            listOf("Site Code", "Location Name", "Status Description"),
            "QLD road safety camera trailer sites",
        )
        return table.records
            .filter { it("Status Description").equals("Active", ignoreCase = true) }
            .map { row ->
                Alert(
                    id = "qld-trailer:${row("Site Code")}",
                    type = AlertType.TRAILER_SITE,
                    shape = streetInSuburb(row("Location Name")),
                    validity = Validity.ALWAYS,
                    source = AlertSource.QLD,
                    licence = licence,
                    fetchedAt = fetchedAt,
                    label = row("Location Name"),
                )
            }
    }
}

/**
 * Transport for NSW "Speed camera locations" (data.nsw.gov.au), CC BY, changed irregularly.
 * Read from the dataset's CSV files: fixed, red-light speed, and mobile camera locations.
 * (The dataset's GPS XLSX is not read; the CSVs carry the same coordinates.)
 */
object NswCameraReader {
    fun readFixed(bytes: ByteArray, fetchedAt: Instant, licence: Licence = Licence.CC_BY): List<Alert> =
        readPoints(bytes, fetchedAt, licence, AlertType.FIXED, "nsw-fixed", "NSW fixed speed cameras")

    fun readRedLightSpeed(bytes: ByteArray, fetchedAt: Instant, licence: Licence = Licence.CC_BY): List<Alert> =
        readPoints(bytes, fetchedAt, licence, AlertType.RED_LIGHT_SPEED, "nsw-rls", "NSW red-light speed cameras")

    /** One Alert per street; a row can name several streets and several suburbs, comma-separated. */
    fun readMobile(bytes: ByteArray, fetchedAt: Instant, licence: Licence = Licence.CC_BY): List<Alert> {
        val table = CsvTable(bytes, listOf("Suburb", "Street"), "NSW mobile speed camera locations")
        return table.records.flatMap { row ->
            val suburbs = row("Suburb").split(',').map { it.trim() }.filter { it.isNotEmpty() }
            row("Street").split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { street ->
                Alert(
                    id = "nsw-mobile:${suburbs.joinToString("/")}|$street",
                    type = AlertType.MOBILE_APPROVED_SITE,
                    shape = AlertShape.StreetInSuburb(bareStreet(street), suburbs),
                    validity = Validity.ALWAYS,
                    source = AlertSource.NSW,
                    licence = licence,
                    fetchedAt = fetchedAt,
                    label = "$street, ${row("Suburb")}",
                )
            }
        }.distinctBy { it.id }
    }

    /** Rows of SZ?, SUBURB/TOWN, ROAD/S, Cameras, then Lat(n)/Long(n) pairs: one Alert per pair. */
    private fun readPoints(
        bytes: ByteArray,
        fetchedAt: Instant,
        licence: Licence,
        type: AlertType,
        idPrefix: String,
        listName: String,
    ): List<Alert> {
        val table = CsvTable(bytes, listOf("SZ?", "SUBURB/TOWN", "ROAD/S", "Lat(1)", "Long(1)"), listName)
        val pairs = generateSequence(1) { it + 1 }
            .takeWhile { "Lat($it)" in table.header && "Long($it)" in table.header }
            .toList()
        return table.records
            .filter { it("ROAD/S").isNotEmpty() }
            .flatMap { row ->
                pairs.mapNotNull { n -> coordinate(row("Lat($n)"), row("Long($n)")) }.map { at ->
                    Alert(
                        id = "$idPrefix:${at.lat},${at.lng}",
                        type = type,
                        shape = AlertShape.Point(at),
                        validity = Validity.ALWAYS,
                        source = AlertSource.NSW,
                        licence = licence,
                        fetchedAt = fetchedAt,
                        label = "${row("ROAD/S")}, ${row("SUBURB/TOWN")}",
                        schoolZone = row("SZ?").equals("Y", ignoreCase = true),
                    )
                }
            }
            .distinctBy { it.id }
    }
}

/**
 * ACT "Traffic speed camera locations" (data.act.gov.au dataset 426s-vdu4), CC BY 4.0. Fetch it from
 * the SODA endpoint `https://www.data.act.gov.au/resource/426s-vdu4.csv?$limit=5000`; the old
 * `/api/views/.../rows.csv` export is deprecated by Socrata.
 *
 * Decommissioned cameras are skipped and exact duplicate rows merged. Mobile sites come with points;
 * a row without coordinates becomes an unmatched street-in-suburb. Point-to-point cameras give one
 * point per zone, so they are points until matched to a road section.
 */
object ActCameraReader {
    private val TYPES = mapOf(
        "MOBILE SPEED CAMERA" to AlertType.MOBILE_APPROVED_SITE,
        "FIXED ONLY SPEED CAMERA" to AlertType.FIXED,
        "RED LIGHT AND SPEED CAMERA" to AlertType.RED_LIGHT_SPEED,
        "RED LIGHT CAMERA" to AlertType.RED_LIGHT,
        "POINT TO POINT CAMERA" to AlertType.POINT_TO_POINT_ZONE,
    )

    fun read(bytes: ByteArray, fetchedAt: Instant, licence: Licence = Licence.CC_BY_4_0): List<Alert> {
        val table = CsvTable(
            bytes,
            listOf("camera_type", "location_code", "latitude", "longitude", "location_description", "decommissioned_camera_date"),
            "ACT traffic speed camera locations",
        )
        return table.records
            .filter { it("decommissioned_camera_date").isEmpty() }
            .mapNotNull { row ->
                val type = TYPES[row("camera_type").uppercase()] ?: return@mapNotNull null
                val at = coordinate(row("latitude"), row("longitude"))
                Alert(
                    id = "act:${row("location_code")}@${at?.let { "${it.lat},${it.lng}" }.orEmpty()}",
                    type = type,
                    shape = at?.let { AlertShape.Point(it) } ?: actStreet(row("location_description")),
                    validity = Validity.ALWAYS,
                    source = AlertSource.ACT,
                    licence = licence,
                    fetchedAt = fetchedAt,
                    label = row("location_description"),
                )
            }
            .distinctBy { it.id }
    }

    /** "Adelaide Ave, Deakin ACT 2600, Australia" → Adelaide Ave in Deakin; a bare postcode gives no suburb. */
    private fun actStreet(description: String): AlertShape.StreetInSuburb {
        val parts = description.split(',').map { it.trim() }
        val suburb = parts.getOrNull(1).orEmpty()
            .replace(Regex("""\s*(ACT|Australian Capital Territory)\s*\d{4}$"""), "")
            .replace(Regex("""^(ACT|Australian Capital Territory)$"""), "")
            .trim()
        return AlertShape.StreetInSuburb(parts.first(), listOfNotNull(suburb.ifEmpty { null }))
    }
}
