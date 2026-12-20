package app.calm.maps.core.driving

import app.calm.maps.core.geo.Geo
import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.geo.METRES_PER_DEGREE
import app.calm.maps.core.geo.positionsOnRoute
import java.time.Duration
import java.time.Instant
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [RouteAlerts] against the way alerts ahead used to be found (every Alert's every point against every route segment,
 * on every fix), which froze the app as a drive started once SA's street sites were on the phone (ANR on 2026-12-20).
 */
class RouteAlertsTest {
    private val now = Instant.parse("2026-12-20T00:00:00Z")
    private val adelaide = LatLng(-34.93, 138.60)

    @Test
    fun givesTheSameChipAsTheOldWayAllAlongTheRoute() {
        val random = Random(7)
        val route = wanderingRoute(random, points = 600, stepMetres = 30.0)
        val alerts = camerasAround(random, route, streetSites = 300, points = 300, zones = 30)
        val fast = RouteAlerts(route, alerts)
        assertTrue(fast.size > 50, "plenty of the alerts are on the route (${fast.size})")

        val length = (0 until route.size - 1).sumOf { Geo.distanceMetres(route[it], route[it + 1]) }
        var chips = 0
        var progress = 0.0
        while (progress < length) {
            for (later in listOf(now, now + Duration.ofDays(3))) {
                val old = OldAlertsAhead.next(route, progress, alerts, later, limitAt = { (it / 1000).toInt() })
                val new = fast.next(progress, later, limitAt = { (it / 1000).toInt() })
                assertEquals(old?.alert?.id, new?.alert?.id, "same alert at $progress m")
                assertEquals(old?.distanceMetres, new?.distanceMetres, "same distance at $progress m")
                assertEquals(old, new)
                if (new != null) chips++
            }
            progress += 37.0
        }
        assertTrue(chips > 100, "chips were compared, not just nulls ($chips)")
    }

    @Test
    fun theFreeFunctionStillAgreesToo() {
        val random = Random(11)
        val route = wanderingRoute(random, points = 300, stepMetres = 40.0)
        val alerts = camerasAround(random, route, streetSites = 80, points = 120, zones = 10)
        for (progress in listOf(0.0, 500.0, 1_000.0, 2_500.0, 5_000.0, 9_000.0)) {
            assertEquals(
                OldAlertsAhead.next(route, progress, alerts, now, lookAheadMetres = 2_000.0),
                nextAlertAhead(route, progress, alerts, now, lookAheadMetres = 2_000.0),
            )
        }
    }

    /**
     * A long drive across Adelaide with SA's street sites, hotspots and fixed cameras on the phone: set up once, then
     * every fix is quick. Before the fix one fix took minutes at this size (see the printed estimate).
     */
    @Test
    fun aLongRouteThroughThousandsOfStreetSitesIsQuickOnEveryFix() {
        val random = Random(2026)
        val route = wanderingRoute(random, points = 5_000, stepMetres = 30.0) // about 150 km
        val alerts = camerasAround(random, route, streetSites = 4_000, points = 2_000, zones = 50, siteRunPoints = 60)

        // The old way, timed on a slice of the sites and scaled up: it looks at everything on every fix.
        val slice = alerts.filter { it.type == AlertType.MOBILE_APPROVED_SITE }.take(40)
        val oldStart = System.nanoTime()
        OldAlertsAhead.next(route, 0.0, slice, now)
        val oldSliceMs = (System.nanoTime() - oldStart) / 1e6
        val oldEstimateMs = oldSliceMs * alerts.size / slice.size

        val setupStart = System.nanoTime()
        val fast = RouteAlerts(route, alerts)
        val setupMs = (System.nanoTime() - setupStart) / 1e6

        val length = (0 until route.size - 1).sumOf { Geo.distanceMetres(route[it], route[it + 1]) }
        val frames = 5_000
        var worstMs = 0.0
        val framesStart = System.nanoTime()
        for (f in 0 until frames) {
            val t = System.nanoTime()
            fast.next(length * f / frames, now, limitAt = { 60 })
            worstMs = maxOf(worstMs, (System.nanoTime() - t) / 1e6)
        }
        val perFrameMs = (System.nanoTime() - framesStart) / 1e6 / frames

        println(
            "RouteAlerts timing: ${alerts.size} alerts, ${route.size} route points, ${fast.size} on the route. " +
                "Old way: about ${"%.0f".format(oldEstimateMs)} ms per fix (${"%.1f".format(oldSliceMs)} ms for ${slice.size} sites). " +
                "New: setup ${"%.0f".format(setupMs)} ms once, then ${"%.4f".format(perFrameMs)} ms per fix (worst ${"%.2f".format(worstMs)} ms).",
        )
        assertTrue(fast.size > 500, "plenty of alerts on the route (${fast.size})")
        assertTrue(setupMs < 5_000, "setup once per route, off the main thread: $setupMs ms")
        assertTrue(perFrameMs < 1.0, "each fix well under a frame: $perFrameMs ms")
        assertTrue(worstMs < 20.0, "no fix takes long: $worstMs ms")
    }

