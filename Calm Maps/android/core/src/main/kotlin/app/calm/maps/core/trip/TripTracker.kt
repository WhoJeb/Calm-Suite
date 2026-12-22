package app.calm.maps.core.trip

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.geo.METRES_PER_DEGREE
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot

/** One reading of where the phone is, from GPS or the network, in `:core` terms. */
data class GpsFix(
    val position: LatLng,
    /** When it was taken, in milliseconds of any steady clock (only differences are used). */
    val timeMillis: Long,
    /** Ground speed, if the receiver gave one. */
    val speedMps: Double? = null,
    /** Direction of travel, degrees clockwise from north, if the receiver gave one. */
    val bearingDegrees: Double? = null,
    /** The radius the fix is probably within, if known. */
    val accuracyMetres: Double? = null,
)

/**
 * The tunable numbers for following a route, in one place (tune on real drives).
 *
 * @property offRouteMetres a fix further than this from the route counts as off it...
 * @property offRouteSeconds ...once it has been off for longer than this.
 * @property maxUsableAccuracyMetres fixes vaguer than this don't start or end the off-route clock.
 * @property arrivalMetres this close to the destination, along the route or as the crow flies, is arrived.
 * @property backtrackMetres how far back along the route a fix may snap (GPS jitter); progress itself never goes back.
 * @property besideRoadMetres a car further than this from the route (or than the fix is accurate to) is off the road
 *   itself: in a servo or a car park, though not yet [offRouteMetres] away.
 * @property stoppedMps slower than this is stopped.
 * @property pulledOverSeconds stopped beside the road for this long is pulled over.
 * @property speedHoldSeconds how long the receiver's last speed stands in for fixes that come without one.
 * @property minReachMetres how far ahead of the last progress a fix may snap, at least; more at speed and after a gap.
 */
data class TrackingRules(
    val offRouteMetres: Double = 40.0,
    val offRouteSeconds: Double = 5.0,
    val maxUsableAccuracyMetres: Double = 50.0,
    val arrivalMetres: Double = 30.0,
    val backtrackMetres: Double = 30.0,
    val minReachMetres: Double = 200.0,
    val besideRoadMetres: Double = 15.0,
    val stoppedMps: Double = 1.5,
    val pulledOverSeconds: Double = 10.0,
    val speedHoldSeconds: Double = 5.0,
)

/** Where the trip is on its route. */
enum class TrackingStatus { ON_ROUTE, OFF_ROUTE, ARRIVED }

/**
 * Where the car is on the route after a fix (ADR 0004 decision 3, done in `:core`; see [TripTracker]).
 *
 * Distances are in the router's metres (the ones manoeuvres are measured in), so they line up with the turn card.
 *
 * @property alongMetres how far along the route the car is.
 * @property snapped the point on the route the fix was snapped to.
 * @property offsetMetres how far the fix was from the route.
 * @property routeBearing the route's direction at [snapped], degrees clockwise from north.
 * @property maneuverIndex the next manoeuvre, an index into [Route.maneuvers]; the last one once arrived.
 * @property distanceToManeuverMetres along the route to that manoeuvre.
 * @property legIndex the leg being driven: also how many stops have been passed.
 * @property speedMps the speed to use for guidance: the fix's own, else worked out from the last two fixes.
 */
data class TripProgress(
    val status: TrackingStatus,
    val alongMetres: Double,
    val snapped: LatLng,
    val offsetMetres: Double,
    val routeBearing: Double,
    val maneuverIndex: Int,
    val distanceToManeuverMetres: Double,
    val legIndex: Int,
    val remainingMetres: Double,
    val remainingSeconds: Double,
    val speedMps: Double,
    /** The fix this was worked out from; null for [TripTracker.start]. */
    val fix: GpsFix?,
    /** [alongMetres] measured along the route's drawn shape instead, for matching things to the shape (alerts). */
    val alongShapeMetres: Double = alongMetres,
    /** When the fixes first went further than [TrackingRules.offRouteMetres] from the route; null while on it. */
    val offRouteSinceMillis: Long? = null,
    /** When the receiver last gave a speed; null if it never has. */
    val speedAtMillis: Long? = null,
    /** Off the road itself, though maybe not off the route: draw the car where it is, not on the road. */
    val besideRoad: Boolean = false,
    /** When the car stopped beside the road; null while it moves or is on the road. */
    val stoppedBesideSinceMillis: Long? = null,
    /** Stopped beside the road for [TrackingRules.pulledOverSeconds]: at a servo, a shop, a rest stop. */
    val pulledOver: Boolean = false,
)

