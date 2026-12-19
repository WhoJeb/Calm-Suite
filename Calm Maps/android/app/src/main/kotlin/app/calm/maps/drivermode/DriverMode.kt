package app.calm.maps.drivermode

import android.content.Context
import app.calm.maps.CalmMapsApplication
import app.calm.maps.core.drivermode.Course
import app.calm.maps.core.drivermode.DriverFrame
import app.calm.maps.core.drivermode.DriverRun
import app.calm.maps.core.drivermode.GradeScale
import app.calm.maps.core.drivermode.SightingLap
import app.calm.maps.core.trip.GpsFix
import app.calm.maps.service.ActiveDrive
import app.calm.maps.service.VoiceGuide
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * The one Driver mode run in progress, if any (ADR 0009 decision 7): driving a course with pace notes, or recording
 * a sighting lap. Like [ActiveDrive] it outlives screens, owns the voice and starts [DriverModeService], so calls keep
 * coming with the screen off. Starting it ends any navigation drive. Every start is confirmed on the screen first
 * (decision 6); this object doesn't start without being asked by that confirmation.
 *
 * Main thread only.
 */
object DriverMode {
    sealed interface Run {
        data class Driving(val course: Course, val scale: GradeScale) : Run
        data object Recording : Run
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var voice: VoiceGuide? = null

    private val runFlow = MutableStateFlow<Run?>(null)
    val run: StateFlow<Run?> = runFlow.asStateFlow()

    private val frameFlow = MutableStateFlow<DriverFrame?>(null)
    /** The latest frame while driving a course. */
    val frame: StateFlow<DriverFrame?> = frameFlow.asStateFlow()

    private val lapFlow = MutableStateFlow(SightingLap.START)
    /** The sighting lap so far while recording. */
    val lap: StateFlow<SightingLap> = lapFlow.asStateFlow()

    private val recordedFlow = MutableStateFlow<Course?>(null)
    /** The course a sighting lap just became, once saved; cleared by the next start. */
    val recorded: StateFlow<Course?> = recordedFlow.asStateFlow()

    private val fixFlow = MutableStateFlow<GpsFix?>(null)
    val fix: StateFlow<GpsFix?> = fixFlow.asStateFlow()

    private val mutedFlow = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = mutedFlow.asStateFlow()

    /** Drives [course] with calls on [scale]. */
    fun drive(context: Context, course: Course, scale: GradeScale) {
        val app = begin(context)
        val run = DriverRun(course, scale)
        runFlow.value = Run.Driving(course, scale)
        val guide = guide(app)
        job = scope.launch {
            var state = run.start
            locations(app).collect { fix ->
                fixFlow.value = fix
                val step = run.step(state, fix)
                state = step.state
                frameFlow.value = step.frame
                step.say?.let { if (!mutedFlow.value) guide.say(it) }
            }
        }
        startService(app)
    }

    /** Records a sighting lap: closes by itself back at the start, or by [finishRecording]. */
    fun record(context: Context) {
        val app = begin(context)
        runFlow.value = Run.Recording
        val guide = guide(app)
        if (!mutedFlow.value) guide.say("Recording. Drive the course slowly.")
        job = scope.launch {
            locations(app).collect { fix ->
                fixFlow.value = fix
                val next = lapFlow.value.add(fix)
                lapFlow.value = next
                if (next.closed) {
                    if (!mutedFlow.value) guide.say("Lap closed.")
                    finishRecording(app)
                }
            }
        }
        startService(app)
    }

    /** Ends the sighting lap and saves what was driven as a course; null (nothing saved) if it was too short. */
    fun finishRecording(context: Context) {
        val app = context.applicationContext
        val lap = lapFlow.value
        stop(app)
        val now = System.currentTimeMillis()
        val date = LocalDate.now().format(DateTimeFormatter.ofPattern("d MMM"))
        val course = lap.course(id = "lap-$now", name = "Recorded course, $date", createdAtMillis = now) ?: return
        recordedFlow.value = course
        scope.launch { CourseStore.get(app).save(course) }
    }

    /** The recorded course has been shown; it isn't offered again. */
    fun consumeRecorded() {
        recordedFlow.value = null
    }

    fun setMuted(muted: Boolean) {
        mutedFlow.value = muted
        if (muted) voice?.stop()
    }

    /** Ends the run: GPS, voice and notification. */
    fun stop(context: Context) {
        job?.cancel()
        job = null
        if (runFlow.value == null) return
        runFlow.value = null
        frameFlow.value = null
        fixFlow.value = null
        // The voice goes a little later, so a last line ("Lap closed.") isn't cut off.
        voice?.let { v ->
            scope.launch {
                delay(VOICE_LINGER_MILLIS)
                if (runFlow.value == null && voice === v) {
                    v.shutdown()
                    voice = null
                }
            }
        }
        DriverModeService.stop(context.applicationContext)
    }

    private fun begin(context: Context): Context {
        val app = context.applicationContext
        // One at a time: a navigation drive in progress ends (ADR 0009 decision 7).
        if (ActiveDrive.drive.value != null) ActiveDrive.stop(app)
        stop(app)
        lapFlow.value = SightingLap.START
        recordedFlow.value = null
        return app
    }

    private fun guide(app: Context) = voice ?: VoiceGuide(app, speechRate = SPEECH_RATE).also { voice = it }

    private fun locations(app: Context) = (app as CalmMapsApplication).container.location.fixes

    private fun startService(app: Context) {
        if ((app as CalmMapsApplication).container.location.hasPermission()) DriverModeService.start(app)
    }

    private const val VOICE_LINGER_MILLIS = 4_000L

    /** Short calls stay short: a little faster than navigation's voice. */
    const val SPEECH_RATE = 1.25f
}