    // --- Made-up but realistic data ---

    private fun offset(from: LatLng, eastMetres: Double, northMetres: Double) = LatLng(
        from.lat + northMetres / METRES_PER_DEGREE,
        from.lng + eastMetres / (METRES_PER_DEGREE * cos(Math.toRadians(from.lat))),
    )

    /** A road that wanders with gentle bends and the odd turn, [points] points [stepMetres] apart. */
    private fun wanderingRoute(random: Random, points: Int, stepMetres: Double): List<LatLng> {
        val out = ArrayList<LatLng>(points)
        var at = adelaide
        var heading = random.nextDouble(0.0, 360.0)
        repeat(points) {
            out += at
            heading += if (random.nextInt(40) == 0) random.nextDouble(-90.0, 90.0) else random.nextDouble(-6.0, 6.0)
            val rad = Math.toRadians(heading)
            at = offset(at, stepMetres * sin(rad), stepMetres * cos(rad))
        }
        return out
    }

    private fun alert(id: String, type: AlertType, shape: AlertShape, validity: Validity = Validity.ALWAYS, label: String = "") =
        Alert(id, type, shape, validity, AlertSource.SA, Licence.CC_BY_4_0, now, label = label)

    /**
     * Street sites (a third along the route, joining it part way and turning off, the rest anywhere near it), point
     * cameras (some on the route, either side, some facing a way) and point-to-point zones along it.
     */
    private fun camerasAround(
        random: Random,
        route: List<LatLng>,
        streetSites: Int,
        points: Int,
        zones: Int,
        siteRunPoints: Int = 30,
    ): List<Alert> {
        val out = ArrayList<Alert>()
        val south = route.minOf { it.lat } - 0.01
        val north = route.maxOf { it.lat } + 0.01
        val west = route.minOf { it.lng } - 0.01
        val east = route.maxOf { it.lng } + 0.01
        fun anywhere() = LatLng(random.nextDouble(south, north), random.nextDouble(west, east))
        val expiring = Validity(until = now + Duration.ofDays(1))

        repeat(streetSites) { n ->
            val line = if (n % 3 == 0) {
                // Along the route for a while, a few metres off its centre line, then off down a side street.
                val from = random.nextInt(route.size - 20)
                val run = random.nextInt(2, 12)
                val side = random.nextDouble(-8.0, 8.0)
                val along = (from until minOf(route.size, from + run)).map { offset(route[it], side, side) }
                val turn = random.nextDouble(0.0, 360.0)
                along + (1..siteRunPoints / 3).map { k ->
                    offset(along.last(), 30.0 * k * sin(Math.toRadians(turn)), 30.0 * k * cos(Math.toRadians(turn)))
                }
            } else {
                val start = anywhere()
                val heading = random.nextDouble(0.0, 360.0)
                (0 until siteRunPoints).map { k -> offset(start, 30.0 * k * sin(Math.toRadians(heading)), 30.0 * k * cos(Math.toRadians(heading))) }
            }
            val type = if (n % 5 == 0) AlertType.MOBILE_SCHEDULED else AlertType.MOBILE_APPROVED_SITE
            out += alert("sa-site:$n#1", type, AlertShape.RoadSection(line), if (n % 7 == 0) expiring else Validity.ALWAYS)
        }
        val labels = listOf("", "Main North Road, Northbound", "Port Road (Southbound)", "SB", "Anzac Highway, Eastbound")
        repeat(points) { n ->
            val at = if (n % 2 == 0) {
                offset(route[random.nextInt(route.size)], random.nextDouble(-25.0, 25.0), random.nextDouble(-25.0, 25.0))
            } else {
                anywhere()
            }
            val type = when (n % 4) {
                0 -> AlertType.FIXED
                1 -> AlertType.RED_LIGHT_SPEED
                2 -> AlertType.RBT_MARKER
                else -> AlertType.ROADWORKS
            }
            out += alert("pt:$n", type, AlertShape.Point(at), if (n % 9 == 0) expiring else Validity.ALWAYS, labels[n % labels.size])
        }
        repeat(zones) { n ->
            val from = random.nextInt(route.size - 60)
            val to = from + random.nextInt(5, 59)
            out += alert("p2p:$n", AlertType.POINT_TO_POINT_ZONE, AlertShape.RoadSection(listOf(route[from], route[(from + to) / 2], route[to])))
        }
        out.shuffle(random)
        return out
    }
}

