package app.calm.maps.core.trip

import app.calm.maps.core.geo.LatLng

/**
 * The trip in progress, kept on the phone as it changes so backing out by accident or the app being closed can bring
 * it back with "Resume trip?" (ADR 0007 decision 3).
 *
 * While planning ([driving] false), [trip] is the route preview's plan, its start included. Once driving, [trip] is the
 * trip being driven (the stops after the start) and [reached] counts the stops already passed.
 */
data class ActiveTrip(val trip: Trip, val driving: Boolean, val reached: Int = 0) {
    /** The plan to open on the route preview to carry on, from [here] (where the phone is now). */
    fun resume(here: LatLng): Trip = if (driving) trip.resumePlan(reached, here) else trip.withHereAt(here)

    /** Whether Home offers it back: a drive with stops still to reach, or a plan with more than one stop. */
    val worthResuming: Boolean
        get() = if (driving) reached < trip.stops.size else trip.stops.count { !it.isHere } >= 2
}
