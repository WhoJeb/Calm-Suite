package app.calm.maps.core.drivermode

import app.calm.maps.core.geo.LatLng
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sqrt

/** What the driver should be doing on a stretch of the racing line: its colour on the map. */
enum class LinePhase { BRAKE, CORNER, THROTTLE }

/** One run of the racing line in a single phase, in driving order; consecutive parts share their joining point. */
data class RacingLinePart(val points: List<LatLng>, val phase: LinePhase)

/**
 * A racing-game style guide over a closed course (ADR 0009 amendment 2026-12-20 (3)): the line to drive, coloured by
 * phase, and the track drawn round it.
 *
 * @property parts the line from the start, in phase runs; on a circuit the last part ends back at the first point.
 * @property leftEdge the track's left edge, the half width left of the course's centreline (on a circuit the first point
 *   is repeated at the end).
 * @property rightEdge the same on the right.
 * @property kerbs short stretches of the inside edge round each real corner's apex, for red and white kerbs.
 * @property apexes where the line clips the inside of each real corner.
 */
data class RacingLine(
    val parts: List<RacingLinePart>,
    val leftEdge: List<LatLng>,
    val rightEdge: List<LatLng>,
    val kerbs: List<List<LatLng>>,
    val apexes: List<LatLng>,
)

/**
 * Works out a racing line round a course: the smoothest line the track's width allows (wide on entry, the inside at the
 * apex, wide on exit), then the speed a road car could carry along it, which decides where to brake, corner and throttle.
 *
 * No course carries a width, so the track is assumed [TRACK_HALF_WIDTH_METRES] either side of its mapped or recorded line.
 * The grip and power figures are a guide for an ordinary road car, not a claim about any car's performance.
 */
object RacingLines {
    /** Half the assumed track width: a 10 m track. */
    const val TRACK_HALF_WIDTH_METRES = 5.0
    /** The line keeps this far inside each edge, so the car's side stays on the track. */
    const val CAR_HALF_WIDTH_METRES = 1.2
    /** The line is worked out on points about this far apart. */
    const val SPACING_METRES = 4.0

    /** Sideways grip, m/s²: a road car on road tyres, a guide only. */
    const val LATERAL_GRIP = 7.0
    /** Braking, m/s². */
    const val BRAKING = 6.0
    /** Acceleration, m/s². */
    const val ACCELERATION = 2.5
    /** Top speed, m/s (about 200 km/h). */
    const val TOP_SPEED = 55.0

    /** The line is cornering where it is tighter than this; straighter is a straight. */
    const val CORNER_RADIUS_METRES = 150.0
    /** A stretch of corner turning less than this in all gets no apex or kerb. */
    const val MIN_CORNER_DEGREES = 15.0
    /** Same-way corners with less than this of straighter line between them are one corner. */
    const val CORNER_MERGE_METRES = 20.0
    /** A kerb reaches this far either side of the apex. */
    const val KERB_HALF_LENGTH_METRES = 15.0
    /** A phase shorter than this joins its neighbour, so the colours don't flicker. */
    const val MIN_PHASE_METRES = 8.0

    /** Coarse to fine: the line is smoothed over points this many apart, then closer and closer. */
    private val STRIDES = intArrayOf(32, 16, 8, 4, 2, 1)
    private const val PASSES = 80
    /** Within this share of the grip limit, the car is cornering at the limit. */
    private const val AT_LIMIT = 0.97
    /** Points this close to the line's most inside point count as the same clipping point. */
    private const val APEX_TOLERANCE_METRES = 0.2

    /** The racing line round [course], smoothing a recorded lap's line more than a mapped one. */
    fun of(course: Course, halfWidthMetres: Double = TRACK_HALF_WIDTH_METRES): RacingLine =
        of(CoursePath.of(course), halfWidthMetres, course.smoothingMetres)

