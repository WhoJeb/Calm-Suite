package app.calm.maps.core.driving

import java.time.Instant

/**
 * South Australia Police "Mobile Camera Location Codes" in data.sa.gov.au's "Expiation Notice System data"
 * (Creative Commons Attribution): every approved mobile camera location, by code, street and suburb. A street
 * usually has one code per direction; those are merged into one street-in-suburb Alert.
 *
 * SA Police's daily list of where cameras will be ("traffic camera locations") and its fixed camera list are on
 * police.sa.gov.au, which answers automated requests with a bot check, so they aren't read.
 */
object SaCameraReader {
    const val MOBILE_URL =
        "https://data.sa.gov.au/data/dataset/f8647df4-617b-439c-8de2-6aadfc84826a/resource/892be609-41b7-4923-b0d8-da456da0357f/download/mobilecameracodes.csv"

    fun readMobileSites(bytes: ByteArray, fetchedAt: Instant, licence: Licence = Licence.CC_BY): List<Alert> {
        val table = CsvTable(bytes, listOf("Location Code", "Street", "Suburb"), "SA mobile camera location codes")
        return table.records.mapNotNull { row ->
            val street = row("Street")
            val suburb = row("Suburb")
            if (street.isEmpty() || suburb.isEmpty()) return@mapNotNull null
            val s = titleCase(street)
            val place = titleCase(suburb)
            Alert(
                id = siteId(street, suburb),
                type = AlertType.MOBILE_APPROVED_SITE,
                shape = AlertShape.StreetInSuburb(s, listOf(place)),
                validity = Validity.ALWAYS,
                source = AlertSource.SA,
                licence = licence,
                fetchedAt = fetchedAt,
                label = "$s, $place",
            )
        }.distinctBy { it.id }
    }

    /**
     * Each site [readMobileSites] makes (by Alert id) and the location codes it merges, so the camera offence reports,
     * which name only the code, can say where cameras were used ([SaCameraOffenceReader]).
     */
    fun codesBySite(bytes: ByteArray): Map<String, List<String>> {
        val table = CsvTable(bytes, listOf("Location Code", "Street", "Suburb"), "SA mobile camera location codes")
        val sites = LinkedHashMap<String, MutableList<String>>()
        for (row in table.records) {
            val code = row("Location Code")
            if (code.isEmpty() || row("Street").isEmpty() || row("Suburb").isEmpty()) continue
            sites.getOrPut(siteId(row("Street"), row("Suburb"))) { mutableListOf() } += code
        }
        return sites
    }

    private fun siteId(street: String, suburb: String) = "sa-mobile:$street|$suburb"
}

/**
 * Western Australia: the WA Government page "Find red-light and speed camera locations" (WA Police Force), which
 * lists cameras in three two-column tables, each under a heading with a fixed id: average speed cameras (road and
 * direction, "Between A and B"), red-light/speed cameras (suburb, "Road and Road") and fixed site cameras (suburb,
 * road). No coordinates, so every camera is an unmatched street until city downloads can place it.
 *
 * No open licence: personal use on this phone only (ADR 0008). The weekly mobile camera list isn't published
 * in a form the phone can read, so it isn't fetched.
 */
object WaCameraReader {
    const val PAGE_URL =
        "https://www.wa.gov.au/service/transport/road-transport/find-red-light-and-speed-camera-locations-and-view-traffic-infringement-imagesvideo"

    private const val AVERAGE = "average-speed-safety-cameras"
    private const val RED_LIGHT = "red-light-speed-safety-camera-locations"
    private const val FIXED = "fixed-site-safety-cameras"

