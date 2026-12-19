package app.calm.maps.data.offline

import app.calm.maps.core.geo.AuState
import app.calm.maps.core.offline.Bbox
import app.calm.maps.data.index.gnaf.GnafStates

/**
 * Which Australian states and territories a download's area touches, from the borders the app already has
 * ([GnafStates]). The box is sampled on a grid, so an area across a border (Albury–Wodonga, the Gold Coast and Tweed
 * Heads) gets both states. Empty outside Australia.
 */
object AreaStates {
    /** Grid points along each side: about every 2 km across a metro box, enough to catch a border town. */
    private const val STEPS = 24

    fun of(area: Bbox): Set<AuState> {
        val found = LinkedHashSet<AuState>()
        for (i in 0..STEPS) {
            val lat = area.south + (area.north - area.south) * i / STEPS
            for (j in 0..STEPS) {
                val lon = area.west + (area.east - area.west) * j / STEPS
                stateAt(lat, lon)?.let(found::add)
            }
        }
        return found
    }

    /**
     * [GnafStates] with two corrections it doesn't need for a city's centre but a box's edge does: nothing north of
     * Australia's own coast and islands (its rough box reaches Timor and Papua New Guinea), and the Queensland–New
     * South Wales border along the rivers and ranges to Point Danger instead of a straight line at 29° south.
     */
    internal fun stateAt(lat: Double, lon: Double): AuState? {
        if (northOfAustralia(lat, lon)) return null
        val state = AuState.fromCode(GnafStates.at(lat, lon)) ?: return null
        if (state == AuState.QLD && lon >= QLD_NSW.first().first && lat < lineLat(QLD_NSW, lon)) return AuState.NSW
        return state
    }

    /** Sea or a neighbour: past the Kimberley, the Top End and Tiwi Islands, and the Torres Strait islands. */
    private fun northOfAustralia(lat: Double, lon: Double): Boolean = when {
        lon < 129.0 -> lat > -13.6
        lon < 138.0 -> lat > -10.9
        lon < 144.5 -> lat > -9.15
        else -> lat > -10.5
    }

    /** The Queensland–New South Wales border east of Mungindi: Goondiwindi, Texas, Wallangarra, Mt Lindesay, Point Danger. */
    private val QLD_NSW = listOf(
        148.95 to -29.0, 150.31 to -28.55, 151.17 to -28.85, 151.93 to -28.92, 152.70 to -28.35, 153.56 to -28.165,
    )

    private fun lineLat(line: List<Pair<Double, Double>>, lon: Double): Double {
        if (lon <= line.first().first) return line.first().second
        for (i in 1 until line.size) {
            val (x1, y1) = line[i]
            if (lon <= x1) {
                val (x0, y0) = line[i - 1]
                return y0 + (y1 - y0) * (lon - x0) / (x1 - x0)
            }
        }
        return line.last().second
    }
}