    /**
     * The racing line round [path], for a track [halfWidthMetres] either side of it. The centreline is first smoothed
     * with a Gaussian of half [smoothingMetres], which takes the corners off mapped kinks and the jitter off GPS.
     */
    fun of(
        path: CoursePath,
        halfWidthMetres: Double = TRACK_HALF_WIDTH_METRES,
        smoothingMetres: Double = Course.MAPPED_SMOOTHING_METRES,
    ): RacingLine {
        val track = Track.of(path, smoothingMetres / 2)
        val n = track.size
        val leftEdge = track.edge(halfWidthMetres).map { (x, y) -> path.toLatLng(x, y) }
        val rightEdge = track.edge(-halfWidthMetres).map { (x, y) -> path.toLatLng(x, y) }
        if (n < 5) {
            val centre = (0 until n).map { path.toLatLng(track.xs[it], track.ys[it]) }
            val points = if (track.closed) centre + centre.first() else centre
            return RacingLine(listOf(RacingLinePart(points, LinePhase.THROTTLE)), leftEdge, rightEdge, emptyList(), emptyList())
        }
        val offsets = smoothestOffsets(track, (halfWidthMetres - CAR_HALF_WIDTH_METRES).coerceAtLeast(0.0))
        val lx = DoubleArray(n) { track.xs[it] + offsets[it] * track.nx[it] }
        val ly = DoubleArray(n) { track.ys[it] + offsets[it] * track.ny[it] }
        val kappa = curvature(lx, ly, track.closed)
        val segments = if (track.closed) n else n - 1
        val lengths = DoubleArray(segments) { hypot(lx[(it + 1) % n] - lx[it], ly[(it + 1) % n] - ly[it]) }
        val limits = gripLimits(kappa)
        val speeds = speeds(limits, lengths, track.closed)
        val phases = phases(kappa, limits, speeds, lengths)
        mergeShortRuns(phases, lengths, track.closed)

        val parts = runs(phases, track.closed, fromStart = true).map { (first, count) ->
            RacingLinePart((first..first + count).map { path.toLatLng(lx[it % n], ly[it % n]) }, phases[first])
        }
        val kerbs = mutableListOf<List<LatLng>>()
        val apexes = mutableListOf<LatLng>()
        val reach = Math.round(KERB_HALF_LENGTH_METRES / track.spacing).toInt()
        for ((apex, side) in apexes(kappa, offsets, track)) {
            apexes += path.toLatLng(lx[apex], ly[apex])
            val range = if (track.closed) (apex - reach..apex + reach) else (maxOf(0, apex - reach)..minOf(n - 1, apex + reach))
            kerbs += range.map { k ->
                val i = Math.floorMod(k, n)
                path.toLatLng(track.xs[i] + side * halfWidthMetres * track.nx[i], track.ys[i] + side * halfWidthMetres * track.ny[i])
            }
        }
        return RacingLine(parts, leftEdge, rightEdge, kerbs, apexes)
    }

    /**
     * The course's centreline in flat metres, evenly spaced about [SPACING_METRES] apart, with the unit normal to the
     * left of travel at each point.
     */
    private class Track(val closed: Boolean, val xs: DoubleArray, val ys: DoubleArray, val spacing: Double) {
        val size = xs.size
        val nx = DoubleArray(size)
        val ny = DoubleArray(size)

        init {
            var lastX = 0.0
            var lastY = 1.0
            for (i in 0 until size) {
                val a = if (closed) Math.floorMod(i - 1, size) else maxOf(0, i - 1)
                val b = if (closed) (i + 1) % size else minOf(size - 1, i + 1)
                val tx = xs[b] - xs[a]
                val ty = ys[b] - ys[a]
                val length = hypot(tx, ty)
                if (length > 1e-9) { lastX = -ty / length; lastY = tx / length }
                nx[i] = lastX
                ny[i] = lastY
            }
        }

