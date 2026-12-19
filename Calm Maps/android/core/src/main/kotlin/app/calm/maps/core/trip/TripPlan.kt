package app.calm.maps.core.trip

import app.calm.maps.core.geo.LatLng

/*
 * Planning on the route preview (mockup 05). While planning, the start is the plan's first stop, usually "Your
 * location" ([Stop.isHere]), so dragging and Reverse treat it like any other stop. The router is then asked for the
 * route from the first stop through the rest; a drive follows that [Trip] of the stops after the start.
 */

/** What to ask the router for: from [start] through [trip]'s stops. */
data class RoutedPlan(val start: LatLng, val trip: Trip)

/** This plan as the router wants it: from its first stop through the rest. Null with nowhere to go yet. */
fun Trip.routed(): RoutedPlan? {
    if (stops.size < 2) return null
    return RoutedPlan(stops.first().position, copy(stops = stops.drop(1)))
}

/** "Your location" moved to [position] (a new fix); every other stop stays as it was. */
fun Trip.withHereAt(position: LatLng): Trip =
    copy(stops = stops.map { if (it.isHere) it.copy(position = position) else it })

/**
 * A drive of this trip picked up again after [reached] of its stops: from "Your location" (last known at [here]) to
 * the stops not yet reached, with the trip's mode, avoid options and name. It leaves now.
 */
fun Trip.resumePlan(reached: Int, here: LatLng): Trip =
    copy(stops = listOf(Stop.here(here)) + stops.drop(reached.coerceAtLeast(0)), departure = null)

/**
 * The name "Save trip" offers: "To Mum's via Servo", "To Mum's via Servo and Work", or with more stops (or stops with
 * no name) "To Mum's, 5 stops"; "Trip of 3 stops" when the destination has no name. "Your location" doesn't count.
 */
fun Trip.suggestedName(): String {
    val ahead = stops.filterNot { it.isHere }
    val destination = ahead.lastOrNull()?.takeIf { it == stops.last() }?.name
    val via = ahead.dropLast(1).map { it.name }
    val count = if (ahead.size == 1) "1 stop" else "${ahead.size} stops"
    return when {
        destination == null -> "Trip of $count"
        via.isEmpty() -> "To $destination"
        via.size <= 2 && via.all { it != null } -> "To $destination via ${via.joinToString(" and ")}"
        else -> "To $destination, $count"
    }
}
