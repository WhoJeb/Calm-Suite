package app.calm.maps.data.routing

import app.calm.maps.core.search.ResultLineFormatter
import app.calm.maps.core.trip.ManeuverModifier
import app.calm.maps.core.trip.ManeuverType
import app.calm.maps.core.trip.Avoid
import app.calm.maps.core.trip.CrossingTurns
import app.calm.maps.core.trip.Route
import java.time.LocalDateTime
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * One row of the route preview's choices (mockup 05): "4 min", "+1", "1.2 km · via King St", "Arrive 9:45".
 * Typical times from the router's road speeds, never live traffic (ADR 0004 "No live traffic").
 *
 * @property minutes the trip's time in whole minutes (at least 1).
 * @property extraMinutes minutes more than the fastest choice; 0 for the fastest.
 * @property via the road the route mostly takes, if it names one.
 * @property fewestTurns this choice has strictly fewer turns than every other (never said of the fastest).
 */
data class RouteChoice(
    val route: Route,
    val minutes: Int,
    val extraMinutes: Int,
    val distance: String,
    val via: String?,
    val arrival: LocalDateTime,
    val fastest: Boolean,
    val fewestTurns: Boolean,
    /** How many right turns across traffic this choice saves over the fastest. */
    val fewerRightTurns: Int = 0,
)

/** The choices for [routes] leaving at [departure], fastest first. */
fun routeChoices(routes: List<Route>, departure: LocalDateTime): List<RouteChoice> {
    if (routes.isEmpty()) return emptyList()
    val sorted = routes.sortedBy { it.durationSeconds }
    val fastestMinutes = wholeMinutes(sorted.first().durationSeconds)
    val turns = sorted.map { turnCount(it) }
    val rights = sorted.map(CrossingTurns::rightTurns)
    return sorted.mapIndexed { i, route ->
        val minutes = wholeMinutes(route.durationSeconds)
        RouteChoice(
            route = route,
            minutes = minutes,
            extraMinutes = (minutes - fastestMinutes).coerceAtLeast(0),
            distance = ResultLineFormatter.distance(route.distanceMetres),
            via = mainRoad(route),
            arrival = departure.plusSeconds(route.durationSeconds.roundToLong()),
            fastest = i == 0,
            fewestTurns = i > 0 && turns.indices.all { j -> j == i || turns[i] < turns[j] },
            fewerRightTurns = (rights.first() - rights[i]).coerceAtLeast(0),
        )
    }
}

/** Which of [routes] is picked to begin with: the fastest, or with [Avoid.RIGHT_TURNS] the best by [CrossingTurns.isBetter]. */
fun preferredRoute(routes: List<Route>, avoid: Set<Avoid>): Int {
    if (Avoid.RIGHT_TURNS !in avoid || routes.isEmpty()) return 0
    val fastest = routes.indices.minBy { routes[it].durationSeconds }
    return routes.indices.fold(fastest) { best, i ->
        if (CrossingTurns.isBetter(routes[i], routes[best], routes[fastest].durationSeconds)) i else best
    }
}

/** "4 min", "1 h", "1 h 5 min". */
fun formatMinutes(minutes: Int): String = when {
    minutes < 60 -> "$minutes min"
    minutes % 60 == 0 -> "${minutes / 60} h"
    else -> "${minutes / 60} h ${minutes % 60} min"
}

/** A duration in whole minutes, rounded, at least 1. */
fun wholeMinutes(seconds: Double): Int = (seconds / 60.0).roundToInt().coerceAtLeast(1)

/** The named street the route spends the most distance on. */
fun mainRoad(route: Route): String? = route.maneuvers
    .filter { it.type != ManeuverType.ARRIVE && it.streetName != null }
    .groupBy { it.streetName!! }
    .mapValues { (_, ms) -> ms.sumOf { it.distanceToNextMetres } }
    .maxByOrNull { it.value }
    ?.key

/** Manoeuvres that change direction (not depart, arrive, a new name or carrying straight on). */
fun turnCount(route: Route): Int = route.maneuvers.count { m ->
    when (m.type) {
        ManeuverType.DEPART, ManeuverType.ARRIVE, ManeuverType.NEW_NAME -> false
        ManeuverType.CONTINUE -> m.modifier != null && m.modifier != ManeuverModifier.STRAIGHT
        else -> true
    }
}
