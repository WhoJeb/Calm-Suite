package app.calm.maps.ui.navigation

import app.calm.maps.core.driving.Alert
import app.calm.maps.core.driving.AlertChip
import app.calm.maps.core.driving.AlertShape
import app.calm.maps.core.driving.AlertSource
import app.calm.maps.core.driving.AlertType
import app.calm.maps.core.driving.Licence
import app.calm.maps.core.driving.SpeedRing
import app.calm.maps.core.driving.Validity
import app.calm.maps.core.driving.nextAlertAhead
import app.calm.maps.core.driving.speedRing
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.guidance.GuidanceCards
import app.calm.maps.core.guidance.ThenCardState
import app.calm.maps.core.trip.Route
import app.calm.maps.data.routing.RouteProgress
import app.calm.maps.data.routing.wholeMinutes
import java.time.Instant
import java.time.LocalDateTime
import kotlin.math.abs
import kotlin.math.min

/**
 * Everything the navigation screen draws at one moment: the `:core` state it is built from, plus the numbers for the
 * bottom strip. ADR 0004 decision 5 has the navigation foreground service publish this; until that service exists,
 * [DemoDrive] makes it up.
 */
data class NavFrame(
    val cards: GuidanceCards,
    val ring: SpeedRing,
    val alert: AlertChip?,
    val arrival: LocalDateTime,
    val minutesLeft: Int,
    val distanceLeft: String,
    val position: LatLng,
    val bearing: Double,
    val arrived: Boolean,
)

/**
 * DEMO DRIVE: a pretend car driven along the route, standing in for Ferrostar and GPS (ADR 0004 decision 3) so the
 * navigation screen can be seen working with no phone in a car. It cruises at [CRUISE_KMH], slows for turns, and
 * reads a made-up speed limit and one made-up speed camera, so the Then card, the speed ring (including red over the
 * limit) and the camera chip all show. Nothing here is real driving data. Delete it when the service lands.
 *
 * Not thread-safe: step it from one coroutine.
 */
class DemoDrive(private val route: Route, private val departure: LocalDateTime) {
    private val progress = RouteProgress(route)
    private val total = route.distanceMetres.takeIf { it > 0 } ?: progress.shapeLengthMetres
    /** Router distances and the shape's own length can differ a little; positions are scaled onto the shape. */
    private val shapeScale = if (total > 0) progress.shapeLengthMetres / total else 1.0
    private var along = 0.0
    private var speedKmh = 0.0
    private var elapsedSeconds = 0.0
    private var thenState = ThenCardState.START

    /** A pretend fixed camera 700 m in, or halfway on a shorter route. */
    private val demoCamera: Alert? = progress.pointAt(min(700.0, total / 2) * shapeScale)?.let { at ->
        Alert(
            id = "demo-camera",
            type = AlertType.FIXED,
            shape = AlertShape.Point(at),
            validity = Validity.ALWAYS,
            source = AlertSource.YOU,
            licence = Licence.YOURS,
            fetchedAt = Instant.EPOCH,
            label = "Demo camera",
        )
    }

    /** Moves the car on by [seconds] and returns what the screen should show. */
    fun step(seconds: Double): NavFrame {
        val maneuvers = route.maneuvers
        val nextIndex = RouteProgress.nextManeuverIndex(route, along)
        val toNext = nextIndex?.let { maneuvers[it].distanceAlongRouteMetres - along } ?: 0.0
        // Slow to 20 km/h for the last 60 m before a turn, then pick up again.
        val target = when {
            nextIndex == null -> 0.0
            toNext < 60.0 -> 20.0
            else -> CRUISE_KMH
        }
        speedKmh += (target - speedKmh).coerceIn(-ACCEL_KMH_PER_S * seconds, ACCEL_KMH_PER_S * seconds)
        along = (along + speedKmh / 3.6 * seconds).coerceAtMost(total)
        elapsedSeconds += seconds
        return frame()
    }

    /** The current frame without moving. */
    fun frame(): NavFrame {
        val maneuvers = route.maneuvers
        val nextIndex = RouteProgress.nextManeuverIndex(route, along)
        val arrived = nextIndex == null
        val current = nextIndex ?: maneuvers.lastIndex
        val toCurrent = if (arrived) 0.0 else maneuvers[current].distanceAlongRouteMetres - along
        val step = thenState.update(maneuvers, current, toCurrent, speedKmh / 3.6)
        thenState = step.state

        val limit = limitAt(along)
        val alert = nextAlertAhead(
            route = route.geometry,
            progressMetres = along * shapeScale,
            alerts = listOfNotNull(demoCamera),
            now = Instant.EPOCH,
            limitAt = { shapeAlong -> limitAt(shapeAlong / shapeScale) },
        )
        val leftMetres = (total - along).coerceAtLeast(0.0)
        val leftSeconds = if (total > 0) route.durationSeconds * leftMetres / total else 0.0
        val at = progress.pointAt(along * shapeScale) ?: route.geometry.firstOrNull() ?: LatLng(0.0, 0.0)
        return NavFrame(
            cards = step.cards,
            ring = speedRing(speedKmh, limit),
            alert = alert,
            arrival = departure.plusSeconds((elapsedSeconds + leftSeconds).toLong()),
            minutesLeft = if (arrived) 0 else wholeMinutes(leftSeconds),
            distanceLeft = navDistance(leftMetres),
            position = at,
            bearing = progress.bearingAt(along * shapeScale) ?: 0.0,
            arrived = arrived || abs(total - along) < 1.0,
        )
    }

    /** The made-up limit on the street the route is on at [routeAlong] metres. */
    private fun limitAt(routeAlong: Double): Int {
        val street = route.maneuvers.lastOrNull { it.distanceAlongRouteMetres <= routeAlong && it.streetName != null }?.streetName
        return DEMO_LIMITS[street] ?: DEFAULT_LIMIT
    }

    companion object {
        const val CRUISE_KMH = 52.0
        private const val ACCEL_KMH_PER_S = 8.0
        private const val DEFAULT_LIMIT = 60

        /** Made-up limits: King St at 40 so the demo goes over and the ring turns red. */
        private val DEMO_LIMITS = mapOf("King St" to 40)
    }
}
