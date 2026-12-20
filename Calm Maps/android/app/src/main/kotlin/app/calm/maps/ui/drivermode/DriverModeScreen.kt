package app.calm.maps.ui.drivermode

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.calm.maps.core.drivermode.Course
import app.calm.maps.core.drivermode.CourseSource
import app.calm.maps.core.drivermode.PaceNotes
import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.data.location.PlatformLocationSource
import app.calm.maps.drivermode.CircuitsUnavailable
import app.calm.maps.drivermode.CourseStore
import app.calm.maps.drivermode.DriverMode
import app.calm.maps.drivermode.OverpassCircuits
import app.calm.maps.drivermode.RouteOption
import app.calm.maps.drivermode.RoutePacing
import app.calm.maps.data.trips.TripPlanner
import app.calm.maps.service.ActiveDrive
import app.calm.maps.ui.Screen
import app.calm.maps.ui.LocalAppContainer
import app.calm.maps.ui.Navigator
import app.calm.maps.ui.components.EndConfirm
import app.calm.maps.ui.components.rememberAllowLocation
import app.calm.maps.ui.map.CameraState
import app.calm.maps.ui.map.LocalMapController
import app.calm.maps.ui.map.MapInsets
import app.calm.maps.ui.map.RouteLine
import app.calm.maps.ui.map.Track
import app.calm.maps.core.drivermode.RacingLines
import app.calm.maps.ui.map.UserLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.widget.Toast
import app.calm.maps.data.speech.VoiceSettings

/** What the start sheet is about to start (mockup 11): driving a course, or recording a sighting lap. */
sealed interface DriverStart {
    data class Drive(val course: Course, val awayMetres: Double?) : DriverStart
    data object Record : DriverStart
}

/** The tracks-near-you part of the picker. */
sealed interface NearbyTracks {
    /** Location isn't allowed: a note and an Allow button (ADR 0009 amendment 2026-12-20 (2)). */
    data object NoPermission : NearbyTracks

    /** Allowed, but no fix yet: the picker keeps trying. */
    data object FindingYou : NearbyTracks

    data object Looking : NearbyTracks
    data class Found(val tracks: List<Pair<Course, Double>>) : NearbyTracks
    data class Unavailable(val message: String) : NearbyTracks

    companion object {
        /** What the picker shows while it has no fix: no permission, or still finding the phone. */
        fun whileLocating(allowed: Boolean): NearbyTracks = if (allowed) FindingYou else NoPermission
    }
}

/**
 * Driver mode (ADR 0009, mockups 10–12). With nothing running: the course picker (tracks near you from OpenStreetMap,
 * your saved courses, "Record a sighting lap") and, once one is picked, the start sheet whose Start stays disabled
 * until "I'm on a closed course" is ticked, every time. While running: the calls ([DriverCallsContent]) or the sighting
 * lap being recorded ([RecordingContent]). The run itself is [DriverMode], which outlives this screen; the screen stays
 * on while it's in front. Back never ends a run or throws a lap away on its own: it asks first, with keeping on the
 * default (ADR 0009 amendment 2026-12-20).
 */
@Composable
fun DriverModeScreen(navigator: Navigator) {
    val run by DriverMode.run.collectAsStateWithLifecycle()
    // The screen stays on while Driver mode is in front (ADR 0009 decision 7).
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    val map = LocalMapController.current
    DisposableEffect(Unit) {
        onDispose {
            map.setRoutes(emptyList())
            map.setTrack(null)
            map.setInsets(MapInsets.NONE)
        }
    }
    when (val r = run) {
        is DriverMode.Run.Driving -> Driving(r, navigator)
        DriverMode.Run.Recording -> Recording()
        null -> Picker(navigator)
    }
}

