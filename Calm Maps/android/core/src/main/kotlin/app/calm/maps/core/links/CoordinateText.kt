package app.calm.maps.core.links

/**
 * Reads coordinates written as text: decimal (`-37.8136, 144.9631`, `37.8136 S 144.9631 E`) and
 * degrees-minutes(-seconds) (`37°48'49"S 144°57'47"E`, `37°48.817'S 144°57.783'E`).
 */
internal object CoordinateText {
    /** The whole of [text] is a coordinate pair. */
    fun exact(text: String): GeoPoint? {
        val match = PAIR.matchEntire(text.trim()) ?: return null
        return read(match, minDecimals = 1)
    }

    /** The first coordinate pair written somewhere inside [text]. */
    fun find(text: String): GeoPoint? =
        PAIR.findAll(text).firstNotNullOfOrNull { read(it, minDecimals = 3) }

    private const val HEMI = "[NSEW]"
    private const val AXIS =
        """(?<![A-Za-z0-9.])($HEMI)?\s*([-+\u2212])?(\d{1,3}(?:\.\d+)?)\s*([°º˚])?\s*""" +
            """(?:(\d{1,2}(?:\.\d+)?)\s*['′’]\s*)?(?:(\d{1,2}(?:\.\d+)?)\s*(?:"|″|”|''|′′)\s*)?($HEMI(?![A-Za-z]))?"""
    private const val GROUPS_PER_AXIS = 7
    private val PAIR = Regex("""$AXIS\s*[,;/]?\s*$AXIS""")

    private class Axis(
        val hemisphere: Char?,
        val value: Double,
        /** Written with a degree sign, minutes or a hemisphere letter, so it can't be just any number. */
        val marked: Boolean,
        val decimals: Int,
    )

    private fun axis(m: MatchResult, offset: Int): Axis? {
        fun g(i: Int) = m.groups[offset + i]?.value
        val degText = g(3) ?: return null
        val minutes = g(5)?.toDouble() ?: 0.0
        val seconds = g(6)?.toDouble() ?: 0.0
        if (minutes >= 60 || seconds >= 60) return null
        val hemisphere = (g(7) ?: g(1))?.single()
        val negative = g(2) == "-" || g(2) == "\u2212" || hemisphere == 'S' || hemisphere == 'W'
        val magnitude = degText.toDouble() + minutes / 60 + seconds / 3600
        val marked = hemisphere != null || g(4) != null || g(5) != null
        return Axis(hemisphere, if (negative) -magnitude else magnitude, marked, degText.substringAfter('.', "").length)
    }

    private fun read(m: MatchResult, minDecimals: Int): GeoPoint? {
        val a = axis(m, 0) ?: return null
        val b = axis(m, GROUPS_PER_AXIS) ?: return null
        val aIsLat = a.hemisphere?.let { it == 'N' || it == 'S' }
        val bIsLat = b.hemisphere?.let { it == 'N' || it == 'S' }
        if (aIsLat != null && bIsLat != null && aIsLat == bIsLat) return null

        val (lat, lon) = when {
            aIsLat == false || bIsLat == true -> b.value to a.value
            aIsLat == true || bIsLat == false -> a.value to b.value
            a.marked || b.marked -> a.value to b.value
            else -> {
                // Two bare numbers: only accept ones that look like coordinates, not like times or counts.
                if (a.decimals < minDecimals || b.decimals < minDecimals) return null
                // Written the other way round when only that order makes sense.
                if (kotlin.math.abs(a.value) > 90 && kotlin.math.abs(b.value) <= 90) b.value to a.value else a.value to b.value
            }
        }
        return if (lat in -90.0..90.0 && lon in -180.0..180.0) GeoPoint(lat, lon) else null
    }
}
