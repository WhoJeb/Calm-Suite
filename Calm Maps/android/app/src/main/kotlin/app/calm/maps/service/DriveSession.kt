package app.calm.maps.service

import app.calm.maps.core.driving.Alert
import app.calm.maps.core.driving.AlertChip
import app.calm.maps.core.driving.CameraChime
import app.calm.maps.core.driving.RouteAlerts
import app.calm.maps.core.driving.speedRing
import app.calm.maps.core.geo.Geo
import app.calm.maps.core.guidance.GuidanceText
import app.calm.maps.core.guidance.ThenCardState
import app.calm.maps.core.guidance.VoiceCues
import app.calm.maps.core.trip.GpsFix
import app.calm.maps.core.trip.ManeuverType
import app.calm.maps.core.trip.Route
import app.calm.maps.core.trip.RouteSpeedLimits
import app.calm.maps.core.trip.TrackingStatus
import app.calm.maps.core.trip.TripProgress
import app.calm.maps.core.trip.TravelMode
import app.calm.maps.core.trip.TripTracker
import app.calm.maps.core.trip.Trip
import app.calm.maps.data.routing.RouteProvider
import app.calm.maps.data.routing.RoutingException
import app.calm.maps.data.routing.SpeedLimitProvider
import app.calm.maps.data.routing.wholeMinutes
import app.calm.maps.ui.navigation.navDistance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.LocalDateTime
import kotlin.coroutines.CoroutineContext
import kotlin.math.roundToLong

/**
 * One drive along a trip: follows the fixes with `:core`'s [TripTracker], keeps the Then card steady
 * ([ThenCardState]), reads the limit at the car's progress for the speed ring, finds the next alert, decides when the
 * voice speaks ([VoiceCues]) and reroutes from where the car is when it goes off route. It publishes a [NavFrame] per
 * fix, the lines to say on [spoken], and each new camera chip to chime for on [chimes] ([CameraChime]).
 *
 * The speed ring and camera alerts are for cars: a walk or a ride gets neither (ADR 0007 amendment 2026-12-20).
 *
 * After each route comes back, the route's speed limits are fetched once (one `/trace_attributes` call, waiting its
 * turn with every other router request); until then, and where the map has none, the ring shows "?".
 *
 * Runs on one dispatcher (the caller's), so its state needs no locks. Making it is cheap: the costly part, where each
 * alert lies on the route ([RouteAlerts]), is worked out on [work] once per route and alert list, and each fix only
 * looks ahead from the car (ADR 0008 amendment 2026-12-20 (5)). Until it is ready (a moment after the start or a
 * reroute) no alert chip shows.
 *
 * @param fixedLimits limits to use instead of fetching them (the demo drive's made-up ones).
 * @param alerts the alerts to look for ahead (cameras, hazards, RBT markers); a new list is worked out afresh.
 * @param work where the alerts on the route are worked out: off the main thread.
 */
