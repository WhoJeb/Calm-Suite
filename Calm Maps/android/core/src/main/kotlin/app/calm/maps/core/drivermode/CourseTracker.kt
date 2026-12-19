package app.calm.maps.core.drivermode

import app.calm.maps.core.trip.GpsFix
import kotlin.math.floor
import kotlin.math.hypot

/**
 * Where the car is on a course and how its laps are going.
 *
 * @property alongMetres distance along the course from the start line, 0 until its length.
 * @property progressMetres distance along counting laps (lap × length + along on a circuit): what [PaceCaller] uses.
 * @property lap laps started by crossing the line: 0 on the out lap (joined mid-lap), 1 on the first timed lap.
 * @property finished a point-to-point course's end is reached.
 */
data class CourseProgress(
    val located: Boolean,
    val alongMetres: Double,
    val progressMetres: Double,
    val onCourse: Boolean,
    val offsetMetres: Double,
    val speedMps: Double,
    val timeMillis: Long,
    val lap: Int,
    val lapStartMillis: Long?,
    val lastLapMillis: Long?,
    val bestLapMillis: Long?,
    /** Where (in [progressMetres]) the next lap is counted. */
    val nextLineAt: Double,
    val finished: Boolean,
) {
    /** The current lap's time so far at [nowMillis]; null on the out lap. */
    fun lapTimeMillis(nowMillis: Long): Long? = lapStartMillis?.let { nowMillis - it }

    companion object {
        val START = CourseProgress(
            located = false, alongMetres = 0.0, progressMetres = 0.0, onCourse = false, offsetMetres = 0.0, speedMps = 0.0,
            timeMillis = 0L, lap = 0, lapStartMillis = null, lastLapMillis = null, bestLapMillis = null,
            nextLineAt = 0.0, finished = false,
        )
    }
}

/**
 * Follows the car round a course (ADR 0009 decisions 3 and 4). Each fix is matched to the course just behind and
 * ahead of where the car last was, so a course that runs close beside itself doesn't make it jump; only after losing
 * the car by [lostMetres] to the side does it search the whole course again. On a circuit a lap is counted when
 * progress reaches the next line, a full lap after the last one, so GPS wobbling over the line counts once.
 *
 * Immutable: start from [start] and keep what each [update] returns.
 */
class CourseTracker(private val path: CoursePath, private val lostMetres: Double = LOST_METRES) {
    val start: CourseProgress = CourseProgress.START

    val lengthMetres: Double get() = path.lengthMetres

    fun update(previous: CourseProgress, fix: GpsFix): CourseProgress {
        val (x, y) = path.toLocal(fix.position)
        val speed = fix.speedMps ?: previous.speedMps
        val local = if (previous.located) {
            nearest(x, y, previous.alongMetres - BEHIND_METRES, previous.alongMetres + maxOf(AHEAD_METRES, speed * AHEAD_SECONDS))
        } else {
            null
        }
        val match = local?.takeIf { it.second <= lostMetres } ?: nearest(x, y, 0.0, path.lengthMetres, whole = true)
        if (match == null || match.second > lostMetres) {
            return previous.copy(onCourse = false, offsetMetres = match?.second ?: Double.POSITIVE_INFINITY, speedMps = speed, timeMillis = fix.timeMillis)
        }
        val along = match.first
        if (!previous.located) return first(along, match.second, speed, fix.timeMillis)
        val delta = if (path.closed) wrapDelta(along - previous.alongMetres) else along - previous.alongMetres
        val progress = previous.progressMetres + delta
        var next = previous.copy(
            alongMetres = along, progressMetres = progress, onCourse = true, offsetMetres = match.second,
            speedMps = speed, timeMillis = fix.timeMillis,
            finished = previous.finished || (!path.closed && along >= path.lengthMetres - FINISH_METRES),
        )
        if (path.closed && progress >= previous.nextLineAt && delta > 0) {
            // When the line was crossed, between the two fixes.
            val fraction = ((previous.nextLineAt - previous.progressMetres) / delta).coerceIn(0.0, 1.0)
            val crossed = previous.timeMillis + Math.round(fraction * (fix.timeMillis - previous.timeMillis))
            val lapTime = previous.lapStartMillis?.let { crossed - it }
            next = next.copy(
                lap = previous.lap + 1,
                lapStartMillis = crossed,
                lastLapMillis = lapTime ?: previous.lastLapMillis,
                bestLapMillis = listOfNotNull(lapTime, previous.bestLapMillis).minOrNull(),
                nextLineAt = previous.nextLineAt + path.lengthMetres,
            )
        }
        return next
    }

