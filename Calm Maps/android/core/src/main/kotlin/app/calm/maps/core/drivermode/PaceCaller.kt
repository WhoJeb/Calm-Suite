package app.calm.maps.core.drivermode

import kotlin.math.floor

/** A call and how far ahead it is, in metres from the car. */
data class Due(val note: PaceNote, val distanceMetres: Double)

/** What the caller remembers: how far along (counting laps) the furthest call it has said is. */
data class CallerState(val calledUpTo: Double) {
    companion object {
        val START = CallerState(Double.NEGATIVE_INFINITY)
    }
}

/** One step of [PaceCaller.update]: the state to keep, and the calls to say now (none most of the time). */
data class CallStep(val state: CallerState, val said: List<Due>)

/**
 * Decides when each call is said (ADR 0009 decision 3), from how far along the course the car is ("progress", which
 * on a circuit keeps counting through the laps: lap × length + distance along) and its speed.
 *
 * - **A set time ahead:** a call is due when its first corner is within `max(speed × [leadSeconds], [minCallMetres])`.
 * - **Never late:** a call whose corner the car has reached is skipped.
 * - **Never twice:** each call is said once (once per lap on a circuit).
 * - **Merging:** a call due within [mergeSeconds] of one being said joins it, two at most per breath.
 *
 * Immutable: start from [CallerState.START] and keep each [CallStep.state].
 */
class PaceCaller(
    private val notes: List<PaceNote>,
    private val lengthMetres: Double,
    private val closed: Boolean,
    private val leadSeconds: Double = LEAD_SECONDS,
    private val minCallMetres: Double = MIN_CALL_METRES,
    private val mergeSeconds: Double = MERGE_SECONDS,
) {
    private val sorted = notes.sortedBy { it.startMetres }

    fun update(state: CallerState, progressMetres: Double, speedMps: Double): CallStep {
        val speed = if (speedMps.isNaN() || speedMps < 0) 0.0 else speedMps
        val callAt = maxOf(speed * leadSeconds, minCallMetres)
        val candidates = positionsAfter(progressMetres).filter { (_, at) -> at > state.calledUpTo }
        val first = candidates.firstOrNull() ?: return CallStep(state, emptyList())
        if (first.second - progressMetres > callAt) return CallStep(state, emptyList())
        val said = mutableListOf(first)
        candidates.getOrNull(1)?.let { next ->
            if (said.size < MAX_PER_BREATH && next.second - progressMetres <= callAt + speed * mergeSeconds) said += next
        }
        return CallStep(CallerState(said.last().second), said.map { (note, at) -> Due(note, at - progressMetres) })
    }

    /** The next [count] calls ahead of [progressMetres], for the screen. */
    fun ahead(progressMetres: Double, count: Int = 2): List<Due> =
        positionsAfter(progressMetres).take(count).map { (note, at) -> Due(note, at - progressMetres) }

    /** The calls as said together: "6 right into 3 left, and 4 left". */
    fun spoken(said: List<Due>, scale: GradeScale): String =
        said.mapIndexed { i, due -> PaceNotes.spoken(due.note, scale, if (i == 0) due.distanceMetres else null) }.joinToString(", and ")

    /** Every call still ahead (strictly) of [progress], with its position counting laps, nearest first. */
    private fun positionsAfter(progress: Double): List<Pair<PaceNote, Double>> {
        if (sorted.isEmpty()) return emptyList()
        if (!closed) return sorted.map { it to it.startMetres }.filter { it.second > progress }
        val lap = floor(progress / lengthMetres)
        return (0..1).flatMap { k -> sorted.map { it to (lap + k) * lengthMetres + it.startMetres } }.filter { it.second > progress }
    }

    companion object {
        /** Seconds of travel ahead a call is said. Tune on a real track day. */
        const val LEAD_SECONDS = 4.0
        const val MIN_CALL_METRES = 40.0
        const val MERGE_SECONDS = 2.0
        const val MAX_PER_BREATH = 2
    }
}