class DriveSession(
    trip: Trip,
    route: Route,
    private val fixes: Flow<GpsFix>,
    private val routes: RouteProvider,
    private val speedLimits: SpeedLimitProvider,
    private val text: GuidanceText,
    private val clock: Clock,
    private val fixedLimits: RouteSpeedLimits? = null,
    private val alerts: Flow<List<Alert>> = flowOf(emptyList()),
    private val demo: Boolean = false,
    private val work: CoroutineContext = Dispatchers.Default,
) {
    /** The trip still to drive: stops already reached drop off when it reroutes. */
    var trip: Trip = trip
        private set
    var route: Route = route
        private set
    private var tracker = TripTracker(route)
    private var progress: TripProgress = tracker.start
    private var limits: RouteSpeedLimits = fixedLimits ?: RouteSpeedLimits.NONE
    private var thenState = ThenCardState.START
    private var cues = VoiceCues.START
    private var lastFix: GpsFix? = null
    private var rerouteJob: Job? = null
    private var rerouting = false
    private var lastRerouteAt = Long.MIN_VALUE / 2
    private var spokeStart = false
    private var spokeArrival = false

    /** This stop beside the road has been dealt with; cleared once the car drives on along the route. */
    private var stopHandled = false
    private var chime = CameraChime.START

    /** The alerts on [route], once worked out; null until then and straight after a reroute. */
    private var ahead: RouteAlerts? = null

    /** Whether this trip is a drive: only drives get the speed ring and camera alerts. */
    private val driving = trip.mode == TravelMode.DRIVING

    private val frameFlow = MutableStateFlow(frame())
    val frames: StateFlow<NavFrame> = frameFlow.asStateFlow()

    private val routeFlow = MutableStateFlow(route)
    /** The route being driven; changes when it reroutes. */
    val currentRoute: StateFlow<Route> = routeFlow.asStateFlow()

    private val spokenFlow = MutableSharedFlow<String>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Lines for the voice to say, as they become due. */
    val spoken: SharedFlow<String> = spokenFlow.asSharedFlow()

    private val chimeFlow = MutableSharedFlow<AlertChip>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** A camera chip that has just appeared, once per camera per drive: time for the chime. */
    val chimes: SharedFlow<AlertChip> = chimeFlow.asSharedFlow()

    /** Follows the fixes until they end or the caller cancels. */
    suspend fun run() = coroutineScope {
        val preparing = if (driving) launch { prepareAlerts() } else null
        if (fixedLimits == null) launch { fetchLimits(route) }
        speakStart()
        fixes.collect { fix -> onFix(fix, this) }
        preparing?.cancel()
    }

    /**
     * Works out where the alerts lie on the route, off the main thread, each time the route or the alert list changes;
     * a newer change drops work still under way for an older one.
     */
    private suspend fun prepareAlerts() {
        combine(routeFlow, alerts.distinctUntilChanged(), ::Pair).collectLatest { (forRoute, list) ->
            val prepared = withContext(work) { RouteAlerts(forRoute.geometry, list) }
            if (route !== forRoute) return@collectLatest
            ahead = prepared
            publish()
        }
    }

    private fun onFix(fix: GpsFix, scope: CoroutineScope) {
        lastFix = fix
        progress = tracker.update(progress, fix)
        val nowMillis = clock.millis()
        // Parked with a way on already found: a big car park can be off that route too, and asking again won't help.
        val waitingToLeave = stopHandled && progress.speedMps < tracker.rules.stoppedMps
        if (progress.status == TrackingStatus.OFF_ROUTE && !waitingToLeave && rerouteJob?.isActive != true &&
            nowMillis - lastRerouteAt >= REROUTE_RETRY_MILLIS
        ) {
            lastRerouteAt = nowMillis
            val parked = driving && progress.pulledOver
            rerouteJob = scope.launch { if (reroute(fix) && parked) stopHandled = true }
        } else if (driving && progress.pulledOver && !stopHandled && rerouteJob?.isActive != true) {
            // Pulled in at a servo or a shop: the way on starts from here, not from the road outside. Not when this is
            // the trip's own next stop, whose next leg already starts here.
            val nextStop = trip.stops.getOrNull(progress.legIndex)?.position
            if (nextStop != null && Geo.distanceMetres(nextStop, fix.position) <= AT_STOP_METRES) {
                stopHandled = true
            } else if (nowMillis - lastRerouteAt >= REROUTE_RETRY_MILLIS) {
                lastRerouteAt = nowMillis
                rerouteJob = scope.launch { stopHandled = reroute(fix) }
            }
        } else if (!progress.besideRoad && progress.speedMps >= DRIVING_MPS) {
            stopHandled = false
        }
        val next = publish()
        speak(next)
    }

    /** Works out the frame now, shows it, and chimes if a new camera chip came with it. */
    private fun publish(): NavFrame {
        val next = frame()
        frameFlow.value = next
        val step = chime.update(next.alert)
        chime = step.state
        if (step.chime) chimeFlow.tryEmit(next.alert!!)
        return next
    }

    private fun frame(): NavFrame {
        val maneuvers = route.maneuvers
        val index = progress.maneuverIndex.coerceIn(maneuvers.indices)
        val speed = progress.speedMps
        val step = thenState.update(maneuvers, index, progress.distanceToManeuverMetres, speed)
        thenState = step.state

        val shapeScale = if (route.distanceMetres > 0) tracker.shapeLengthMetres / route.distanceMetres else 1.0
        val limit = limits.limitAt(progress.alongMetres)
        val alert = if (!driving) null else ahead?.takeIf { it.route === route.geometry }?.next(
            progressMetres = progress.alongShapeMetres,
            now = clock.instant(),
            limitAt = { shapeAlong -> limits.limitAt(if (shapeScale > 0) shapeAlong / shapeScale else shapeAlong) },
        )
        val fix = lastFix
        val onRoad = fix == null || (!progress.besideRoad && progress.offsetMetres <= tracker.rules.offRouteMetres)
        val arrived = progress.status == TrackingStatus.ARRIVED
        return NavFrame(
            cards = step.cards,
            ring = if (driving) speedRing(speed * 3.6, limit) else null,
            alert = alert,
            arrival = LocalDateTime.now(clock).plusSeconds(progress.remainingSeconds.roundToLong()),
            minutesLeft = if (arrived) 0 else wholeMinutes(progress.remainingSeconds),
            distanceLeft = navDistance(progress.remainingMetres),
            position = fix?.takeUnless { onRoad }?.position ?: progress.snapped,
            bearing = if (onRoad) progress.routeBearing else fix?.bearingDegrees ?: progress.routeBearing,
            arrived = arrived,
            rerouting = rerouting,
            waitingForGps = fix == null,
            demo = demo,
        )
    }

    /** The first instruction as the drive starts, then each manoeuvre at its cue distances, then the arrival. */
    private fun speak(frame: NavFrame) {
        if (frame.arrived) {
            if (!spokeArrival) {
                spokeArrival = true
                val stop = route.maneuvers.lastOrNull { it.type == ManeuverType.ARRIVE }?.stopName
                spokenFlow.tryEmit("You've arrived" + (stop?.let { " at $it" } ?: "") + ".")
            }
            return
        }
        if (frame.rerouting) return
        // Parked beside the road: the first line of the way on waits until the car moves off.
        if (stopHandled && progress.speedMps < tracker.rules.stoppedMps) return
        val limit = limits.limitAt(progress.alongMetres)
        val step = cues.update(progress.maneuverIndex, progress.distanceToManeuverMetres, progress.speedMps, limit)
        cues = step.cues
        if (step.speak) spokenFlow.tryEmit(text.spokenLine(frame.cards))
    }

    private fun speakStart() {
        if (spokeStart) return
        spokeStart = true
        val first = frameFlow.value
        // Mark the cue distances already inside as spoken, so the start line isn't said twice.
        cues = cues.update(progress.maneuverIndex, progress.distanceToManeuverMetres, 0.0, null).cues
        spokenFlow.tryEmit(text.spokenLine(first.cards))
    }

    /**
     * A new route from where the car is to the stops not yet reached, leaving now; false if there was none to be had
     * (it is tried again later).
     */
    private suspend fun reroute(fix: GpsFix): Boolean {
        val remaining = trip.copy(stops = trip.stops.drop(progress.legIndex), departure = null)
        if (remaining.stops.isEmpty()) return false
        val heading = fix.bearingDegrees?.takeIf { progress.speedMps >= DRIVING_MPS }
        rerouting = true
        frameFlow.value = frameFlow.value.copy(rerouting = true)
        val fresh = try {
            routes.reroute(fix.position, remaining, LocalDateTime.now(clock), heading).firstOrNull()
        } catch (e: CancellationException) {
            throw e
        } catch (e: RoutingException) {
            null
        } finally {
            rerouting = false
        } ?: run {
            frameFlow.value = frameFlow.value.copy(rerouting = false)
            return false
        }
        trip = remaining
        useRoute(fresh)
        lastFix?.let { progress = tracker.update(progress, it) }
        publish()
        if (fixedLimits == null) fetchLimits(fresh)
        return true
    }

    private fun useRoute(fresh: Route) {
        route = fresh
        ahead = null
        routeFlow.value = fresh
        tracker = TripTracker(fresh, tracker.rules)
        progress = tracker.start
        limits = fixedLimits ?: RouteSpeedLimits.NONE
        thenState = ThenCardState.START
        cues = VoiceCues.START
    }

    private suspend fun fetchLimits(forRoute: Route) {
        val fetched = speedLimits.limits(forRoute, trip.mode)
        if (route === forRoute) {
            limits = fetched
            publish()
        }
    }

    companion object {
        /** After a failed reroute (no signal), wait this long before asking again. */
        const val REROUTE_RETRY_MILLIS = 10_000L

        /** Pulled over this close to the trip's next stop is being at it. */
        const val AT_STOP_METRES = 100.0

        /** Faster than this (about 11 km/h), the car is driving and its direction means something. */
        const val DRIVING_MPS = 3.0
    }
}
