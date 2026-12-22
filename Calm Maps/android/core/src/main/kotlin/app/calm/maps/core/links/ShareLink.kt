package app.calm.maps.core.links

import app.calm.maps.core.geo.LatLng
import java.util.Locale

/**
 * How a place is sent to someone else: a link anyone can open with no app, a `geo:` URI that maps
 * apps open directly, and the text to put in a message. Coordinates are written to 6 decimals
 * (about 10 cm). This format is what old shared links depend on, so changing it breaks them.
 */
data class ShareLink(
    /** `https://www.openstreetmap.org/?mlat=…&mlon=…#map=17/…/…`: opens in any browser. */
    val url: String,
    /** `geo:lat,lon`, or `geo:lat,lon?q=lat,lon(Label)` when there is a label. */
    val geoUri: String,
    /** The label on its own line (when there is one), then [url]. */
    val text: String,
) {
    companion object {
        private const val ZOOM = 17

        fun build(point: LatLng, label: String? = null): ShareLink {
            val lat = sixDecimals(point.lat)
            val lon = sixDecimals(point.lng)
            val name = label?.trim()?.ifEmpty { null }
            val url = "https://www.openstreetmap.org/?mlat=$lat&mlon=$lon#map=$ZOOM/$lat/$lon"
            val geoUri = if (name == null) "geo:$lat,$lon" else "geo:$lat,$lon?q=$lat,$lon(${percentEncode(name)})"
            val text = if (name == null) url else "$name\n$url"
            return ShareLink(url, geoUri, text)
        }

        private fun sixDecimals(value: Double): String {
            val s = String.format(Locale.ROOT, "%.6f", value)
            return if (s == "-0.000000") "0.000000" else s
        }

        /** Percent-encodes everything but RFC 3986's unreserved characters, as UTF-8. */
        private fun percentEncode(s: String): String = buildString {
            for (b in s.toByteArray(Charsets.UTF_8)) {
                val c = b.toInt() and 0xFF
                val ch = c.toChar()
                if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch in "-._~") append(ch)
                else append('%').append(String.format(Locale.ROOT, "%02X", c))
            }
        }
    }
}