/**
 * Follows GPS fixes along one [Route]: snaps each fix to the road shape, works out progress and the next manoeuvre.
 *
 * Immutable and pure: [update] takes the previous progress and a fix and returns the next. A reroute makes a new
 * tracker for the new route.
 */
class TripTracker(val route: Route, val rules: TrackingRules = TrackingRules()) {
    private val shape = route.geometry
    private val cumulative = DoubleArray(shape.size).also { acc ->
        for (i in 1 until shape.size) acc[i] = acc[i - 1] + flatDistance(shape[i - 1], shape[i])
    }
    private val shapeLength = cumulative.lastOrNull() ?: 0.0

    /** The drawn shape's own length; [Route.distanceMetres] is the router's, which can differ a little. */
    val shapeLengthMetres: Double get() = shapeLength
    private val routeLength = route.distanceMetres.takeIf { it > 0.0 } ?: shapeLength

    /** Router metres per shape metre: the two lengths differ a little (rounding in the router's answer). */
    private val scale = if (shapeLength > 0.0) routeLength / shapeLength else 1.0

    /** Progress before any fix: at the start of the route. */
    val start: TripProgress = progressAt(alongShape = 0.0, offset = 0.0, speed = 0.0, status = TrackingStatus.ON_ROUTE, fix = null)

    fun update(previous: TripProgress, fix: GpsFix): TripProgress {
        if (previous.status == TrackingStatus.ARRIVED) return previous.copy(fix = fix, speedMps = speedOf(previous, fix), speedAtMillis = speedAt(previous, fix))
        val speed = speedOf(previous, fix)
        val previousShape = previous.alongMetres / scale
        val snap = snap(fix, previous, speed)
        val usable = (fix.accuracyMetres ?: 0.0) <= rules.maxUsableAccuracyMetres
        val away = snap.side > rules.offRouteMetres

        val offSince = when {
            !usable -> previous.offRouteSinceMillis
            away -> previous.offRouteSinceMillis ?: fix.timeMillis
            else -> null
        }
        val offLongEnough = offSince != null && fix.timeMillis - offSince > rules.offRouteSeconds * 1000
        // Off the road, progress stays where the car left it; on it, progress only goes forward.
        val alongShape = if (away) previousShape else maxOf(snap.alongShape, previousShape)
        val remaining = routeLength - alongShape * scale
        val nearEnd = (!away && remaining <= rules.arrivalMetres) ||
            (shape.isNotEmpty() && flatDistance(shape.last(), fix.position) <= rules.arrivalMetres)
        val status = when {
            nearEnd -> TrackingStatus.ARRIVED
            offLongEnough -> TrackingStatus.OFF_ROUTE
            !usable && previous.status == TrackingStatus.OFF_ROUTE -> TrackingStatus.OFF_ROUTE
            else -> TrackingStatus.ON_ROUTE
        }
        val beside = usable && snap.side > maxOf(rules.besideRoadMetres, fix.accuracyMetres ?: 0.0)
        // A vague fix (under the servo's roof) neither starts nor ends a stop.
        val stoppedSince = when {
            speed >= rules.stoppedMps || nearEnd -> null
            beside -> previous.stoppedBesideSinceMillis ?: fix.timeMillis
            usable && snap.side <= rules.besideRoadMetres -> null
            else -> previous.stoppedBesideSinceMillis
        }
        return progressAt(if (nearEnd) shapeLength else alongShape, snap.side, speed, status, fix, offSince).copy(
            speedAtMillis = speedAt(previous, fix),
            besideRoad = beside,
            stoppedBesideSinceMillis = stoppedSince,
            pulledOver = stoppedSince != null && fix.timeMillis - stoppedSince >= rules.pulledOverSeconds * 1000,
        )
    }

