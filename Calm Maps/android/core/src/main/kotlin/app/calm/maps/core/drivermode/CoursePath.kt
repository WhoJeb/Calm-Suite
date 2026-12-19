package app.calm.maps.core.drivermode

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.geo.METRES_PER_DEGREE
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot

/**
 * A course in flat metres (east, north) round its middle, resampled every [STEP_METRES] along its length: what
 * corners are measured on and positions are tracked against. Fine over a few kilometres, which every course is.
 * A closed path's last sample joins back to its first.
 */
class CoursePath private constructor(
    val closed: Boolean,
    private val originLat: Double,
    private val originLng: Double,
    /** Sample positions, every [step] metres from the start. */
    val xs: DoubleArray,
    val ys: DoubleArray,
    /** The real spacing (the length divided evenly), close to [STEP_METRES]. */
    val step: Double,
    val lengthMetres: Double,
) {
    val size: Int get() = xs.size

    /** Distance along the path of sample [i]. */
    fun alongOf(i: Int): Double = i * step

    /** Sample index nearest to [along] (wrapped on a closed path, clamped on an open one). */
    fun indexAt(along: Double): Int {
        val i = Math.round(along / step).toInt()
        return if (closed) Math.floorMod(i, size) else i.coerceIn(0, size - 1)
    }

    /** Flat metres of [point] relative to the path's origin. */
    fun toLocal(point: LatLng): Pair<Double, Double> {
        val cosLat = cos(originLat * PI / 180)
        return (point.lng - originLng) * cosLat * METRES_PER_DEGREE to (point.lat - originLat) * METRES_PER_DEGREE
    }

    fun toLatLng(x: Double, y: Double): LatLng {
        val cosLat = cos(originLat * PI / 180)
        return LatLng(originLat + y / METRES_PER_DEGREE, originLng + x / (cosLat * METRES_PER_DEGREE))
    }

    /** Heading of the step leaving sample [i], radians counter-clockwise from east. */
    fun headingAt(i: Int): Double {
        val (from, to) = when {
            closed -> i to (i + 1) % size
            i >= size - 1 -> size - 2 to size - 1
            else -> i to i + 1
        }
        return atan2(ys[to] - ys[from], xs[to] - xs[from])
    }

    /**
     * The sample nearest [point] between [from] and [to] metres along (clamped to the path; not wrapped): its distance
     * along and how far [point] is from it.
     */
    fun nearest(point: LatLng, from: Double = 0.0, to: Double = lengthMetres): Pair<Double, Double> {
        val (x, y) = toLocal(point)
        val a = Math.floor(from / step).toInt().coerceIn(0, size - 1)
        val b = Math.ceil(to / step).toInt().coerceIn(0, size - 1)
        var best = a
        var bestD = Double.POSITIVE_INFINITY
        for (i in a..b) {
            val d = hypot(xs[i] - x, ys[i] - y)
            if (d < bestD) { bestD = d; best = i }
        }
        return alongOf(best) to bestD
    }

    /** Distance between two distances along the path, the short way round on a circuit. */
    fun gap(a: Double, b: Double): Double {
        val d = kotlin.math.abs(a - b)
        return if (closed) minOf(d, lengthMetres - d) else d
    }

    companion object {
        const val STEP_METRES = 2.0

        fun of(course: Course): CoursePath = of(course.points, course.closed)

        fun of(points: List<LatLng>, closed: Boolean): CoursePath {
            require(points.size >= 2) { "a course needs at least two points" }
            val originLat = points.sumOf { it.lat } / points.size
            val originLng = points.sumOf { it.lng } / points.size
            val cosLat = cos(originLat * PI / 180)
            val px = points.map { (it.lng - originLng) * cosLat * METRES_PER_DEGREE }.toMutableList()
            val py = points.map { (it.lat - originLat) * METRES_PER_DEGREE }.toMutableList()
            if (closed) {
                // Back to the start; a course whose last point already is the first needs no extra join.
                if (hypot(px.last() - px.first(), py.last() - py.first()) > 0.01) {
                    px += px.first(); py += py.first()
                }
            }
            // Cumulative length along the vertices.
            val cum = DoubleArray(px.size)
            for (i in 1 until px.size) cum[i] = cum[i - 1] + hypot(px[i] - px[i - 1], py[i] - py[i - 1])
            val length = cum.last()
            require(length > 0) { "a course needs some length" }
            val n = maxOf(2, Math.round(length / STEP_METRES).toInt())
            val step = length / n
            // A closed path's samples stop one short of the end (which is the start again).
            val count = if (closed) n else n + 1
            val xs = DoubleArray(count)
            val ys = DoubleArray(count)
            var seg = 0
            for (i in 0 until count) {
                val s = i * step
                while (seg < cum.size - 2 && cum[seg + 1] < s) seg++
                val segLength = cum[seg + 1] - cum[seg]
                val t = if (segLength == 0.0) 0.0 else ((s - cum[seg]) / segLength).coerceIn(0.0, 1.0)
                xs[i] = px[seg] + t * (px[seg + 1] - px[seg])
                ys[i] = py[seg] + t * (py[seg + 1] - py[seg])
            }
            return CoursePath(closed, originLat, originLng, xs, ys, step, length)
        }
    }
}
