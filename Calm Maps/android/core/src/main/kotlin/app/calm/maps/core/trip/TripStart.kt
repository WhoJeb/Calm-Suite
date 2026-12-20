package app.calm.maps.core.trip

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng

/*
 * Where a planned trip starts before there's a fix (ADR 0007 amendment 2026-12-20 (3)). The route preview never
 * routes from the map's centre: from a place card the map has just moved to the place, so the trip would start at
 * its own destination.
 */

/** What the route preview knows about where the phone is. */
enum class Whereabouts {
    /** A fix under 2 minutes old. */
    KNOWN,

    /** Location is allowed, but no fix has come yet. */
    WAITING,

    /** Location permission was refused. */
    LOCATION_OFF,
}

/** Which start a planned trip uses, whether it can be routed yet, and what the stop row and sheet say. */
enum class TripStart(
    /** Whether the router may be asked for the route now. */
    val canRoute: Boolean,
    /** What the "Your location" row says; null when the plan has no such stop. */
    val hereLabel: String?,
    /** The sheet's label in place of "N routes" while there's nothing to route; null when routing. */
    val sheetLabel: String?,
    /** A line in the sheet saying what happens next; null when routing. */
    val note: String?,
    /** Offer "Allow" (the location prompt). */
    val offerAllow: Boolean,
    /** Offer "Choose a start" (search, as "+ Stop" does). */
    val offerChoose: Boolean,
) {
    /** From the phone's position: there's a fix. */
    HERE(true, "Your location", null, null, offerAllow = false, offerChoose = false),

    /** From a place the user chose; the plan has no "Your location" stop. */
    CHOSEN(true, null, null, null, offerAllow = false, offerChoose = false),

    /** Location is allowed but there's no fix yet: nothing is routed until one comes. */
    WAITING(
        false, "Waiting for your location", "Waiting for your location",
        "The route comes as soon as the phone knows where you are.",
        offerAllow = false, offerChoose = true,
    ),

    /** Location was refused: nothing is routed until it's allowed or a start is chosen. */
    LOCATION_OFF(
        false, "Location is off", "No start yet",
        "Allow location to start from where you are, or choose a start.",
        offerAllow = true, offerChoose = true,
    ),
    ;

    companion object {
        /** The start for [trip]: a plan with a "Your location" stop anywhere in it goes by [whereabouts]. */
        fun of(trip: Trip, whereabouts: Whereabouts): TripStart = when {
            trip.stops.none { it.isHere } -> CHOSEN
            whereabouts == Whereabouts.KNOWN -> HERE
            whereabouts == Whereabouts.WAITING -> WAITING
            else -> LOCATION_OFF
        }
    }
}

/** What to ask the router for, from this plan's first stop, once [start] allows it; else null. */
fun Trip.routedFrom(start: TripStart): RoutedPlan? = if (start.canRoute) routed() else null

/** "Choose a start": [stop] takes the place of "Your location"; a plan without one gets it as its first stop. */
fun Trip.withStart(stop: Stop): Trip {
    val at = stops.indexOfFirst { it.isHere }
    return if (at < 0) add(stop, at = 0) else copy(stops = stops.toMutableList().apply { set(at, stop) })
}

/** The place the user chose to start from ("Choose a start"); null when the plan starts from "Your location". */
val Trip.chosenStart: LatLng?
    get() = if (stops.none { it.isHere }) stops.firstOrNull()?.position else null

/**
 * Where a drive starts when the navigation screen has to route it itself (reopened with no drive, or Driver mode's
 * "Your route to …"): a chosen start first, else a fix; with neither it waits, saying why, and never uses the map's
 * centre (ADR 0007 amendment 2026-12-20 (3)).
 */
sealed interface DriveStart {
    data class From(val position: LatLng) : DriveStart

    /** No start yet: [start] is [TripStart.WAITING] or [TripStart.LOCATION_OFF]. */
    data class Wait(val start: TripStart) : DriveStart {
        /** What the waiting card says. */
        val message: String get() = start.hereLabel.orEmpty()
    }

    companion object {
        fun of(chosen: LatLng?, fix: LatLng?, allowed: Boolean): DriveStart = when {
            chosen != null -> From(chosen)
            fix != null -> From(fix)
            allowed -> Wait(TripStart.WAITING)
            else -> Wait(TripStart.LOCATION_OFF)
        }
    }
}

/**
 * Which fixes become the start while the route preview is open. A sharp fix is used at once. While waiting, a rough
 * one (a network fix, or approximate location only) is used after [PATIENCE_MILLIS]; a sharp one that then lands
 * [MOVED_METRES] or more away replaces it, once.
 */
object StartFix {
    /** A fix this sharp (or with no accuracy given) is good enough to route from straight away. */
    const val SHARP_METRES = 100.0

    /** How long to wait for a sharp fix before using a rough one. */
    const val PATIENCE_MILLIS = 10_000L

    /** A sharp fix this close to the start already used doesn't re-route. */
    const val MOVED_METRES = 30.0

    /** What to do with a fix: [use] it as the start; [done] when no later fix needs looking at. */
    data class Step(val use: Boolean, val done: Boolean)

    /** What to do with [fix], given the fix the start is at now ([current], null while waiting) and how long it's waited. */
    fun next(fix: GpsFix, current: GpsFix?, waitedMillis: Long): Step {
        val sharp = (fix.accuracyMetres ?: 0.0) <= SHARP_METRES
        return when {
            current == null && sharp -> Step(use = true, done = true)
            current == null -> Step(use = waitedMillis >= PATIENCE_MILLIS, done = false)
            !sharp -> Step(use = false, done = false)
            else -> Step(use = Geo.distanceMetres(fix.position, current.position) >= MOVED_METRES, done = true)
        }
    }
}
