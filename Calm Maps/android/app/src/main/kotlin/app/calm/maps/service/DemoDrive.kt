package app.calm.maps.service

import app.calm.maps.core.driving.Alert
import app.calm.maps.core.driving.AlertShape
import app.calm.maps.core.driving.AlertSource
import app.calm.maps.core.driving.AlertType
import app.calm.maps.core.driving.Licence
import app.calm.maps.core.driving.Validity
import app.calm.maps.core.trip.GpsFix
import app.calm.maps.core.trip.ManeuverType
import app.calm.maps.core.trip.RoadEdge
import app.calm.maps.core.trip.Route
import app.calm.maps.core.trip.RouteSpeedLimits
import app.calm.maps.data.routing.RouteProgress
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.time.Instant

/**
 * DEMO DRIVE, for testing at a desk (a debug toggle: long-press Start on the route preview, or the route button while
 * navigating). A pretend car drives the route and reports GPS fixes, which go through the same tracking, Then card,
 * speed ring, voice and notification as a real drive. It cruises at [CRUISE_KMH] and slows for turns.
 *
 * Its speed limits and its one speed camera are made up, and agree with each other: the limits come from street names
 * ([limits]: King St at 40 so the ring turns red, else 60), and the camera sits near the end of the first stretch with
 * one limit, so while its chip shows ("Camera 250 m · 60"), the ring shows the same limit. Nothing here is real data.
 *
 * Not thread-safe: step it from one coroutine.
 */
class DemoDrive(private val route: Route) {
    private val progress = RouteProgress(route)
    private val total = route.distanceMetres.takeIf { it > 0 } ?: progress.shapeLengthMetres
    /** Router distances and the shape's own length can differ a little; positions are scaled onto the shape. */
    private val shapeScale = if (total > 0) progress.shapeLengthMetres / total else 1.0
    private var along = 0.0
    private var speedKmh = 0.0
    private var elapsedMillis = 0L

    /** Made-up limits by street, one stretch per manoeuvre. */
    val limits: RouteSpeedLimits = RouteSpeedLimits.fromEdges(
        route.maneuvers.filter { it.type != ManeuverType.ARRIVE && it.distanceToNextMetres > 0.0 }
            .map { RoadEdge(it.distanceToNextMetres, DEMO_LIMITS[it.streetName] ?: DEFAULT_LIMIT, it.streetName) },
        total,
    )

    /**
     * A pretend fixed camera [CAMERA_BEFORE_END_METRES] before the end of the first stretch of at least
     * [MIN_CAMERA_STRETCH_METRES] with one limit, so the chip's limit and the ring's agree while it shows.
     */
    val camera: Alert? = limits.stretches
        .firstOrNull { it.toMetres - it.fromMetres >= MIN_CAMERA_STRETCH_METRES && it.limitKmh != null }
        ?.let { stretch -> progress.pointAt((stretch.toMetres - CAMERA_BEFORE_END_METRES) * shapeScale) }
        ?.let { at ->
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

    /** Fixes every [tickMillis], until the car has stopped at the end (and a few more, so arrival is seen). */
    fun fixes(tickMillis: Long = 500L): Flow<GpsFix> = flow {
        emit(fix())
        var stoppedTicks = 0
        while (stoppedTicks < 6) {
            delay(tickMillis)
            emit(step(tickMillis / 1000.0))
            if (along >= total && speedKmh <= 0.0) stoppedTicks++
        }
    }

    /** Moves the car on by [seconds] and reports where it is. */
    fun step(seconds: Double): GpsFix {
        val nextIndex = RouteProgress.nextManeuverIndex(route, along)
        val toNext = nextIndex?.let { route.maneuvers[it].distanceAlongRouteMetres - along } ?: 0.0
        // Slow to 20 km/h for the last 60 m before a turn, then pick up again; stop at the end.
        val target = when {
            nextIndex == null || along >= total -> 0.0
            route.maneuvers[nextIndex].type == ManeuverType.ARRIVE && toNext < 60.0 -> 10.0
            toNext < 60.0 -> 20.0
            else -> CRUISE_KMH
        }
        speedKmh += (target - speedKmh).coerceIn(-ACCEL_KMH_PER_S * seconds, ACCEL_KMH_PER_S * seconds)
        along = (along + speedKmh / 3.6 * seconds).coerceAtMost(total)
        if (along >= total) speedKmh = 0.0
        elapsedMillis += (seconds * 1000).toLong()
        return fix()
    }

    private fun fix(): GpsFix {
        val shapeAlong = along * shapeScale
        return GpsFix(
            position = progress.pointAt(shapeAlong) ?: route.geometry.first(),
            timeMillis = elapsedMillis,
            speedMps = speedKmh / 3.6,
            bearingDegrees = progress.bearingAt(shapeAlong),
            accuracyMetres = 5.0,
        )
    }

    companion object {
        const val CRUISE_KMH = 52.0
        private const val ACCEL_KMH_PER_S = 8.0
        private const val DEFAULT_LIMIT = 60
        private const val MIN_CAMERA_STRETCH_METRES = 150.0
        private const val CAMERA_BEFORE_END_METRES = 50.0

        /** Made-up limits: King St at 40 so the demo goes over and the ring turns red. */
        private val DEMO_LIMITS = mapOf("King St" to 40)
    }
}
