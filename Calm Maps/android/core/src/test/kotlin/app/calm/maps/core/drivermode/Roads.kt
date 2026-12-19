package app.calm.maps.core.drivermode

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.geo.METRES_PER_DEGREE
import app.calm.maps.core.trip.Leg
import app.calm.maps.core.trip.Maneuver
import app.calm.maps.core.trip.ManeuverModifier
import app.calm.maps.core.trip.ManeuverType
import app.calm.maps.core.trip.Route
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * A synthetic road route, as the router would send it: a shape with a vertex at each junction and the manoeuvres
 * placed on those vertices. Junction turns are sharp (one vertex), bends are arcs of known radius.
 */
internal class Roads(private val origin: LatLng = LatLng(-37.80, 144.96)) {
    private var x = 0.0
    private var y = 0.0
    /** Heading in radians, counter-clockwise from east. */
    private var heading = 0.0
    private val points = mutableListOf(toLatLng(0.0, 0.0))
    private val marks = mutableListOf<Triple<Int, ManeuverType, Pair<ManeuverModifier?, Int?>>>(Triple(0, ManeuverType.DEPART, null to null))

    fun straight(metres: Double, step: Double = 25.0): Roads {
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

    /** A bend: an arc of [radius] metres turning [degrees] (left positive), a vertex every [step] metres. */
    fun bend(radius: Double, degrees: Double, step: Double = 3.0): Roads {
        val sign = if (degrees > 0) 1.0 else -1.0
        val total = kotlin.math.abs(degrees) * PI / 180
        val n = maxOf(2, (radius * total / step).toInt())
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

    /** A junction here: the road turns [degrees] (left positive) on one vertex, and the router names a manoeuvre. */
    fun junction(type: ManeuverType, modifier: ManeuverModifier?, degrees: Double, exit: Int? = null): Roads {
        marks += Triple(points.size - 1, type, modifier to exit)
        heading += degrees * PI / 180
        return this
    }

    fun route(): Route {
        val shape = points.toList()
        val along = DoubleArray(shape.size)
        for (i in 1 until shape.size) along[i] = along[i - 1] + Geo.distanceMetres(shape[i - 1], shape[i])
        val all = marks + Triple(shape.size - 1, ManeuverType.ARRIVE, null to null)
        val maneuvers = all.mapIndexed { k, (index, type, extra) ->
            val next = all.getOrNull(k + 1)?.first ?: index
            Maneuver(
                type = type, modifier = extra.first, streetName = null,
                distanceToNextMetres = along[next] - along[index], distanceAlongRouteMetres = along[index],
                location = shape[index], exitNumber = extra.second,
            )
        }
        val leg = Leg(maneuvers, along.last(), along.last() / 15, shape)
        return Route(listOf(leg), shape)
    }

    private fun toLatLng(ex: Double, ny: Double): LatLng {
        val lat = origin.lat + ny / METRES_PER_DEGREE
        val lng = origin.lng + ex / (METRES_PER_DEGREE * cos(origin.lat * PI / 180))
        return LatLng(lat, lng)
    }
}