    fun read(bytes: ByteArray, fetchedAt: Instant, licence: Licence = Licence.PERSONAL_USE): List<Alert> {
        val listName = "WA camera locations page"
        val html = bytes.toString(Charsets.UTF_8)
        val redLight = tableAfterHeading(html, RED_LIGHT)
        val fixed = tableAfterHeading(html, FIXED)
        if (redLight == null || fixed == null) {
            throw CameraListFormatException("$listName: no $RED_LIGHT or $FIXED table")
        }
        // The average speed section may go; the other two are the page's point.
        val average = tableAfterHeading(html, AVERAGE).orEmpty()

        fun alert(id: String, type: AlertType, street: String, suburb: String?, label: String) = Alert(
            id = id,
            type = type,
            shape = AlertShape.StreetInSuburb(street, listOfNotNull(suburb)),
            validity = Validity.ALWAYS,
            source = AlertSource.WA,
            licence = licence,
            fetchedAt = fetchedAt,
            label = label,
        )

        val zones = average.mapNotNull { cells ->
            val road = cells.getOrNull(0).orEmpty()
            val between = cells.getOrNull(1).orEmpty()
            if (road.isEmpty()) return@mapNotNull null
            val bare = road.replace(Regex("""\s+(north|south|east|west)\s*bound$""", RegexOption.IGNORE_CASE), "")
            val label = if (between.isEmpty()) road else "$road, ${between.replaceFirstChar { it.lowercase() }}"
            alert("wa-p2p:$road|$between", AlertType.POINT_TO_POINT_ZONE, bare, null, label)
        }
        val intersections = redLight.mapNotNull { cells ->
            val suburb = cells.getOrNull(0).orEmpty()
            val roads = cells.getOrNull(1).orEmpty()
            if (suburb.isEmpty() || roads.isEmpty()) return@mapNotNull null
            val first = roads.split(Regex("""\s+and\s+""", RegexOption.IGNORE_CASE)).first()
            alert("wa-rls:$suburb|$roads", AlertType.RED_LIGHT_SPEED, first, suburb, "$roads, $suburb")
        }
        val fixedSites = fixed.mapNotNull { cells ->
            val suburb = cells.getOrNull(0).orEmpty()
            val road = cells.getOrNull(1).orEmpty()
            if (suburb.isEmpty() || road.isEmpty()) return@mapNotNull null
            alert("wa-fixed:$suburb|$road", AlertType.FIXED, road, suburb, "$road, $suburb")
        }
        return (zones + intersections + fixedSites).distinctBy { it.id }
    }

    /** The cells of each row of the first table after `<h2 id="[id]">`, as plain text; null when there is none. */
    private fun tableAfterHeading(html: String, id: String): List<List<String>>? {
        val heading = Regex("""<h[1-6][^>]*\bid="${Regex.escape(id)}"""").find(html) ?: return null
        val start = html.indexOf("<table", heading.range.last)
        if (start < 0) return null
        // The table must come before the next heading, or it belongs to another section.
        val nextHeading = Regex("""<h[1-6][\s>]""").find(html, heading.range.last)?.range?.first ?: html.length
        if (start > nextHeading) return null
        val end = html.indexOf("</table>", start).takeIf { it >= 0 } ?: return null
        return Regex("""<tr\b.*?</tr>""", RegexOption.DOT_MATCHES_ALL).findAll(html.substring(start, end)).map { row ->
            Regex("""<t[hd]\b.*?</t[hd]>""", RegexOption.DOT_MATCHES_ALL).findAll(row.value).map { htmlText(it.value) }.toList()
        }.toList()
    }
}

/** An HTML fragment as plain text: tags dropped, the common entities decoded, spaces collapsed. */
internal fun htmlText(fragment: String): String =
    fragment.replace(Regex("<[^>]*>"), " ")
        .replace(Regex("""&(#x?[0-9a-fA-F]+|[a-zA-Z]+);""")) { m ->
            val name = m.groupValues[1]
            when {
                name.startsWith("#x", ignoreCase = true) -> name.drop(2).toIntOrNull(16)?.let { String(Character.toChars(it)) }
                name.startsWith("#") -> name.drop(1).toIntOrNull()?.let { String(Character.toChars(it)) }
                else -> HTML_ENTITIES[name]
            } ?: m.value
        }
        .replace('\u00A0', ' ')
        .replace(Regex("""\s+"""), " ")
        .trim()

private val HTML_ENTITIES = mapOf(
    "nbsp" to " ", "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
    "rsquo" to "\u2019", "lsquo" to "\u2018", "ndash" to "\u2013", "mdash" to "\u2014",
)
