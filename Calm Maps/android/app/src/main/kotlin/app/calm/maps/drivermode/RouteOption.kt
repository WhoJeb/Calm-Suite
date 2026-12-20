package app.calm.maps.drivermode

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.trip.ActiveTrip
import app.calm.maps.core.trip.chosenStart
import app.calm.maps.core.trip.TravelMode
import app.calm.maps.core.trip.Trip
import app.calm.maps.core.trip.routed

/**
 * Driver mode's "Your route to …" (ADR 0009 amendment 2026-12-19): the road route pace notes can ride along on. The
 * drive in progress comes first, else the drive being planned on the route preview (the trip after its start).
 * Walks and rides have none.
 *
 * @property driving the trip is being driven now (else the navigation screen routes and starts it).
 * @property start the planned trip's chosen start ("Choose a start"), if it has one; else it starts from the phone.
 */
data class RouteOption(val trip: Trip, val title: String, val driving: Boolean, val start: LatLng? = null) {
    companion object {
        fun of(drive: Trip?, planned: ActiveTrip?): RouteOption? {
            if (drive != null) return if (drive.mode == TravelMode.DRIVING) RouteOption(drive, title(drive), driving = true) else null
            val plan = planned?.takeUnless { it.driving }?.trip?.takeIf { it.mode == TravelMode.DRIVING } ?: return null
            val trip = plan.routed()?.trip ?: return null
            return RouteOption(trip, title(trip), driving = false, start = plan.chosenStart)
        }

        private fun title(trip: Trip) = "Your route to " + (trip.destination?.name ?: "your destination")
    }
}
