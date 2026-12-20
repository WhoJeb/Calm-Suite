package app.calm.maps.core.geo

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A route's segments filed in a grid, so finding where a point lies on the route looks only at the few segments near
 * it instead of every one (ADR 0008 amendment 2026-12-20 (5)). Built once per route, off the main thread.
 *
 * Each segment is filed under every grid cell within [toleranceMetres] of it, so a point's own cell holds every segment
 * it could lie on within that tolerance. The answers are exactly [projectOntoRoute]'s (and the camera code's sided
 * projections) for those segments, with the same arithmetic in the same order, so nothing an Alert would match is lost
 * and no distance moves.
 */
class RouteIndex(val route: List<LatLng>, val toleranceMetres: Double) {
    private val segments = max(0, route.size - 1)

    // Per segment, as projectOntoRoute works them out.
    private val cosLat = DoubleArray(segments)
    private val bx = DoubleArray(segments)
    private val by = DoubleArray(segments)
    private val lengthSq = DoubleArray(segments)
    private val length = DoubleArray(segments)

    /** How far along the route each segment starts, summed in driving order as [projectOntoRoute] sums it. */
    private val travelled = DoubleArray(segments)

    private val cells = HashMap<Long, IntArray>()

    private var minLat = Double.MAX_VALUE
    private var maxLat = -Double.MAX_VALUE
    private var minLng = Double.MAX_VALUE
    private var maxLng = -Double.MAX_VALUE

    init {
        var sum = 0.0
        val building = HashMap<Long, IntList>()
        for (i in 0 until segments) {
            val a = route[i]
            val b = route[i + 1]
            val c = cos(a.lat * PI / 180.0)
            cosLat[i] = c
            bx[i] = (b.lng - a.lng) * c * METRES_PER_DEGREE
            by[i] = (b.lat - a.lat) * METRES_PER_DEGREE
            lengthSq[i] = bx[i] * bx[i] + by[i] * by[i]
            length[i] = sqrt(lengthSq[i])
            travelled[i] = sum
            sum += length[i]
            file(i, a, b, c, building)
        }
        for ((key, list) in building) cells[key] = list.toArray()
    }

    /** Files segment [i] (from [a] to [b]) under each cell within the tolerance of it, a cell-sized piece at a time. */
    private fun file(i: Int, a: LatLng, b: LatLng, cosA: Double, into: HashMap<Long, IntList>) {
        // A point within the tolerance (flat metres at a's latitude, as the projection measures) is within these of
        // the segment in degrees; a little extra for rounding.
        val latMargin = toleranceMetres / METRES_PER_DEGREE * MARGIN_SLACK + 1e-9
        val lngMargin = toleranceMetres / (max(cosA, 1e-6) * METRES_PER_DEGREE) * MARGIN_SLACK + 1e-9
        val pieces = max(1, ceil(max(abs(b.lat - a.lat), abs(b.lng - a.lng)) / CELL_DEGREES).toInt())
        for (k in 0 until pieces) {
            val t0 = k.toDouble() / pieces
            val t1 = (k + 1).toDouble() / pieces
            val lat0 = a.lat + (b.lat - a.lat) * t0
            val lat1 = a.lat + (b.lat - a.lat) * t1
            val lng0 = a.lng + (b.lng - a.lng) * t0
            val lng1 = a.lng + (b.lng - a.lng) * t1
            val south = min(lat0, lat1) - latMargin
            val north = max(lat0, lat1) + latMargin
            val west = min(lng0, lng1) - lngMargin
            val east = max(lng0, lng1) + lngMargin
            minLat = min(minLat, south)
            maxLat = max(maxLat, north)
            minLng = min(minLng, west)
            maxLng = max(maxLng, east)
            for (row in cell(south)..cell(north)) {
                for (col in cell(west)..cell(east)) {
                    into.getOrPut(key(row, col)) { IntList() }.addOnce(i)
                }
            }
        }
    }

    /** The segments (ascending) [point] could lie on within the tolerance; may hold a few more. */
    private fun near(point: LatLng): IntArray {
        if (point.lat < minLat || point.lat > maxLat || point.lng < minLng || point.lng > maxLng) return EMPTY
        return cells[key(cell(point.lat), cell(point.lng))] ?: EMPTY
    }

