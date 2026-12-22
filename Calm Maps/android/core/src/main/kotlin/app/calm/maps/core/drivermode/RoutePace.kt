package app.calm.maps.core.drivermode

import app.calm.maps.core.trip.GpsFix
import app.calm.maps.core.trip.Route

/** What pace notes on a route keep between fixes. */
data class RoutePaceState(val progress: CourseProgress, val caller: CallerState, val lastFix: GpsFix?)

/** One fix's worth: the state to keep, the next two calls for the screen, and the line to say (null most of the time). */
data class RoutePaceStep(val state: RoutePaceState, val next: List<ShownCall>, val said: List<Due>, val say: String?)

/**
 * Pace notes on a road route, alongside the drive (ADR 0009 amendment 2026-12-19): the route's calls
 * ([RoutePaceNotes]), where the car is on the route's shape ([CourseTracker]) and when to say what ([PaceCaller]),
 * timed as on a course. Off the route, nothing is said. When the drive reroutes, [rerouted] carries on along the new
 * route from where the car is.
 *
 * Immutable: start from [start] and keep each step's state.
 */
class RoutePace(val route: Route, private val scale: GradeScale) {
    private val path = CoursePath.of(route.geometry, closed = false)
    val notes: List<PaceNote> = RoutePaceNotes.build(route, path)
    private val tracker = CourseTracker(path)
    private val caller = PaceCaller(notes, path.lengthMetres, closed = false)

    val start: RoutePaceState = RoutePaceState(tracker.start, CallerState.START, null)

    fun step(state: RoutePaceState, fix: GpsFix): RoutePaceStep {
        val progress = tracker.update(state.progress, fix)
        val call = if (progress.onCourse) caller.update(state.caller, progress.progressMetres, progress.speedMps)
        else CallStep(state.caller, emptyList())
        val next = if (progress.located) caller.ahead(progress.progressMetres).map { ShownCall(PaceNotes.text(it.note, scale), it.distanceMetres) }
        else emptyList()
        val say = call.said.takeIf { it.isNotEmpty() }?.let { caller.spoken(it, scale) }
        return RoutePaceStep(RoutePaceState(progress, call.state, fix), next, call.said, say)
    }

    /**
     * The same drive on [fresh], the route the drive switched to: the car is found on it from its last fix, and a call
     * already said for a corner still ahead (the new route often shares the road just ahead) isn't said again.
     */
    fun rerouted(fresh: Route, state: RoutePaceState): Pair<RoutePace, RoutePaceState> {
        val next = RoutePace(fresh, scale)
        val fix = state.lastFix ?: return next to next.start
        val progress = next.tracker.update(next.tracker.start, fix)
        // Calls said and not yet reached, found on the new route at the same place.
        val saidAhead = notes.filter { it.startMetres <= state.caller.calledUpTo && it.startMetres > state.progress.progressMetres }
        val carried = saidAhead.mapNotNull { note ->
            val place = path.toLatLng(path.xs[path.indexAt(note.startMetres)], path.ys[path.indexAt(note.startMetres)])
            next.path.nearest(place).takeIf { it.second <= SAME_PLACE_METRES }?.first
        }.maxOrNull()
        // A little past it, as the new route's corner may be measured a few metres on; calls are further apart than that.
        val caller = carried?.let { CallerState(it + SAME_PLACE_METRES / 2) } ?: CallerState.START
        return next to RoutePaceState(progress, caller, fix)
    }

    companion object {
        /** A said call's corner this close to one on the new route is the same corner. */
        const val SAME_PLACE_METRES = 20.0
    }
}
