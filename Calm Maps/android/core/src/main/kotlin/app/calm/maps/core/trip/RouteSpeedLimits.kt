package app.calm.maps.core.trip

/**
 * One road edge the route runs along, as the router's map matching reports it (Valhalla `/trace_attributes`:
 * `edge.length`, `edge.speed_limit`, `edge.names`), in driving order.
 *
 * @property limitKmh OpenStreetMap's `maxspeed` for the edge; null when the map has none.
 */
data class RoadEdge(val lengthMetres: Double, val limitKmh: Int?, val name: String? = null)

/** A stretch of the route with one limit, in route metres from the start. */
data class LimitStretch(val fromMetres: Double, val toMetres: Double, val limitKmh: Int?)

/**
 * The speed limit along a route (ADR 0008 point 5): what the Speed ring shows at the car's progress, and what an alert
 * chip shows for a camera with no limit of its own. Unknown stretches are null, so the ring shows "?" there.
 */
class RouteSpeedLimits private constructor(val stretches: List<LimitStretch>) {

    /** The limit [alongMetres] from the start of the route; past either end, the nearest stretch's. */
    fun limitAt(alongMetres: Double): Int? {
        if (stretches.isEmpty()) return null
        return (stretches.firstOrNull { alongMetres < it.toMetres } ?: stretches.last()).limitKmh
    }

    companion object {
        /** No limits known: every point is "?". */
        val NONE = RouteSpeedLimits(emptyList())

        /**
         * The limits for a route of [routeMetres] from its [edges] in order. The edges' lengths are stretched to the
         * route's own length (map matching and the route can differ by a few metres), and neighbouring edges with the
         * same limit join into one stretch.
         */
        fun fromEdges(edges: List<RoadEdge>, routeMetres: Double): RouteSpeedLimits {
            val total = edges.sumOf { it.lengthMetres }
            if (edges.isEmpty() || total <= 0.0) return NONE
            val scale = if (routeMetres > 0.0) routeMetres / total else 1.0
            val stretches = mutableListOf<LimitStretch>()
            var along = 0.0
            for (edge in edges) {
                val end = along + edge.lengthMetres * scale
                val last = stretches.lastOrNull()
                if (last != null && last.limitKmh == edge.limitKmh) {
                    stretches[stretches.lastIndex] = last.copy(toMetres = end)
                } else {
                    stretches += LimitStretch(along, end, edge.limitKmh)
                }
                along = end
            }
            return RouteSpeedLimits(stretches)
        }
    }
}