/** How alerts ahead were found before [RouteAlerts], kept word for word as the answer to check against. */
private object OldAlertsAhead {
    fun next(
        route: List<LatLng>,
        progressMetres: Double,
        alerts: List<Alert>,
        now: Instant,
        lookAheadMetres: Double = DEFAULT_ALERT_LOOK_AHEAD_METRES,
        limitAt: (alongMetres: Double) -> Int? = { null },
    ): AlertChip? {
        val horizon = progressMetres + lookAheadMetres
        val (alert, along) = alerts
            .asSequence()
            .filter { it.validity.isValidAt(now) }
            .mapNotNull { alert -> startOnRoute(route, alert)?.let { alert to it } }
            .filter { (_, along) -> along >= progressMetres && along <= horizon }
            .minByOrNull { (_, along) -> along }
            ?: return null
        val distance = along - progressMetres
        val limit = alert.limitKmh ?: limitAt(along)
        val text = buildString {
            append(alert.type.chipLabel).append(' ').append(formatAlertDistance(distance))
            if (limit != null) append(" · ").append(limit)
        }
        return AlertChip(alert, distance, limit, text)
    }

    private fun startOnRoute(route: List<LatLng>, alert: Alert): Double? = when (val shape = alert.shape) {
        is AlertShape.Point -> sidedProjections(route, shape.at)
            .filter { it.sideMetres <= ALERT_ON_ROUTE_TOLERANCE_METRES }
            .filter { CameraDirection.watchesRoute(alert, it.bearing, it.rightMetres) }
            .minOfOrNull { it.alongMetres }
        is AlertShape.RoadSection ->
            if (alert.type in STREET_SITE_TYPES) streetSiteStartOnRoute(route, shape) else zoneSpanOnRoute(route, shape)?.start
        is AlertShape.StreetInSuburb -> null
    }

    private val STREET_SITE_TYPES = setOf(AlertType.MOBILE_APPROVED_SITE, AlertType.MOBILE_SCHEDULED, AlertType.TRAILER_SITE)
    private const val STREET_SAMPLE_METRES = 20.0

    private fun streetSiteStartOnRoute(route: List<LatLng>, section: AlertShape.RoadSection): Double? {
        val along = sampleLine(section.points, STREET_SAMPLE_METRES)
            .flatMap { positionsOnRoute(route, it, ALERT_ON_ROUTE_TOLERANCE_METRES) }
            .sorted()
        if (along.isEmpty()) return null
        var runStart = along.first()
        var previous = runStart
        for (a in along.drop(1) + Double.MAX_VALUE) {
            if (a - previous > 2 * STREET_SAMPLE_METRES) {
                if (previous - runStart >= STREET_SITE_MIN_OVERLAP_METRES) return runStart
                runStart = a
            }
            previous = a
        }
        return null
    }

    private fun sampleLine(points: List<LatLng>, stepMetres: Double): List<LatLng> {
        if (points.size < 2) return points
        val out = ArrayList<LatLng>()
        for (i in 0 until points.size - 1) {
            val a = points[i]
            val b = points[i + 1]
            val steps = maxOf(1, kotlin.math.ceil(Geo.distanceMetres(a, b) / stepMetres).toInt())
            for (k in 0 until steps) {
                val t = k.toDouble() / steps
                out += LatLng(a.lat + (b.lat - a.lat) * t, a.lng + (b.lng - a.lng) * t)
            }
        }
        out += points.last()
        return out
    }
}