    /**
     * Whether any part of the route comes within the tolerance of the box [south]..[north], [west]..[east]: a quick
     * test that lets an Alert far from the route be passed over without looking at its points.
     */
    fun touches(south: Double, west: Double, north: Double, east: Double): Boolean {
        if (north < minLat || south > maxLat || east < minLng || west > maxLng) return false
        val rows = cell(max(south, minLat))..cell(min(north, maxLat))
        val cols = cell(max(west, minLng))..cell(min(east, maxLng))
        val count = (rows.last - rows.first + 1).toLong() * (cols.last - cols.first + 1)
        if (count > MAX_BOX_CELLS) return true
        for (row in rows) for (col in cols) if (key(row, col) in cells) return true
        return false
    }

    /**
     * The along-route distances at which [point] lies on the route, within [tolerance] to the side (at most the
     * index's own), in driving order: [positionsOnRoute] without looking at far segments.
     */
    fun positionsOf(point: LatLng, tolerance: Double = toleranceMetres): List<Double> {
        require(tolerance <= toleranceMetres) { "tolerance $tolerance is wider than the index's $toleranceMetres" }
        val out = ArrayList<Double>(2)
        for (i in near(point)) {
            val a = route[i]
            val px = (point.lng - a.lng) * cosLat[i] * METRES_PER_DEGREE
            val py = (point.lat - a.lat) * METRES_PER_DEGREE
            val t = if (lengthSq[i] == 0.0) 0.0 else ((px * bx[i] + py * by[i]) / lengthSq[i]).coerceIn(0.0, 1.0)
            val side = hypot(px - t * bx[i], py - t * by[i])
            if (side <= tolerance) out += travelled[i] + t * length[i]
        }
        return out
    }

    /** One segment [point] lies beside: along the route, to the side, how far to the right (negative: left), and the segment's heading. */
    data class Beside(val alongMetres: Double, val sideMetres: Double, val rightMetres: Double, val bearing: Double)

    /** Every segment [point] lies beside within [tolerance], in driving order, keeping which side it is on. */
    fun besideOf(point: LatLng, tolerance: Double = toleranceMetres): List<Beside> {
        require(tolerance <= toleranceMetres) { "tolerance $tolerance is wider than the index's $toleranceMetres" }
        val out = ArrayList<Beside>(2)
        for (i in near(point)) {
            val a = route[i]
            val px = (point.lng - a.lng) * cosLat[i] * METRES_PER_DEGREE
            val py = (point.lat - a.lat) * METRES_PER_DEGREE
            val t = if (lengthSq[i] == 0.0) 0.0 else ((px * bx[i] + py * by[i]) / lengthSq[i]).coerceIn(0.0, 1.0)
            val side = hypot(px - t * bx[i], py - t * by[i])
            if (side > tolerance) continue
            // x east, y north: a negative cross product is to the right of the direction of travel.
            val cross = if (length[i] == 0.0) 0.0 else (bx[i] * py - by[i] * px) / length[i]
            out += Beside(travelled[i] + t * length[i], side, -cross, Geo.bearingDegrees(a, route[i + 1]))
        }
        return out
    }

    private fun cell(degrees: Double): Int = floor(degrees / CELL_DEGREES).toInt()

    private fun key(row: Int, col: Int): Long = (row.toLong() shl 32) or (col.toLong() and 0xffffffffL)

    /** A growable list of segment numbers that skips a number just added (a segment's pieces share cells). */
    private class IntList {
        private var items = IntArray(4)
        private var size = 0

        fun addOnce(value: Int) {
            if (size > 0 && items[size - 1] == value) return
            if (size == items.size) items = items.copyOf(size * 2)
            items[size++] = value
        }

        fun toArray(): IntArray = items.copyOf(size)
    }

    companion object {
        /** The grid's cell, in degrees: about a kilometre. */
        const val CELL_DEGREES = 0.01

        private const val MARGIN_SLACK = 1.01

        /** A box bigger than this many cells is just taken to touch the route; looking costs more than it saves. */
        private const val MAX_BOX_CELLS = 400L

        private val EMPTY = IntArray(0)
    }
}