    /**
     * The receiver's speed. A fix without one (Wi-Fi and mobile towers never give it) keeps the receiver's last speed
     * for a few seconds: measured from the GPS fix before it, the gap between two sources a moment apart reads as a high
     * speed, and the ring jumped between 0 and that while parked. After that, the distance between the last two fixes
     * over the time between them, and only when they are further apart than they could be by error alone.
     */
    private fun speedOf(previous: TripProgress, fix: GpsFix): Double {
        fix.speedMps?.let { return it }
        val last = previous.fix ?: return 0.0
        val measured = previous.speedAtMillis
        if (measured != null && fix.timeMillis - measured <= rules.speedHoldSeconds * 1000) return previous.speedMps
        val seconds = (fix.timeMillis - last.timeMillis) / 1000.0
        if (seconds < MIN_SPEED_SECONDS) return previous.speedMps
        val moved = flatDistance(last.position, fix.position)
        val error = (last.accuracyMetres ?: 0.0) + (fix.accuracyMetres ?: 0.0)
        return if (moved <= error) 0.0 else moved / seconds
    }

    private fun speedAt(previous: TripProgress, fix: GpsFix): Long? =
        if (fix.speedMps != null) fix.timeMillis else previous.speedAtMillis

    private fun progressAt(
        alongShape: Double,
        offset: Double,
        speed: Double,
        status: TrackingStatus,
        fix: GpsFix?,
        offSince: Long? = null,
    ): TripProgress {
        val along = (alongShape * scale).coerceIn(0.0, routeLength)
        val maneuvers = route.maneuvers
        val next = maneuvers.indices.firstOrNull { i ->
            maneuvers[i].type != ManeuverType.DEPART && maneuvers[i].distanceAlongRouteMetres > along
        } ?: maneuvers.lastIndex
        val toNext = if (next < 0) 0.0 else (maneuvers[next].distanceAlongRouteMetres - along).coerceAtLeast(0.0)
        val (legIndex, remainingSeconds) = legAndTimeLeft(along)
        return TripProgress(
            status = status,
            alongMetres = along,
            snapped = pointAt(alongShape),
            offsetMetres = offset,
            routeBearing = bearingAt(alongShape),
            maneuverIndex = next.coerceAtLeast(0),
            distanceToManeuverMetres = toNext,
            legIndex = legIndex,
            remainingMetres = routeLength - along,
            remainingSeconds = remainingSeconds,
            speedMps = speed,
            fix = fix,
            offRouteSinceMillis = offSince,
            alongShapeMetres = alongShape.coerceIn(0.0, shapeLength),
        )
    }

    /** The leg at [along] and the router's time left: the rest of that leg pro rata, plus every later leg. */
    private fun legAndTimeLeft(along: Double): Pair<Int, Double> {
        var legStart = 0.0
        route.legs.forEachIndexed { i, leg ->
            val legEnd = legStart + leg.distanceMetres
            if (along < legEnd || i == route.legs.lastIndex) {
                val fractionLeft = if (leg.distanceMetres > 0.0) ((legEnd - along) / leg.distanceMetres).coerceIn(0.0, 1.0) else 0.0
                val later = route.legs.drop(i + 1).sumOf { it.durationSeconds }
                return i to leg.durationSeconds * fractionLeft + later
            }
            legStart = legEnd
        }
        return 0 to 0.0
    }

    // ------------------------------------------------------------------ the shape

    private data class Snap(val alongShape: Double, val side: Double)

