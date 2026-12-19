package app.calm.maps.core.drivermode

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.geo.METRES_PER_DEGREE
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Synthetic course shapes drawn in flat metres near Sandown and turned into points: straights and arcs of known
 * radius, so a test knows exactly how sharp each corner is.
 */
internal class Shapes(private val origin: LatLng = LatLng(-37.95, 145.16)) {
    private var x = 0.0
    private var y = 0.0
    /** Heading in radians, counter-clockwise from east. */
    private var heading = 0.0
    private val points = mutableListOf(toLatLng(0.0, 0.0))

    fun straight(metres: Double, step: Double = 10.0): Shapes {
        var done = 0.0
        while (done < metres - 1e-9) {
            val d = minOf(step, metres - done)
            x += cos(heading) * d
            y += sin(heading) * d
            points += toLatLng(x, y)
            done += d
        }
        return this
    }

    /** An arc of [radius] metres turning [degrees] to the left (or right), a point every [step] metres. */
    fun arc(radius: Double, degrees: Double, left: Boolean, step: Double = 3.0): Shapes {
        val total = degrees * PI / 180
        val sign = if (left) 1.0 else -1.0
        val length = radius * total
        val n = maxOf(2, (length / step).toInt())
        val cx = x - sign * sin(heading) * radius
        val cy = y + sign * cos(heading) * radius
        val start = heading
        for (i in 1..n) {
            val h = start + sign * total * i / n
            x = cx + sign * sin(h) * radius
            y = cy - sign * cos(h) * radius
            points += toLatLng(x, y)
        }
        heading = start + sign * total
        return this
    }

    fun left(radius: Double, degrees: Double) = arc(radius, degrees, left = true)
    fun right(radius: Double, degrees: Double) = arc(radius, degrees, left = false)

    fun points(): List<LatLng> = points.toList()

    fun course(closed: Boolean = false, source: CourseSource = CourseSource.OSM, name: String = "Test course") =
        Course(id = "test", name = name, points = points(), closed = closed, source = source)

    private fun toLatLng(ex: Double, ny: Double): LatLng {
        val lat = origin.lat + ny / METRES_PER_DEGREE
        val lng = origin.lng + ex / (METRES_PER_DEGREE * cos(origin.lat * PI / 180))
        return LatLng(lat, lng)
    }
}