        /** The line [offset] metres to the left of the centreline (right when negative); a circuit's repeats its start. */
        fun edge(offset: Double): List<Pair<Double, Double>> {
            val edge = (0 until size).map { xs[it] + offset * nx[it] to ys[it] + offset * ny[it] }
            return if (closed && size > 0) edge + edge.first() else edge
        }

        companion object {
            fun of(path: CoursePath, sigmaMetres: Double): Track {
                val segments = maxOf(if (path.closed) 3 else 1, Math.round(path.lengthMetres / SPACING_METRES).toInt())
                val count = if (path.closed) segments else segments + 1
                val spacing = path.lengthMetres / segments
                val xs = DoubleArray(count)
                val ys = DoubleArray(count)
                for (j in 0 until count) {
                    val f = j * spacing / path.step
                    val k = Math.floor(f).toInt()
                    val t = f - k
                    val a = if (path.closed) Math.floorMod(k, path.size) else k.coerceIn(0, path.size - 1)
                    val b = if (path.closed) (a + 1) % path.size else minOf(a + 1, path.size - 1)
                    xs[j] = path.xs[a] + t * (path.xs[b] - path.xs[a])
                    ys[j] = path.ys[a] + t * (path.ys[b] - path.ys[a])
                }
                return Track(path.closed, smooth(xs, path.closed, sigmaMetres / spacing), smooth(ys, path.closed, sigmaMetres / spacing), spacing)
            }

            /** A Gaussian blur of [sigma] samples; an open line's ends use what's there. */
            private fun smooth(values: DoubleArray, closed: Boolean, sigma: Double): DoubleArray {
                if (sigma < 0.3) return values
                val n = values.size
                val radius = Math.ceil(3 * sigma).toInt()
                val weights = DoubleArray(2 * radius + 1) { val x = (it - radius).toDouble(); exp(-x * x / (2 * sigma * sigma)) }
                return DoubleArray(n) { i ->
                    var sum = 0.0
                    var total = 0.0
                    for (k in -radius..radius) {
                        val j = i + k
                        if (!closed && (j < 0 || j >= n)) continue
                        sum += values[Math.floorMod(j, n)] * weights[k + radius]
                        total += weights[k + radius]
                    }
                    sum / total
                }
            }
        }
    }

    /**
     * How far left (positive) of the centreline the line runs at each point, within ±[limit]: the line with the least
     * bending. Each point in turn moves sideways to where it bends its neighbours least (the second difference of the
     * line, over points [STRIDES] apart, coarse first so the whole corner settles quickly). An open course starts and
     * ends on the centreline.
     */
    private fun smoothestOffsets(track: Track, limit: Double): DoubleArray {
        val n = track.size
        val o = DoubleArray(n)
        val cx = track.xs
        val cy = track.ys
        fun x(i: Int) = cx[i] + o[i] * track.nx[i]
        fun y(i: Int) = cy[i] + o[i] * track.ny[i]
        for (k in STRIDES) {
            if (track.closed && 4 * k >= n) continue
            if (!track.closed && 2 * k >= n - 1) continue
            repeat(PASSES) {
                for (i in 0 until n) {
                    val tx: Double
                    val ty: Double
                    if (track.closed) {
                        val a = Math.floorMod(i - 2 * k, n)
                        val b = Math.floorMod(i - k, n)
                        val c = (i + k) % n
                        val d = (i + 2 * k) % n
                        tx = (4 * (x(b) + x(c)) - x(a) - x(d)) / 6
                        ty = (4 * (y(b) + y(c)) - y(a) - y(d)) / 6
                    } else {
                        if (i - k < 0 || i + k > n - 1) continue
                        if (i - 2 * k < 0 || i + 2 * k > n - 1) {
                            tx = (x(i - k) + x(i + k)) / 2
                            ty = (y(i - k) + y(i + k)) / 2
                        } else {
                            tx = (4 * (x(i - k) + x(i + k)) - x(i - 2 * k) - x(i + 2 * k)) / 6
                            ty = (4 * (y(i - k) + y(i + k)) - y(i - 2 * k) - y(i + 2 * k)) / 6
                        }
                    }
                    o[i] = ((tx - cx[i]) * track.nx[i] + (ty - cy[i]) * track.ny[i]).coerceIn(-limit, limit)
                }
            }
        }
        return o
    }