@Composable
private fun Picker(navigator: Navigator) {
    val context = LocalContext.current
    val container = LocalAppContainer.current
    val map = LocalMapController.current
    val scope = rememberCoroutineScope()
    val store = remember { CourseStore.get(context) }
    val saved by store.courses.collectAsState()
    val scale by store.scale.collectAsState()
    val recorded by DriverMode.recorded.collectAsStateWithLifecycle()
    var start by remember { mutableStateOf<DriverStart?>(null) }
    var ticked by remember { mutableStateOf(false) }
    var nearby by remember { mutableStateOf<NearbyTracks>(NearbyTracks.FindingYou) }
    val allowLocation = rememberAllowLocation()
    var here by remember { mutableStateOf<LatLng?>(null) }
    // A road route to ride along on: the drive in progress, or one being planned (ADR 0009 amendment).
    val drive by ActiveDrive.drive.collectAsStateWithLifecycle()
    val planned by remember { TripPlanner.get(context) }.active.collectAsStateWithLifecycle()
    val yourRoute = RouteOption.of(drive?.trip, planned)
    var roadNoteFor by remember { mutableStateOf<RouteOption?>(null) }
    /** Pace notes on, then on to navigation, which starts the drive if it isn't going yet. */
    fun ride(option: RouteOption) {
        RoutePacing.set(true)
        navigator.open(Screen.Navigation(option.trip, start = option.start))
    }
    roadNoteFor?.let { option ->
        RoadPaceNoteDialog {
            RoutePacing.markRoadNoteSeen(context)
            roadNoteFor = null
            ride(option)
        }
    }

    LaunchedEffect(Unit) { store.load() }
    // Tracks near you need a fix: with no permission the note offers Allow; with no fix yet it keeps trying, however
    // long that takes (indoors, a cold GPS), and looks for tracks once one comes.
    LaunchedEffect(Unit) {
        var point: LatLng? = null
        while (point == null) {
            val allowed = container.location.hasPermission()
            nearby = NearbyTracks.whileLocating(allowed)
            if (allowed) point = container.location.current()?.position else delay(PERMISSION_POLL_MS)
        }
        here = point
        nearby = NearbyTracks.Looking
        nearby = try {
            val tracks = OverpassCircuits().near(point)
            NearbyTracks.Found(tracks.map { it to Geo.distanceMetres(point, it.points.first()) }.sortedBy { it.second })
        } catch (e: CircuitsUnavailable) {
            NearbyTracks.Unavailable(e.message ?: "Couldn't look for tracks.")
        }
    }
    // A sighting lap that just closed comes back here as a course, ready to drive (through the same tick).
    LaunchedEffect(recorded) {
        recorded?.let {
            start = DriverStart.Drive(it, null)
            DriverMode.consumeRecorded()
        }
    }
    // The picked course on the map.
    LaunchedEffect(start) {
        ticked = false
        val course = (start as? DriverStart.Drive)?.course
        map.setRoutes(emptyList())
        if (course == null) {
            map.setTrack(null)
            map.setInsets(MapInsets.NONE)
        } else {
            // Framed above the start sheet, so the whole track and its racing line show.
            map.setInsets(MapInsets(top = START_TOP_INSET_DP, bottom = START_SHEET_INSET_DP))
            map.fitBounds(course.points)
            showTrack(map, course)
        }
    }

    // Location (and notifications, for the ongoing one) are asked for on Start; it starts once they're answered.
    var pending by remember { mutableStateOf<DriverStart?>(null) }
    fun begin(what: DriverStart) {
        when (what) {
            is DriverStart.Drive -> {
                DriverMode.drive(context, what.course, scale)
                // A picked OpenStreetMap course is kept, so the track works later with no signal.
                if (what.course.source == CourseSource.OSM) {
                    scope.launch { store.save(what.course.copy(createdAtMillis = System.currentTimeMillis())) }
                }
            }
            DriverStart.Record -> DriverMode.record(context)
        }
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val what = pending
        pending = null
        if (what != null && container.location.hasPermission()) begin(what)
    }
    fun requestStart(what: DriverStart) {
        val wanted = buildList {
            if (!container.location.hasPermission()) addAll(PlatformLocationSource.PERMISSIONS)
            if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (wanted.isEmpty()) begin(what) else {
            pending = what
            permissions.launch(wanted.toTypedArray())
        }
    }

    BackHandler(enabled = start != null) { start = null }

    val chosen = start
    if (chosen == null) {
        PickerContent(
            scale = scale,
            nearby = nearby,
            saved = saved,
            onScale = store::setScale,
            onCourse = { course, away -> start = DriverStart.Drive(course, away) },
            onSaved = { course -> start = DriverStart.Drive(course, here?.let { Geo.distanceMetres(it, course.points.first()) }) },
            onRecord = { start = DriverStart.Record },
            onClose = { navigator.back() },
            onAllowLocation = allowLocation,
            yourRoute = yourRoute,
            onYourRoute = { option -> if (RoutePacing.roadNoteSeen(context)) ride(option) else roadNoteFor = option },
        )
    } else {
        val calls by produceState<Int?>(null, chosen) {
            value = (chosen as? DriverStart.Drive)?.let { d ->
                withContext(Dispatchers.Default) { PaceNotes.forCourse(d.course).count { !it.isFinish } }
            }
        }
        ConfirmContent(
            start = chosen,
            calls = calls,
            ticked = ticked,
            onTick = { ticked = it },
            onStart = { if (ticked) requestStart(chosen) },
            onBack = { start = null },
        )
    }
}

@Composable
private fun Driving(run: DriverMode.Run.Driving, navigator: Navigator) {
    val context = LocalContext.current
    val map = LocalMapController.current
    val frame by DriverMode.frame.collectAsStateWithLifecycle()
    val fix by DriverMode.fix.collectAsStateWithLifecycle()
    val voiceLevel by remember { VoiceSettings.get(context) }.level.collectAsStateWithLifecycle()
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(CLOCK_TICK_MS)
            value = System.currentTimeMillis()
        }
    }
    LaunchedEffect(run.course) {
        map.setRoutes(emptyList())
        map.setInsets(MapInsets(top = CALLS_INSET_DP, bottom = BAR_INSET_DP))
        showTrack(map, run.course)
    }
    val tilt = app.calm.maps.ui.theme.followTilt(0.0)
    LaunchedEffect(fix, tilt) {
        val f = fix ?: return@LaunchedEffect
        map.setUserLocation(UserLocation(f.position, f.bearingDegrees, driving = true))
        map.moveCamera(CameraState(f.position, FOLLOW_ZOOM, f.bearingDegrees ?: 0.0, tilt), durationMillis = FOLLOW_EASE_MS)
    }
    fun end() {
        DriverMode.stop(context)
        navigator.back()
    }
    var confirmEnd by remember { mutableStateOf(false) }
    BackHandler { confirmEnd = true }
    Box(Modifier.fillMaxSize()) {
        DriverCallsContent(
            courseName = run.course.name,
            frame = frame,
            nowMillis = now,
            voiceLevel = voiceLevel,
            onMute = { Toast.makeText(context, DriverMode.cycleVoiceLevel(context).note, Toast.LENGTH_SHORT).show() },
            onEnd = ::end,
        )
        if (confirmEnd) {
            EndConfirm(
                title = "End the drive?",
                keepLabel = "Keep driving",
                endLabel = "End",
                onKeep = { confirmEnd = false },
                onEnd = { confirmEnd = false; end() },
            )
        }
    }
}

