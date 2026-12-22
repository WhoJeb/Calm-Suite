package app.calm.maps.core.drivermode

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sqrt

enum class Turn { LEFT, RIGHT }

/**
 * One corner of a course, measured from its shape (ADR 0009 decision 1).
 *
 * @property startMetres where it starts along the course (0 until the course's length).
 * @property lengthMetres how long it is; on a circuit it may run past the start line.
 * @property radiusMetres its tightest radius, which decides its grade.
 * @property angleDegrees how far it turns in all.
 */
data class Corner(
    val startMetres: Double,
    val lengthMetres: Double,
    val apexMetres: Double,
    val turn: Turn,
    val radiusMetres: Double,
    val angleDegrees: Double,
    val tightens: Boolean = false,
    val opens: Boolean = false,
    val dontCut: Boolean = false,
    /** On a road route, the junction this is (called by its own words, not graded by radius); null for a bend. */
    val junction: Junction? = null,
    /** For a roundabout, the exit to take, where the router gives one. */
    val exit: Int? = null,
) {
    val endMetres: Double get() = startMetres + lengthMetres

    /** Turns 100° or more. */
    val long: Boolean get() = angleDegrees >= LONG_DEGREES

    companion object {
        const val LONG_DEGREES = 100.0
    }
}

/**
 * Finds a course's corners: the heading is smoothed (a Gaussian of the course's smoothing distance), curvature is its
 * rate of change, and a corner is where the radius stays under [STRAIGHT_RADIUS_METRES] one way (ADR 0009 decision 1).
 */
object Corners {
    /** Tighter than this is a corner; anything straighter is a straight. */
    const val STRAIGHT_RADIUS_METRES = 350.0
    /**
     * Same-direction bends closer than this (measured on the smoothed curvature, which eats about 10 m off each end of
     * a straight, so about 30 m of real straight) are one corner.
     */
    const val MERGE_GAP_METRES = 10.0
    /** A bend turning less than this in all is noise. */
    const val MIN_ANGLE_DEGREES = 15.0
    /** The last third this much tighter (or more open) than the first: "tightens" ("opens"). */
    const val CHANGE_RATIO = 1.6
    /** Only corners at least this long are judged for tightening or opening. */
    const val MIN_CHANGE_LENGTH_METRES = 30.0
    /** "Don't cut": another part of the course within this far inside the apex... */
    const val DONT_CUT_METRES = 15.0
    /** ...that is at least this far away along the course. */
    const val DONT_CUT_ALONG_METRES = 60.0

    fun find(path: CoursePath, smoothingMetres: Double = Course.MAPPED_SMOOTHING_METRES): List<Corner> {
        val n = path.size
        if (n < 3) return emptyList()
        val kappa = smoothedCurvature(path, smoothingMetres)
        val threshold = 1.0 / STRAIGHT_RADIUS_METRES
        fun dir(i: Int) = when {
            kappa[i] > threshold -> 1
            kappa[i] < -threshold -> -1
            else -> 0
        }
        // A closed path is scanned from a straight, so no corner is cut in two by where the samples begin.
        val offset = if (path.closed) (0 until n).firstOrNull { dir(it) == 0 } ?: return emptyList() else 0
        val runs = mutableListOf<IntArray>() // [first, last, direction], indices relative to offset
        var i = 0
        while (i < n) {
            val d = dir((i + offset) % n)
            if (d == 0) { i++; continue }
            var j = i
            while (j + 1 < n && dir((j + 1 + offset) % n) == d) j++
            val last = runs.lastOrNull()
            if (last != null && last[2] == d && (i - last[1] - 1) * path.step < MERGE_GAP_METRES) last[1] = j
            else runs += intArrayOf(i, j, d)
            i = j + 1
        }
        return runs.mapNotNull { (first, last, d) -> corner(path, kappa, first, last, d, offset) }
    }

