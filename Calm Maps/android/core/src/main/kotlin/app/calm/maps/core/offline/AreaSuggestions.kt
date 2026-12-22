package app.calm.maps.core.offline

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng

/** A place the user is or goes: where the phone is now, Home, Work, a saved place or a recent one. */
data class PlaceAnchor(val point: LatLng, val kind: Kind) {
    /** In the order a tie is broken: where the phone is beats Home, Home beats Work, and so on. */
    enum class Kind { HERE, HOME, WORK, SAVED, RECENT }
}

/** A download already on the phone (or on its way), by its name and box. */
data class DownloadedArea(val name: String, val area: Bbox)

/** One suggestion on the Offline maps screen, and why: the best [kind] of the places in it. */
sealed interface AreaSuggestion {
    val kind: PlaceAnchor.Kind

    /** An area from [KnownAreas]: named and sized already. */
    data class Known(val area: KnownArea, override val kind: PlaceAnchor.Kind) : AreaSuggestion

    /** Somewhere outside [KnownAreas], around [point]: the screen names it (Photon) before showing it. */
    data class Unnamed(val point: LatLng, override val kind: PlaceAnchor.Kind) : AreaSuggestion
}

/**
 * "Suggested" on the Offline maps screen: the area the phone is in now first, then the areas of the places the user
 * goes (Home, Work, saved places, recents), one per city, nearest to the phone first. Areas already on the phone are
 * left out. Pure, so it is worked out the same with or without a connection.
 */
object AreaSuggestions {
    const val MAX = 4

    /** Places outside [KnownAreas] this close together are one suggestion. */
    const val UNNAMED_CLUSTER_METRES = 25_000.0

    /** The box an unnamed place is checked against downloads with, until Photon gives its real one. */
    const val UNNAMED_RADIUS_METRES = 10_000.0

    /** A download holding this much of an area means the area is on the phone. */
    const val COVERED_FRACTION = 0.8

    fun suggest(
        anchors: List<PlaceAnchor>,
        downloaded: List<DownloadedArea>,
        areas: List<KnownArea> = KnownAreas.AUSTRALIA,
        max: Int = MAX,
    ): List<AreaSuggestion> {
        val groups = mutableListOf<Group>()
        for (a in anchors) {
            val known = areas.filter { a.point in it.area }.minByOrNull { it.area.degreesSquared }
            val group = if (known != null) {
                groups.firstOrNull { it.known == known } ?: Group(known, known.area.center).also(groups::add)
            } else {
                groups.firstOrNull { it.known == null && Geo.distanceMetres(it.point, a.point) <= UNNAMED_CLUSTER_METRES }
                    ?: Group(null, a.point).also(groups::add)
            }
            group.add(a)
        }

        val here = anchors.firstOrNull { it.kind == PlaceAnchor.Kind.HERE }?.point
        val kept = groups.filterNot { g ->
            if (g.known != null) isCovered(g.known.name, g.known.area, downloaded)
            else isCovered(null, Bbox.around(g.point, UNNAMED_RADIUS_METRES), downloaded)
        }
        val ordered = if (here != null) {
            kept.sortedWith(compareBy<Group> { it.kind != PlaceAnchor.Kind.HERE }.thenBy { Geo.distanceMetres(here, it.point) })
        } else {
            kept.sortedWith(compareBy<Group> { it.kind }.thenByDescending { it.count })
        }
        return ordered.take(max).map { g ->
            if (g.known != null) AreaSuggestion.Known(g.known, g.kind) else AreaSuggestion.Unnamed(g.point, g.kind)
        }
    }

    /**
     * Whether an area is on the phone already: a download under the same [name], or one holding most of [area]
     * ([COVERED_FRACTION]). A small piece of a city (a "Map area" of its centre) doesn't count.
     */
    fun isCovered(name: String?, area: Bbox, downloaded: List<DownloadedArea>): Boolean = downloaded.any { d ->
        (name != null && d.name.trim().equals(name.trim(), ignoreCase = true)) ||
            overlap(area, d.area) >= COVERED_FRACTION * area.degreesSquared
    }

    private class Group(val known: KnownArea?, val point: LatLng) {
        var kind: PlaceAnchor.Kind = PlaceAnchor.Kind.RECENT
        var count = 0

        fun add(a: PlaceAnchor) {
            if (a.kind < kind) kind = a.kind
            count++
        }
    }

    private fun overlap(a: Bbox, b: Bbox): Double {
        val w = minOf(a.east, b.east) - maxOf(a.west, b.west)
        val h = minOf(a.north, b.north) - maxOf(a.south, b.south)
        return if (w > 0 && h > 0) w * h else 0.0
    }

    private val Bbox.degreesSquared: Double get() = (east - west) * (north - south)
}
