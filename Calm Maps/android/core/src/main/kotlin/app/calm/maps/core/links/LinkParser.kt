package app.calm.maps.core.links

import app.calm.maps.core.geo.LatLng

/**
 * Turns incoming text or a URL into a [LinkTarget]: the one way in for the search box, Android
 * share and view intents, and the Calm Calendar hand-off (ADR 0006 decision 9).
 */
object LinkParser {
    /**
     * Reads, in order: a map link (the whole text, or the first map link inside it), coordinates
     * written in the text, a line that looks like an address, and otherwise the text itself with
     * links and signatures removed. Returns null when nothing usable is left, or when a link points
     * off the earth.
     */
    fun parse(text: String): LinkTarget? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        // The whole text is one link (a `geo:` query may hold unencoded spaces).
        if (trimmed.startsWith("geo:", ignoreCase = true) || !trimmed.any { it.isWhitespace() }) {
            parseLink(trimmed)?.let { return it }
            if (isMapLink(trimmed)) return null
        }
        labelledShareText(trimmed)?.let { return it }
        for (match in LINK.findAll(trimmed)) {
            val link = trimLinkEnd(match.value)
            parseLink(link)?.let { return it }
            if (isMapLink(link)) return null
        }

        val lines = withoutSignature(LINK.replace(trimmed, " ").lines())
            .map { it.trim().replace(SPACES, " ") }
            .filter { it.isNotEmpty() }
        val rest = lines.joinToString(" ")
        if (rest.isEmpty()) return null
        val point = CoordinateText.exact(rest) ?: CoordinateText.find(rest)
        if (point != null) return LinkTarget.Coordinate(point)
        if (lines.size > 1) lines.firstOrNull { ADDRESS_LINE.containsMatchIn(it) }?.let { return LinkTarget.Query(it) }
        return LinkTarget.Query(rest)
    }

    /**
     * [ShareLink]'s text: a lone label line, then an OpenStreetMap link and nothing else. The link carries no name of
     * its own, so the label line is the place's name. Any other shape of message is read as usual.
     */
    private fun labelledShareText(text: String): LinkTarget.Coordinate? {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size != 2 || LINK.containsMatchIn(lines[0]) || LINK.matchEntire(lines[1]) == null) return null
        val url = WebUrl.parse(lines[1])?.takeIf { it.hostIs("openstreetmap.org", "osm.org") } ?: return null
        val target = parseOsm(url) as? LinkTarget.Coordinate ?: return null
        return target.copy(label = target.label ?: lines[0])
    }

    private val LINK = Regex("""(?i)\b(?:https?://|geo:)[^\s<>"]+""")
    private val SPACES = Regex("""\s+""")

    /** A house number, up to a few words, then a street type: `12 Smith St`, `3/12 Fitzroy Street`. */
    private val ADDRESS_LINE = Regex(
        """(?i)(?<![\w/])\d+[a-z]?(?:[/-]\d+[a-z]?)?\s+(?:[a-z'’.-]+\s+){1,4}?""" +
            """(?:st|street|rd|road|ave?|avenue|dr|drive|ct|court|cres|crescent|pl|place|pde|parade|hwy|highway|""" +
            """ln|lane|tce|terrace|blvd|bvd|boulevard|cl|close|gr|grove|way|cct|circuit|esp|esplanade|sq|square)\b""",
    )

    /** Drops "Sent from my iPhone" style lines and everything after a `--` signature marker. */
    private fun withoutSignature(lines: List<String>): List<String> =
        lines.takeWhile { it.trimEnd() != "--" }
            .filterNot { SIGNATURE.matches(it.trim()) }

    private val SIGNATURE = Regex("""(?i)(?:sent from my|get outlook for)\b.*""")

    /** Removes sentence punctuation that followed a link, keeping a `)` that closes a `(`. */
    private fun trimLinkEnd(link: String): String {
        var end = link.length
        while (end > 0) {
            val c = link[end - 1]
            val unbalancedParen = c == ')' && link.take(end).count { it == '(' } < link.take(end).count { it == ')' }
            if (c in ".,;:!?]}'’" || unbalancedParen) end-- else break
        }
        return link.take(end)
    }

    private fun parseLink(link: String): LinkTarget? {
        if (link.startsWith("geo:", ignoreCase = true)) return parseGeo(link.substring(4))
        return WebUrl.parse(link)?.let { parseWebUrl(it) }
    }

    /** A link to a map that pointed nowhere usable (e.g. off the earth), as opposed to some other website. */
    private fun isMapLink(link: String): Boolean {
        if (link.startsWith("geo:", ignoreCase = true)) return true
        val url = WebUrl.parse(link) ?: return false
        return isShortLink(url) || isGoogleMaps(url) || url.hostIs("openstreetmap.org", "osm.org") || url.host == "maps.apple.com"
    }

    private fun parseWebUrl(url: WebUrl): LinkTarget? = when {
        isShortLink(url) -> LinkTarget.NeedsExpanding(url.text)
        isGoogleMaps(url) -> parseGoogle(url)
        url.hostIs("openstreetmap.org", "osm.org") -> parseOsm(url)
        url.host == "maps.apple.com" -> parseApple(url)
        else -> null
    }

    /**
     * Apple Maps: `?ll=lat,lon&q=<name>` and the newer `/place?coordinate=lat,lon&name=<name>`; with
     * no coordinates, the address, destination or query is searched for.
     */
    private fun parseApple(url: WebUrl): LinkTarget? {
        fun param(vararg keys: String) = keys.firstNotNullOfOrNull { url.params[it]?.trim()?.ifEmpty { null } }
        val zoom = url.params["z"]?.toDoubleOrNull()
        val name = param("name", "q", "query")
        param("ll", "coordinate")?.let { ll ->
            val parts = ll.split(',')
            if (parts.size != 2) return null
            return point(parts[0], parts[1])?.let { LinkTarget.Coordinate(it, name, zoom) }
        }
        return param("address", "daddr", "destination")?.let { pointOrQuery(it, zoom) }
            ?: name?.let { pointOrQuery(it, zoom) }
    }

    /** OpenStreetMap: `?mlat=&mlon=` (the marker), `#map=zoom/lat/lon` (the view), `/go/<code>`. */
    private fun parseOsm(url: WebUrl): LinkTarget? {
        val segments = url.segments
        if (segments.firstOrNull() == "go") return segments.getOrNull(1)?.let { OsmShortCode.decode(it) }
        val view = WebUrl.queryParams(url.fragment)["map"]?.split('/')
        val zoom = view?.getOrNull(0)?.toDoubleOrNull()
        val mlat = url.params["mlat"]
        val mlon = url.params["mlon"]
        if (mlat != null && mlon != null) return point(mlat, mlon)?.let { LinkTarget.Coordinate(it, zoom = zoom) }
        if (view == null || view.size < 3) return null
        return point(view[1], view[2])?.let { LinkTarget.Coordinate(it, zoom = zoom) }
    }

    /** Google's `maps.app.goo.gl/…` and older `goo.gl/maps/…` links only redirect. */
    private fun isShortLink(url: WebUrl): Boolean =
        url.host == "maps.app.goo.gl" || (url.host == "goo.gl" && url.path.startsWith("/maps"))

    /** `google.com`, `google.com.au`, `google.co.uk`… under `/maps`, or any `maps.google.*` host. */
    private fun isGoogleMaps(url: WebUrl): Boolean {
        val labels = url.host.split('.')
        val g = labels.indexOf("google")
        if (g < 0 || labels.size - g - 1 !in 1..2) return false
        return url.host.startsWith("maps.") || url.path.startsWith("/maps")
    }

    /** Google Maps links (ADR 0006 decision 9). */
    private fun parseGoogle(url: WebUrl): LinkTarget? {
        val segments = url.segments
        val view = segments.firstNotNullOfOrNull { GOOGLE_VIEW.matchEntire(it) }
        val zoom = url.params["z"]?.toDoubleOrNull() ?: view?.groupValues?.get(3)?.toDoubleOrNull()
        val place = segmentAfter(segments, "place")
        // A dropped pin's "name" is its own coordinates, e.g. 37°48'49.0"S 144°57'47.0"E.
        val placeAsPoint = place?.let { CoordinateText.exact(it) }
        val name = place?.takeIf { placeAsPoint == null }

        // `!3d<lat>!4d<lon>` is the place itself; `@` is only where the map was looking.
        GOOGLE_DATA_POINT.findAll(url.path).lastOrNull()?.let { data ->
            val point = point(data.groupValues[1], data.groupValues[2]) ?: return null
            return LinkTarget.Coordinate(point, name, zoom)
        }
        if (placeAsPoint != null) return LinkTarget.Coordinate(placeAsPoint, zoom = zoom)

        val asked = listOf("q", "query", "destination", "daddr", "ll")
            .firstNotNullOfOrNull { key -> url.params[key]?.trim()?.ifEmpty { null } }
            ?: segmentAfter(segments, "search")
            // Directions: the last stop is where the trip ends.
            ?: segments.dropWhile { it != "dir" }.drop(1).lastOrNull { !isGoogleExtra(it) }
        if (asked != null) return pointOrQuery(asked, zoom)

        if (view == null) return null
        val point = point(view.groupValues[1], view.groupValues[2]) ?: return null
        return LinkTarget.Coordinate(point, name, zoom)
    }

    /** The path segment after [key], unless it is the map view or the data blob. */
    private fun segmentAfter(segments: List<String>, key: String): String? {
        val i = segments.indexOf(key)
        return if (i < 0) null else segments.getOrNull(i + 1)?.takeUnless { isGoogleExtra(it) }
    }

    private fun isGoogleExtra(segment: String) = segment.startsWith("@") || segment.startsWith("data=")

    private val GOOGLE_DATA_POINT = Regex("""!3d([-+]?\d+(?:\.\d+)?)!4d([-+]?\d+(?:\.\d+)?)""")

    /** The map view segment: `@lat,lon,17z` (zoom optional; `m`/`a` forms carry no zoom). */
    private val GOOGLE_VIEW = Regex("""@([-+]?\d+(?:\.\d+)?),([-+]?\d+(?:\.\d+)?)(?:,(\d+(?:\.\d+)?)z)?.*""")

    /** `geo:lat,lon[,alt][;params][?q=…&z=…]` (RFC 5870 and Android's extensions). */
    private fun parseGeo(body: String): LinkTarget? {
        val params = WebUrl.queryParams(body.substringAfter('?', ""))
        val zoom = params["z"]?.toDoubleOrNull()
        val q = params["q"]?.trim().orEmpty()
        if (q.isNotEmpty()) return pointOrQuery(q, zoom)
        val coords = body.substringBefore('?').substringBefore(';').split(',')
        if (coords.size < 2) return null
        val point = point(coords[0], coords[1]) ?: return null
        return LinkTarget.Coordinate(point, zoom = zoom)
    }

    /**
     * A link's own query value: `lat,lon` or `lat,lon(Label)` opens that spot (or nothing, if it
     * is off the earth), as do written coordinates; anything else is searched for.
     */
    private fun pointOrQuery(value: String, zoom: Double?): LinkTarget? {
        val labelled = LABELLED_PAIR.matchEntire(value)
        if (labelled != null) {
            val point = point(labelled.groupValues[1], labelled.groupValues[2]) ?: return null
            val label = labelled.groupValues[3].trim().ifEmpty { null }
            return LinkTarget.Coordinate(point, label, zoom)
        }
        CoordinateText.exact(value)?.let { return LinkTarget.Coordinate(it, zoom = zoom) }
        return LinkTarget.Query(value)
    }

    /** `lat,lon` optionally followed by `(Label)`. */
    private val LABELLED_PAIR = Regex("""\s*([-+]?\d+(?:\.\d+)?)\s*,\s*([-+]?\d+(?:\.\d+)?)\s*(?:\((.*)\))?\s*""")

    private fun point(lat: String, lon: String): LatLng? {
        val la = lat.trim().toDoubleOrNull() ?: return null
        val lo = lon.trim().toDoubleOrNull() ?: return null
        return LatLng.orNull(la, lo)
    }

    /** Percent-decodes as UTF-8 with `+` as a space; a `%` not followed by two hex digits is kept as written. */
    internal fun decode(s: String): String {
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '+' -> { out.write(' '.code); i++ }
                c == '%' && i + 2 < s.length && isHex(s[i + 1]) && isHex(s[i + 2]) -> {
                    out.write(s.substring(i + 1, i + 3).toInt(16)); i += 3
                }
                else -> {
                    val end = if (Character.isHighSurrogate(c) && i + 1 < s.length) i + 2 else i + 1
                    out.write(s.substring(i, end).toByteArray(Charsets.UTF_8)); i = end
                }
            }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    private fun isHex(c: Char) = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
}