    /** Signed curvature at each point (positive turning left), from the circle through it and the points two either side. */
    private fun curvature(xs: DoubleArray, ys: DoubleArray, closed: Boolean): DoubleArray {
        val n = xs.size
        return DoubleArray(n) { i ->
            val span = if (closed) 2 else minOf(2, i, n - 1 - i)
            if (span == 0) return@DoubleArray 0.0
            val a = Math.floorMod(i - span, n)
            val c = (i + span) % n
            val abx = xs[i] - xs[a]
            val aby = ys[i] - ys[a]
            val bcx = xs[c] - xs[i]
            val bcy = ys[c] - ys[i]
            val d = hypot(abx, aby) * hypot(bcx, bcy) * hypot(xs[c] - xs[a], ys[c] - ys[a])
            if (d < 1e-9) 0.0 else 2 * (abx * bcy - aby * bcx) / d
        }
    }

    /** The most grip allows at each point round the line's curvature, up to [TOP_SPEED]. */
    private fun gripLimits(kappa: DoubleArray): DoubleArray =
        DoubleArray(kappa.size) { val k = abs(kappa[it]); if (k < 1e-9) TOP_SPEED else minOf(TOP_SPEED, sqrt(LATERAL_GRIP / k)) }

    /**
     * The fastest speed at each point: no more than its grip [limits], slowed in time for what's ahead at [BRAKING], and
     * built up at [ACCELERATION]. An open course starts from a standstill; a circuit is worked over three laps and the
     * middle one kept, so the speed carries across the start line.
     */
    private fun speeds(limits: DoubleArray, lengths: DoubleArray, closed: Boolean): DoubleArray {
        val n = limits.size
        val total = if (closed) 3 * n else n
        val v = DoubleArray(total) { limits[it % n] }
        for (j in total - 2 downTo 0) v[j] = minOf(v[j], sqrt(v[j + 1] * v[j + 1] + 2 * BRAKING * lengths[j % lengths.size]))
        if (!closed) v[0] = 0.0
        for (j in 1 until total) v[j] = minOf(v[j], sqrt(v[j - 1] * v[j - 1] + 2 * ACCELERATION * lengths[(j - 1) % lengths.size]))
        val from = if (closed) n else 0
        return DoubleArray(n) { v[from + it] }
    }

    /**
     * The phase of each step between points. Round a real corner at the grip limit is CORNER (a lift, or a balance of
     * throttle); otherwise slowing hard is BRAKE and speeding up, or holding speed on a straight, is THROTTLE.
     */
    private fun phases(kappa: DoubleArray, limits: DoubleArray, speeds: DoubleArray, lengths: DoubleArray): Array<LinePhase> {
        val n = kappa.size
        val cornering = 1.0 / CORNER_RADIUS_METRES
        return Array(lengths.size) { i ->
            val j = (i + 1) % n
            val corner = maxOf(abs(kappa[i]), abs(kappa[j])) > cornering
            val atLimit = speeds[i] >= AT_LIMIT * limits[i] && speeds[j] >= AT_LIMIT * limits[j]
            val change = if (lengths[i] < 1e-9) 0.0 else (speeds[j] * speeds[j] - speeds[i] * speeds[i]) / (2 * lengths[i])
            when {
                corner && atLimit -> LinePhase.CORNER
                change < -BRAKING / 2 -> LinePhase.BRAKE
                change > ACCELERATION / 2 -> LinePhase.THROTTLE
                corner -> LinePhase.CORNER
                else -> LinePhase.THROTTLE
            }
        }
    }

