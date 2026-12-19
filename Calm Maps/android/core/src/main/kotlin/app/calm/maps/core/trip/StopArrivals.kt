package app.calm.maps.core.trip

/**
 * Reaching a stop along the way on a trip of several stops (not the destination, which is the drive's own arrival).
 *
 * @property stopIndex which of the driven trip's stops, counting from 0.
 * @property name the stop's name, if it has one.
 * @property nextName the next stop's name, if it has one.
 */
data class StopArrival(val stopIndex: Int, val name: String?, val nextName: String?) {
    /** "You've reached Servo. Next, Mum's." The drive then carries on to the next leg. */
    val spoken: String
        get() = "You've reached ${name ?: "your stop"}. " + (nextName?.let { "Next, $it." } ?: "On to the next stop.")
}

/** The leg the manoeuvre at [maneuverIndex] (an index into [Route.maneuvers]) belongs to; the last leg past the end. */
fun Route.legOf(maneuverIndex: Int): Int {
    var end = 0
    legs.forEachIndexed { i, leg ->
        end += leg.maneuvers.size
        if (maneuverIndex < end) return i
    }
    return (legs.size - 1).coerceAtLeast(0)
}

/**
 * The stops along the way passed as the next manoeuvre moved from [fromManeuver] to [toManeuver]: every leg finished
 * in between, except the last (its end is the destination). Usually one; more if fixes skipped ahead.
 */
fun stopsReached(route: Route, fromManeuver: Int, toManeuver: Int): List<StopArrival> {
    val from = route.legOf(fromManeuver)
    val to = minOf(route.legOf(toManeuver), route.legs.size - 1)
    return (from until to).map { i ->
        StopArrival(stopIndex = i, name = route.legs[i].stopName(), nextName = route.legs.getOrNull(i + 1)?.stopName())
    }
}

private fun Leg.stopName(): String? = maneuvers.lastOrNull { it.type == ManeuverType.ARRIVE }?.stopName
