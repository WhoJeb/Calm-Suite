package app.calm.maps.data.index.gnaf

/**
 * Which Australian state or territory a point is in, by G-NAF's state code (`VIC`, `NSW`), from the borders' straight
 * lines and a rough line along the Murray for Victoria and New South Wales. Good for a city's centre, not for a house
 * on a border: towns on the Murray (Albury and Wodonga, Echuca and Moama) can come out on the wrong side, and the Jervis
 * Bay Territory counts as New South Wales. Null outside Australia.
 */
object GnafStates {
    /** The home state, whose addresses are always on the phone (ADR 0005 decision 5: Victoria, assumed). */
    const val HOME = "VIC"

    fun at(lat: Double, lon: Double): String? {
        if (lat !in -44.0..-9.0 || lon !in 112.0..154.5) return null
        return when {
            lat < -39.2 -> "TAS"
            lon < 129.0 -> "WA"
            lon < 138.0 && lat > -26.0 -> "NT"
            lon < 141.0 && lat <= -26.0 -> "SA"
            lat > -26.0 || (lat > -29.0 && lon >= 141.0) -> "QLD"
            lat in -35.92..-35.12 && lon in 148.76..149.40 -> "ACT"
            lon < 150.0 && lat < murrayLat(lon) -> "VIC"
            else -> "NSW"
        }
    }

    /** The Victoria–New South Wales border's latitude at [lon]: the Murray, then the line from its source to Cape Howe. */
    private fun murrayLat(lon: Double): Double {
        if (lon <= MURRAY.first().first) return MURRAY.first().second
        for (i in 1 until MURRAY.size) {
            val (x1, y1) = MURRAY[i]
            if (lon <= x1) {
                val (x0, y0) = MURRAY[i - 1]
                return y0 + (y1 - y0) * (lon - x0) / (x1 - x0)
            }
        }
        return MURRAY.last().second
    }

    private val MURRAY = listOf(
        141.00 to -34.02, 141.60 to -34.15, 142.20 to -34.15, 142.60 to -34.60, 143.00 to -34.90, 143.40 to -35.25,
        143.80 to -35.55, 144.30 to -35.85, 144.75 to -36.10, 145.40 to -35.95, 146.00 to -35.98, 146.90 to -36.10,
        147.40 to -36.00, 148.00 to -36.30, 148.20 to -36.80, 149.98 to -37.505,
    )
}
