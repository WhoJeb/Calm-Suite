package app.calm.maps.service

import android.content.Context
import app.calm.maps.CalmMapsApplication
import app.calm.maps.data.driving.DrivingData
import app.calm.maps.drivermode.CourseStore
import app.calm.maps.drivermode.DriverMode
import app.calm.maps.drivermode.RoutePacing
import app.calm.maps.core.drivermode.VoiceAction
import app.calm.maps.core.drivermode.VoiceLine
import app.calm.maps.core.drivermode.VoiceMerge
import app.calm.maps.core.driving.CameraChime
import app.calm.maps.core.guidance.ChimeTone
import app.calm.maps.core.trip.GpsFix
import app.calm.maps.core.guidance.GuidanceText
import app.calm.maps.core.trip.Route
import app.calm.maps.core.trip.Trip
import app.calm.maps.core.trip.stopsReached
import app.calm.maps.data.parking.DriveEnd
import app.calm.maps.data.parking.Parking
import app.calm.maps.data.parking.ParkingRules
import app.calm.maps.data.trips.TripPlanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach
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
    private var chime: CameraChimePlayer? = null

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

    /** The latest fix the drive has followed (GPS or the demo car), for pace notes on the route. */
    private val fixFlow = MutableStateFlow<GpsFix?>(null)

    /**
     * Starts driving [route] for [trip], replacing any drive in progress: with GPS, or with [demo] the pretend car
     * ([DemoDrive]). Starts [NavigationService] when location may be used (the demo without permission runs without
     * it, so only while the screen is on).
     *
     * Quick, on the main thread: where the alerts lie on the route is worked out by the drive in the background
     * ([DriveSession]), never here (ADR 0008 amendment 2026-12-20 (5)).
     */
    fun start(context: Context, trip: Trip, route: Route, demo: Boolean = false) {
        val app = context.applicationContext
        val container = (app as CalmMapsApplication).container
        // One at a time: a drive ends Driver mode on a course (ADR 0009 decision 7); pace notes on the road are
        // [RoutePacing], which rides along with the drive instead.
        DriverMode.stop(app)
        stopSession()
        val demoDrive = if (demo) DemoDrive(route) else null
        val session = DriveSession(
            trip = trip,
            route = route,
            fixes = (demoDrive?.fixes() ?: container.location.fixes).onEach { fixFlow.value = it },
            routes = container.routing,
            speedLimits = container.speedLimits,
            text = GuidanceText(container.hookTurns),
            clock = container.clock,
            fixedLimits = demoDrive?.limits,
            // The demo uses its own made-up camera; a real drive looks ahead through the camera lists of the states
            // that are on, plus the user's own RBT markers (ADR 0008).
            alerts = demoDrive?.let { d -> flowOf(listOfNotNull(d.camera)) } ?: realAlerts(app),
            demo = demo,
        )
        val guide = voice ?: VoiceGuide(app).also { voice = it }
        val bell = chime ?: CameraChimePlayer(app).also { chime = it }
        val planner = TripPlanner.get(app)
        planner.driving(trip)
        // Remember where I parked: a drive starting away from the parked car takes it along, so the spot goes.
        Parking.get(app).driveStarted(container.location.lastKnown()?.position ?: route.geometry.firstOrNull(), trip.mode, demo)
        parked = false
        driveFlow.value = Drive(trip, route, demo)
        job = scope.launch {
            // Subscribed before the session runs, so its first line (said as it starts) isn't missed.
            launch(start = CoroutineStart.UNDISPATCHED) { session.frames.collect { frameFlow.value = it } }
            launch(start = CoroutineStart.UNDISPATCHED) { followStops(app, session, guide, planner) }
            launch(start = CoroutineStart.UNDISPATCHED) { session.currentRoute.collect { routeFlow.value = it } }
            launch(start = CoroutineStart.UNDISPATCHED) {
                session.spoken.collect { line ->
                    val f = session.frames.value
                    if (f.arrived) speak(guide, line, VoiceLine.OTHER) else speak(guide, line, VoiceLine.TURN, f.cards.turn.distanceMetres)
                }
            }
            launch(start = CoroutineStart.UNDISPATCHED) {
                // A new camera chip: the soft chime, then (if turned on) "Camera ahead, 60". Mute silences both.
                val settings = DrivingData.get(app).settings
                session.chimes.collect { chip ->
                    if (mutedFlow.value) return@collect
                    val sound = settings.cameraChime.value
                    if (sound) bell.play()
                    if (settings.spokenCameraAlerts.value) {
                        if (sound) delay(ChimeTone.DURATION_MILLIS)
                        speak(guide, CameraChime.spokenLine(chip), VoiceLine.OTHER, cutIn = false)
                    }
                }
            }
            launch(start = CoroutineStart.UNDISPATCHED) {
                RoutePacing.follow(session.currentRoute, fixFlow.filterNotNull(), { CourseStore.get(app).scale.value }) { line ->
                    speak(guide, line, VoiceLine.PACE)
                }
            }
            session.run()
        }
        if (container.location.hasPermission()) NavigationService.start(app)
    }

    /**
     * Ends the drive: stops GPS, the voice and the notification. The trip in progress is kept for "Resume trip?".
     * Ended close to the destination, the car's spot is saved (spec "Remember where I parked").
     */
    fun stop(context: Context) {
        parkAtEnd(context.applicationContext, arrived = false)
        stopSession()
        driveFlow.value = null
        frameFlow.value = null
        routeFlow.value = null
        fixFlow.value = null
        RoutePacing.set(false)
        voice?.shutdown()
        voice = null
        chime?.release()
        chime = null
        NavigationService.stop(context.applicationContext)
    }

    fun setMuted(muted: Boolean) {
        mutedFlow.value = muted
        if (muted) {
            voice?.stop()
            chime?.stop()
        }
    }

    /**
     * A trip of several stops: passing one along the way says so ("You've reached Servo. Next, Mum's.") and the drive
     * carries on to the next leg; the trip in progress counts it, so a resumed trip skips it. Arriving at the
     * destination ends the trip in progress and saves where the car is parked. Ending the drive any other way (End,
     * back) keeps it, for "Resume trip?".
     */
    private suspend fun followStops(app: Context, session: DriveSession, guide: VoiceGuide, planner: TripPlanner) {
        var route: Route? = null
        var last = 0
        session.frames.collect { frame ->
            if (frame.arrived) {
                planner.finish()
                parkAtEnd(app, arrived = true)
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
                speak(guide, arrival.spoken, VoiceLine.OTHER)
            }
            last = index
        }
    }

    /**
     * Says [line] unless muted. With pace notes on, turn prompts and pace calls share the one voice by `:core`'s
     * [VoiceMerge] (ADR 0009 amendment 2026-12-19): a turn prompt near its turn is left to the pace call, a pace call
     * cuts a heads-up short, and anything else waits; calls go at Driver mode's quicker rate. Off, as always, except
     * that a line with [cutIn] false (the spoken camera alert) waits for what's being said instead of cutting it off.
     */
    private fun speak(guide: VoiceGuide, line: String, kind: VoiceLine, turnDistanceMetres: Double? = null, cutIn: Boolean = true) {
        if (mutedFlow.value) return
        if (!RoutePacing.on.value) {
            guide.say(line, queue = !cutIn)
            return
        }
        val speaking = guide.speakingTag?.let { tag -> VoiceLine.entries.firstOrNull { it.name == tag } }
        val rate = if (kind == VoiceLine.PACE) DriverMode.SPEECH_RATE else 1f
        when (VoiceMerge.decide(kind, speaking, turnDistanceMetres, fixFlow.value?.speedMps ?: 0.0)) {
            VoiceAction.NOW -> guide.say(line, rate, kind.name)
            VoiceAction.AFTER -> guide.say(line, rate, kind.name, queue = true)
            VoiceAction.DROP -> {}
        }
    }

    /** Whether this drive has already saved the car's spot (arrival, then End, saves once). */
    private var parked = false

    /** The end-of-drive hook: hands how the drive ended to [Parking], which saves the spot when it should. */
    private fun parkAtEnd(app: Context, arrived: Boolean) {
        val d = driveFlow.value ?: return
        if (parked) return
        val container = (app as CalmMapsApplication).container
        val lastFix = container.location.latest.value?.position ?: frameFlow.value?.position
        val end = DriveEnd(arrived, lastFix, d.trip.destination?.position, d.trip.mode, d.demo)
        if (ParkingRules.spotAtEnd(end) == null) return
        parked = true
        Parking.get(app).driveEnded(end)
    }

    private fun stopSession() {
        job?.cancel()
        job = null
    }
}

/**
 * A real drive's alerts ahead: the camera lists of the states that are on, plus the user's own RBT markers, again
 * whenever either changes (not on every fix: putting the lists together is work too). Put together off the main thread.
 */
private fun realAlerts(context: Context): Flow<List<app.calm.maps.core.driving.Alert>> {
    val driving = DrivingData.get(context)
    return combine(driving.cameras.data, driving.rbtMarkers.markers, driving.settings.mobileSiteAlerts) { data, markers, mobile ->
        app.calm.maps.core.driving.alertsForDrive(data.alerts + markers, mobileSiteAlerts = mobile)
    }.flowOn(Dispatchers.Default)
}