    private fun corner(path: CoursePath, kappa: DoubleArray, first: Int, last: Int, d: Int, offset: Int): Corner? {
        val n = path.size
        fun at(k: Int) = (k + offset) % n
        var angle = 0.0
        var peak = 0.0
        var apex = first
        for (k in first..last) {
            val v = kappa[at(k)]
            angle += v * path.step
            if (abs(v) > peak) { peak = abs(v); apex = k }
        }
        val degrees = abs(angle) * 180 / PI
        if (degrees < MIN_ANGLE_DEGREES || peak == 0.0) return null
        val length = (last - first + 1) * path.step
        val third = (last - first + 1) / 3
        var tightens = false
        var opens = false
        if (length >= MIN_CHANGE_LENGTH_METRES && third > 0) {
            val entry = (first until first + third).sumOf { abs(kappa[at(it)]) } / third
            val exit = (last - third + 1..last).sumOf { abs(kappa[at(it)]) } / third
            tightens = exit >= entry * CHANGE_RATIO
            opens = entry >= exit * CHANGE_RATIO
        }
        val start = path.alongOf(at(first))
        val apexAt = at(apex)
        return Corner(
            startMetres = start,
            lengthMetres = length,
            apexMetres = path.alongOf(apexAt),
            turn = if (d > 0) Turn.LEFT else Turn.RIGHT,
            radiusMetres = 1.0 / peak,
            angleDegrees = degrees,
            tightens = tightens,
            opens = opens,
            dontCut = somethingInside(path, apexAt, d),
        )
    }

    /** Whether another part of the course, well away along it, lies just inside the apex at sample [apex]. */
    private fun somethingInside(path: CoursePath, apex: Int, d: Int): Boolean {
        val h = path.headingAt(apex)
        // The inside is to the left of the heading on a left-hander, to the right on a right-hander.
        val nx = -kotlin.math.sin(h) * d
        val ny = kotlin.math.cos(h) * d
        val ax = path.xs[apex]
        val ay = path.ys[apex]
        val apexAlong = path.alongOf(apex)
        for (k in 0 until path.size) {
            if (path.gap(path.alongOf(k), apexAlong) < DONT_CUT_ALONG_METRES) continue
            val dx = path.xs[k] - ax
            val dy = path.ys[k] - ay
            if (hypot(dx, dy) <= DONT_CUT_METRES && dx * nx + dy * ny > 0) return true
        }
        return false
    }

    /** Signed curvature per sample (positive turning left), smoothed with a Gaussian of [sigmaMetres]. */
    internal fun smoothedCurvature(path: CoursePath, sigmaMetres: Double): DoubleArray {
        val n = path.size
        val raw = DoubleArray(n)
        // Curvature at sample i: the heading change from the step arriving to the step leaving, over one step.
        for (i in 0 until n) {
            if (!path.closed && (i == 0 || i == n - 1)) continue
            val before = path.headingAt(if (i == 0) n - 1 else i - 1)
            val after = path.headingAt(i)
            raw[i] = wrap(after - before) / path.step
        }
        val radius = (3 * sigmaMetres / path.step).toInt().coerceAtLeast(1)
        val weights = DoubleArray(2 * radius + 1) { k ->
            val x = (k - radius) * path.step
            exp(-x * x / (2 * sigmaMetres * sigmaMetres))
        }
        val total = weights.sum()
        val out = DoubleArray(n)
        for (i in 0 until n) {
            var sum = 0.0
            for (k in -radius..radius) {
                val j = i + k
                val v = when {
                    path.closed -> raw[Math.floorMod(j, n)]
                    j < 0 || j >= n -> 0.0
                    else -> raw[j]
                }
                sum += v * weights[k + radius]
            }
            out[i] = sum / total
        }
        return out
    }

    private fun wrap(a: Double): Double {
        var x = a
        while (x > PI) x -= 2 * PI
        while (x < -PI) x += 2 * PI
        return x
    }

}