    /**
     * The nearest point of the shape to [fix], looking first near the last progress: from a little behind it to as far
     * ahead as the car could have gone since the last fix. That keeps a route that passes the same spot twice (out and
     * back, a loop) on the right pass. The first fix, or one that fits nowhere near, takes the nearest anywhere.
     */
    private fun snap(fix: GpsFix, previous: TripProgress, speed: Double): Snap {
        val all = (0 until shape.size - 1).map { i ->
            val (t, side) = projectOnto(shape[i], shape[i + 1], fix.position)
            Snap(cumulative[i] + t * (cumulative[i + 1] - cumulative[i]), side)
        }.ifEmpty { listOf(Snap(0.0, shape.firstOrNull()?.let { flatDistance(it, fix.position) } ?: Double.MAX_VALUE)) }
        val nearest = all.minBy { it.side }
        val last = previous.fix ?: return nearest

        val from = previous.alongMetres / scale
        val seconds = ((fix.timeMillis - last.timeMillis) / 1000.0).coerceAtLeast(0.0)
        val reach = maxOf(rules.minReachMetres, 2 * maxOf(speed, previous.speedMps) * seconds + 100.0)
        val window = (from - rules.backtrackMetres)..(from + reach)
        val near = all.filter { it.alongShape in window }.minByOrNull { it.side }
        return when {
            near == null -> nearest
            near.side > rules.offRouteMetres && nearest.side <= rules.offRouteMetres -> nearest
            else -> near
        }
    }

    private fun pointAt(alongShape: Double): LatLng {
        if (shape.isEmpty()) return LatLng(0.0, 0.0)
        if (shape.size == 1 || alongShape <= 0.0) return shape.first()
        if (alongShape >= shapeLength) return shape.last()
        val i = segmentAt(alongShape)
        val length = cumulative[i + 1] - cumulative[i]
        val t = if (length <= 0.0) 0.0 else (alongShape - cumulative[i]) / length
        val a = shape[i]
        val b = shape[i + 1]
        return LatLng(a.lat + (b.lat - a.lat) * t, a.lng + (b.lng - a.lng) * t)
    }

    private fun bearingAt(alongShape: Double): Double {
        if (shape.size < 2) return 0.0
        var i = segmentAt(alongShape.coerceIn(0.0, shapeLength))
        // A zero-length segment has no direction: use the next one that has.
        while (i < shape.size - 2 && cumulative[i + 1] - cumulative[i] <= 0.0) i++
        val a = shape[i]
        val b = shape[i + 1]
        val dx = (b.lng - a.lng) * cos(a.lat * PI / 180.0)
        val dy = b.lat - a.lat
        return (Math.toDegrees(kotlin.math.atan2(dx, dy)) + 360.0) % 360.0
    }

    /** The last segment whose start is at or before [along]. */
    private fun segmentAt(along: Double): Int {
        var lo = 0
        var hi = shape.size - 2
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (cumulative[mid] <= along) lo = mid else hi = mid - 1
        }
        return lo
    }

    private companion object {
        /** Fixes closer together than this say nothing about speed. */
        const val MIN_SPEED_SECONDS = 0.9

        /** Where [p] falls on segment [a]–[b]: the fraction along it (0–1) and the distance to the side, in metres. */
        fun projectOnto(a: LatLng, b: LatLng, p: LatLng): Pair<Double, Double> {
            val cosLat = cos(a.lat * PI / 180.0)
            val bx = (b.lng - a.lng) * cosLat * METRES_PER_DEGREE
            val by = (b.lat - a.lat) * METRES_PER_DEGREE
            val px = (p.lng - a.lng) * cosLat * METRES_PER_DEGREE
            val py = (p.lat - a.lat) * METRES_PER_DEGREE
            val lengthSq = bx * bx + by * by
            val t = if (lengthSq == 0.0) 0.0 else ((px * bx + py * by) / lengthSq).coerceIn(0.0, 1.0)
            return t to hypot(px - t * bx, py - t * by)
        }

        /** Flat-earth distance, fine at road scale and consistent with [projectOnto]. */
        fun flatDistance(a: LatLng, b: LatLng): Double {
            val cosLat = cos(a.lat * PI / 180.0)
            return hypot((b.lng - a.lng) * cosLat * METRES_PER_DEGREE, (b.lat - a.lat) * METRES_PER_DEGREE)
        }
    }
}