    /** The first fix on the course: on the line starts lap 1 now; anywhere else is the out lap. */
    private fun first(along: Double, offset: Double, speed: Double, time: Long): CourseProgress {
        val onLine = path.closed && (along < LINE_METRES || along > path.lengthMetres - LINE_METRES)
        val progress = if (onLine && along > path.lengthMetres / 2) along - path.lengthMetres else along
        return CourseProgress(
            located = true, alongMetres = along, progressMetres = progress, onCourse = true, offsetMetres = offset,
            speedMps = speed, timeMillis = time,
            lap = if (onLine) 1 else 0,
            lapStartMillis = if (onLine) time else null,
            lastLapMillis = null, bestLapMillis = null,
            nextLineAt = if (onLine) path.lengthMetres else (floor(progress / path.lengthMetres) + 1) * path.lengthMetres,
            finished = false,
        )
    }

    /** The course position nearest (x, y) between [from] and [to] metres along (wrapping on a circuit): along and offset. */
    private fun nearest(x: Double, y: Double, from: Double, to: Double, whole: Boolean = false): Pair<Double, Double>? {
        val n = path.size
        val indices: Sequence<Int> = if (whole) (0 until n).asSequence() else {
            val a = Math.floor(from / path.step).toInt()
            val b = Math.ceil(to / path.step).toInt()
            if (path.closed) (a..b).asSequence().map { Math.floorMod(it, n) }
            else (a.coerceAtLeast(0)..b.coerceAtMost(n - 1)).asSequence()
        }
        var best = -1
        var bestD = Double.POSITIVE_INFINITY
        for (i in indices) {
            val d = hypot(path.xs[i] - x, path.ys[i] - y)
            if (d < bestD) { bestD = d; best = i }
        }
        if (best < 0) return null
        return refine(best, x, y)
    }

    /** Projects onto the two steps either side of sample [i], for an along finer than the 2 m samples. */
    private fun refine(i: Int, x: Double, y: Double): Pair<Double, Double> {
        val n = path.size
        var bestAlong = path.alongOf(i)
        var bestD = hypot(path.xs[i] - x, path.ys[i] - y)
        for (j in listOf(i - 1, i)) {
            val a = if (path.closed) Math.floorMod(j, n) else j
            val b = if (path.closed) (a + 1) % n else a + 1
            if (a < 0 || b >= n) continue
            val bx = path.xs[b] - path.xs[a]
            val by = path.ys[b] - path.ys[a]
            val len2 = bx * bx + by * by
            if (len2 == 0.0) continue
            val t = (((x - path.xs[a]) * bx + (y - path.ys[a]) * by) / len2).coerceIn(0.0, 1.0)
            val d = hypot(path.xs[a] + t * bx - x, path.ys[a] + t * by - y)
            if (d < bestD) {
                bestD = d
                bestAlong = path.alongOf(a) + t * path.step
            }
        }
        if (path.closed && bestAlong >= path.lengthMetres) bestAlong -= path.lengthMetres
        return bestAlong to bestD
    }

    private fun wrapDelta(d: Double): Double {
        val l = path.lengthMetres
        var x = d % l
        if (x > l / 2) x -= l
        if (x < -l / 2) x += l
        return x
    }

    companion object {
        /** Further than this to the side, the car is off the course. */
        const val LOST_METRES = 40.0
        const val BEHIND_METRES = 30.0
        const val AHEAD_METRES = 150.0
        const val AHEAD_SECONDS = 5.0
        /** Within this of the start line, the first fix starts lap 1 at once. */
        const val LINE_METRES = 30.0
        /** Within this of a point-to-point course's end, it is finished. */
        const val FINISH_METRES = 15.0
    }
}
