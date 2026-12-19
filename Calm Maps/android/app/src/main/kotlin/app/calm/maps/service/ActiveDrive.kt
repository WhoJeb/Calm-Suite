package app.calm.maps.service

import android.content.Context
import app.calm.maps.CalmMapsApplication
import app.calm.maps.data.driving.DrivingData
import app.calm.maps.core.guidance.GuidanceText
import app.calm.maps.core.trip.Route
import app.calm.maps.core.trip.Trip
import app.calm.maps.core.trip.stopsReached
import app.calm.maps.data.trips.TripPlanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The one drive in progress, if any: owns its [DriveSession], its voice and its notification, and outlives screens
 * (ADR 0004 decision 5). The navigation screen only collects [frame]; [NavigationService] keeps the process in the
 * foreground with the drive's notification, so guidance carries on with the screen off.
 *
 * Main thread only.
 */
object ActiveDrive {
    /** What is being driven: the trip as it was started (screens match on it), the first route, and whether it's the demo. */
    data class Drive(val trip: Trip, val route: Route, val demo: Boolean)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var voice: VoiceGuide? = null

    private val driveFlow = MutableStateFlow<Drive?>(null)
    val drive: StateFlow<Drive?> = driveFlow.asStateFlow()

    private val frameFlow = MutableStateFlow<NavFrame?>(null)
    /** The latest frame of the drive; null when nothing is being driven. */
    val frame: StateFlow<NavFrame?> = frameFlow.asStateFlow()

    private val routeFlow = MutableStateFlow<Route?>(null)
    /** The route being driven, after any reroutes. */
    val route: StateFlow<Route?> = routeFlow.asStateFlow()

    private val mutedFlow = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = mutedFlow.asStateFlow()

    /**
     * Starts driving [route] for [trip], replacing any drive in progress: with GPS, or with [demo] the pretend car
     * ([DemoDrive]). Starts [NavigationService] when location may be used (the demo without permission runs without
     * it, so only while the screen is on).
     */
    fun start(context: Context, trip: Trip, route: Route, demo: Boolean = false) {
        val app = context.applicationContext
        val container = (app as CalmMapsApplication).container
        stopSession()
        val demoDrive = if (demo) DemoDrive(route) else null
        val session = DriveSession(
            trip = trip,
            route = route,
            fixes = demoDrive?.fixes() ?: container.location.fixes,
            routes = container.routing,
            speedLimits = container.speedLimits,
            text = GuidanceText(container.hookTurns),
            clock = container.clock,
            fixedLimits = demoDrive?.limits,
            // The demo uses its own made-up camera; a real drive looks ahead through the camera lists of the states
            // that are on, plus the user's own RBT markers (ADR 0008).
            alerts = demoDrive?.let { d -> { listOfNotNull(d.camera) } } ?: realAlerts(app),
            demo = demo,
        )
        val guide = voice ?: VoiceGuide(app).also { voice = it }
        val planner = TripPlanner.get(app)
        planner.driving(trip)
        driveFlow.value = Drive(trip, route, demo)
        job = scope.launch {
            // Subscribed before the session runs, so its first line (said as it starts) isn't missed.
            launch(start = CoroutineStart.UNDISPATCHED) { session.frames.collect { frameFlow.value = it } }
            launch(start = CoroutineStart.UNDISPATCHED) { followStops(session, guide, planner) }
            launch(start = CoroutineStart.UNDISPATCHED) { session.currentRoute.collect { routeFlow.value = it } }
            launch(start = CoroutineStart.UNDISPATCHED) { session.spoken.collect { line -> if (!mutedFlow.value) guide.say(line) } }
            session.run()
        }
        if (container.location.hasPermission()) NavigationService.start(app)
    }

    /** Ends the drive: stops GPS, the voice and the notification. The trip in progress is kept for "Resume trip?". */
    fun stop(context: Context) {
        stopSession()
        driveFlow.value = null
        frameFlow.value = null
        routeFlow.value = null
        voice?.shutdown()
        voice = null
        NavigationService.stop(context.applicationContext)
    }

    fun setMuted(muted: Boolean) {
        mutedFlow.value = muted
        if (muted) voice?.stop()
    }

    /**
     * A trip of several stops: passing one along the way says so ("You've reached Servo. Next, Mum's.") and the drive
     * carries on to the next leg; the trip in progress counts it, so a resumed trip skips it. Arriving at the
     * destination ends the trip in progress. Ending the drive any other way (End, back) keeps it, for "Resume trip?".
     */
    private suspend fun followStops(session: DriveSession, guide: VoiceGuide, planner: TripPlanner) {
        var route: Route? = null
        var last = 0
        session.frames.collect { frame ->
            if (frame.arrived) {
                planner.finish()
                return@collect
            }
            val current = session.currentRoute.value
            val index = current.maneuvers.indexOf(frame.cards.turn.maneuver)
            if (index < 0) return@collect
            if (current !== route) {
                // The first frame, or a new route after a reroute: its stops are the ones still ahead.
                route = current
                last = index
                return@collect
            }
            for (arrival in stopsReached(current, last, index)) {
                planner.reachedStop()
                if (!mutedFlow.value) guide.say(arrival.spoken)
            }
            last = index
        }
    }

    private fun stopSession() {
        job?.cancel()
        job = null
    }
}

/** A real drive's alerts ahead: the camera lists of the states that are on, plus the user's own RBT markers. */
private fun realAlerts(context: Context): () -> List<app.calm.maps.core.driving.Alert> {
    val driving = DrivingData.get(context)
    return { driving.cameras.current().alerts + driving.rbtMarkers.markers.value }
}