    /** Folds every phase run shorter than [MIN_PHASE_METRES] into its longer neighbour, shortest first. */
    private fun mergeShortRuns(phases: Array<LinePhase>, lengths: DoubleArray, closed: Boolean) {
        val n = phases.size
        while (true) {
            val all = runs(phases, closed, fromStart = false)
            if (all.size <= 1) return
            val metres = all.map { (first, count) -> (first until first + count).sumOf { lengths[it % n] } }
            val shortest = metres.indices.minByOrNull { metres[it] }!!
            if (metres[shortest] >= MIN_PHASE_METRES) return
            val before = if (closed || shortest > 0) Math.floorMod(shortest - 1, all.size) else null
            val after = if (closed || shortest < all.size - 1) (shortest + 1) % all.size else null
            val into = listOfNotNull(before, after).maxByOrNull { metres[it] }!!
            val phase = phases[all[into].first % n]
            val (first, count) = all[shortest]
            for (k in first until first + count) phases[k % n] = phase
        }
    }

    /**
     * Runs of equal phase as (first step, step count). On a circuit a run's steps may wrap past the end; with [fromStart]
     * the runs begin at step 0 (in driving order from the start line), otherwise at a phase change, so no run is cut in two.
     */
    private fun runs(phases: Array<LinePhase>, closed: Boolean, fromStart: Boolean): List<Pair<Int, Int>> {
        val n = phases.size
        if (n == 0) return emptyList()
        val begin = if (!closed || fromStart) 0 else (0 until n).firstOrNull { phases[it] != phases[Math.floorMod(it - 1, n)] } ?: 0
        val out = mutableListOf<Pair<Int, Int>>()
        var i = 0
        while (i < n) {
            var j = i
            while (j + 1 < n && phases[(begin + j + 1) % n] == phases[(begin + i) % n]) j++
            out += (begin + i) to (j - i + 1)
            i = j + 1
        }
        return out
    }

    /**
     * Each real corner of the line as (apex point, side: 1 left, −1 right): a stretch tighter than [CORNER_RADIUS_METRES]
     * one way, turning at least [MIN_CORNER_DEGREES]. The apex is the middle of where the line runs furthest inside.
     */
    private fun apexes(kappa: DoubleArray, offsets: DoubleArray, track: Track): List<Pair<Int, Int>> {
        val n = kappa.size
        val cornering = 1.0 / CORNER_RADIUS_METRES
        fun dir(i: Int) = when {
            kappa[i] > cornering -> 1
            kappa[i] < -cornering -> -1
            else -> 0
        }
        // A circuit is scanned from a change of direction, so no corner is cut in two by where the points begin.
        val begin = if (track.closed) (0 until n).firstOrNull { dir(it) != dir(Math.floorMod(it - 1, n)) } ?: 0 else 0
        fun at(k: Int) = (begin + k) % n
        val stretches = mutableListOf<IntArray>() // [first, last, direction], relative to begin
        var i = 0
        while (i < n) {
            val d = dir(at(i))
            if (d == 0) { i++; continue }
            var j = i
            while (j + 1 < n && dir(at(j + 1)) == d) j++
            val last = stretches.lastOrNull()
            if (last != null && last[2] == d && (i - last[1] - 1) * track.spacing < CORNER_MERGE_METRES) last[1] = j
            else stretches += intArrayOf(i, j, d)
            i = j + 1
        }
        return stretches.mapNotNull { (first, last, d) ->
            val degrees = abs((first..last).sumOf { kappa[at(it)] } * track.spacing) * 180 / PI
            if (degrees < MIN_CORNER_DEGREES) return@mapNotNull null
            val peak = (first..last).maxByOrNull { offsets[at(it)] * d }!!
            val inside = offsets[at(peak)] * d - APEX_TOLERANCE_METRES
            var from = peak
            while (from > first && offsets[at(from - 1)] * d >= inside) from--
            var to = peak
            while (to < last && offsets[at(to + 1)] * d >= inside) to++
            at((from + to) / 2) to d
        }
    }
}