@Composable
private fun Recording() {
    val context = LocalContext.current
    val map = LocalMapController.current
    val lap by DriverMode.lap.collectAsStateWithLifecycle()
    val fix by DriverMode.fix.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { map.setTrack(null) }
    LaunchedEffect(lap.points.size) {
        map.setRoutes(if (lap.points.size >= 2) listOf(RouteLine("drivermode", lap.points, selected = true)) else emptyList())
        map.setInsets(MapInsets(top = RECORDING_INSET_DP, bottom = BAR_INSET_DP))
    }
    LaunchedEffect(fix) {
        val f = fix ?: return@LaunchedEffect
        map.setUserLocation(UserLocation(f.position, f.bearingDegrees, driving = true))
        map.moveCamera(CameraState(f.position, FOLLOW_ZOOM, 0.0, 0.0), durationMillis = FOLLOW_EASE_MS)
    }
    // Back asks first: stopping throws the lap away, like End.
    var confirmStop by remember { mutableStateOf(false) }
    BackHandler { confirmStop = true }
    Box(Modifier.fillMaxSize()) {
        RecordingContent(
            travelledMetres = lap.travelledMetres,
            waitingForGps = fix == null,
            onEnd = { DriverMode.stop(context) },
            onFinish = { DriverMode.finishRecording(context) },
        )
        if (confirmStop) {
            EndConfirm(
                title = "Stop the lap?",
                note = "The lap so far won't be saved.",
                keepLabel = "Keep recording",
                endLabel = "Stop",
                onKeep = { confirmStop = false },
                onEnd = { confirmStop = false; DriverMode.stop(context) },
            )
        }
    }
}

/**
 * [course] on the map as a racetrack with its racing line (ADR 0009 amendment (3)): the track straight away, the line
 * once it's worked out (off the main thread; a long circuit takes a moment). A course too odd to work a line out for
 * still shows as a track.
 */
private suspend fun showTrack(map: app.calm.maps.ui.map.MapController, course: Course) {
    val centre = if (course.closed) course.points + course.points.first() else course.points
    map.setTrack(Track(centre, null))
    val line = withContext(Dispatchers.Default) { runCatching { RacingLines.of(course) }.getOrNull() }
    map.setTrack(Track(centre, line))
}

private const val CLOCK_TICK_MS = 100L

/** How often the picker looks whether location has been allowed. */
private const val PERMISSION_POLL_MS = 2_000L

private const val FOLLOW_ZOOM = 16.5
private const val FOLLOW_EASE_MS = 900
private const val CALLS_INSET_DP = 230f
private const val START_TOP_INSET_DP = 60f
/** The start sheet (ConfirmContent) covers about this much of the screen's foot. */
private const val START_SHEET_INSET_DP = 520f
private const val RECORDING_INSET_DP = 180f
private const val BAR_INSET_DP = 118f
