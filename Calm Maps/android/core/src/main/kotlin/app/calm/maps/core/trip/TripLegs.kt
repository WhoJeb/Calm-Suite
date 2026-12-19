package app.calm.maps.core.trip

import app.calm.maps.core.search.ResultLineFormatter
import kotlin.math.roundToInt

/** Each leg as "2.1 km · 6 min": the distance and typical time between two neighbouring stops. */
fun Route.legSummaries(): List<String> = legs.map { leg ->
    ResultLineFormatter.distance(leg.distanceMetres) + " \u00B7 " + legMinutes(leg.durationSeconds)
}

/**
 * The line under each of a plan's [stopCount] stops on the route preview: the leg that reaches it, so the first stop
 * (the start) has none. Only a trip with more than one leg shows them; a one-stop trip keeps mockup 05's look, with its
 * time in the sheet. A route whose legs don't line up with the stops (the plan changed since) shows none.
 */
fun stopLegLines(stopCount: Int, route: Route?): List<String?> {
    val summaries = route?.legSummaries()
    if (summaries == null || summaries.size < 2 || summaries.size != stopCount - 1) return List(stopCount) { null }
    return listOf(null) + summaries
}

/** "6 min", "1 h", "1 h 5 min": whole minutes, at least 1. */
private fun legMinutes(seconds: Double): String {
    val minutes = (seconds / 60.0).roundToInt().coerceAtLeast(1)
    return when {
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0 -> "${minutes / 60} h"
        else -> "${minutes / 60} h ${minutes % 60} min"
    }
}
