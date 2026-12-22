package app.calm.maps.core.driving

import app.calm.maps.core.geo.LatLng
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AlertsAheadTest {

    // A straight road heading north along a meridian: 0.001° of latitude is about 111.2 m.
    private val startLat = -37.83
    private val lng = 144.96
    private val route = (0..30).map { LatLng(startLat + it * 0.001, lng) } // about 3.3 km
    private val now = Instant.parse("2026-12-19T00:00:00Z")

    private fun metresNorth(m: Double) = LatLng(startLat + m / 111_195.0, lng)

    private fun alert(
        id: String,
        shape: AlertShape,
        type: AlertType = AlertType.FIXED,
        validity: Validity = Validity.ALWAYS,
        limitKmh: Int? = null,
    ) = Alert(
        id = id,
        type = type,
        shape = shape,
        validity = validity,
        source = AlertSource.VIC,
        licence = Licence.CC_BY_4_0,
        fetchedAt = now,
        limitKmh = limitKmh,
    )

    @Test
    fun nextCameraAheadBecomesAChipWithDistanceAndLimit() {
        val camera = alert("cam", AlertShape.Point(metresNorth(400.0)))
        val chip = nextAlertAhead(route, progressMetres = 0.0, alerts = listOf(camera), now = now, limitAt = { 60 })
        assertEquals(camera, chip?.alert)
        assertEquals(400.0, chip!!.distanceMetres, 1.0)
        assertEquals(60, chip.limitKmh)
        assertEquals("Camera 400 m · 60", chip.text)
    }

    @Test
    fun theAlertsOwnLimitWinsAndNoLimitMeansNoNumber() {
        val withOwn = alert("a", AlertShape.Point(metresNorth(400.0)), limitKmh = 80)
        assertEquals(
            "Camera 400 m · 80",
            nextAlertAhead(route, 0.0, listOf(withOwn), now, limitAt = { 60 })?.text,
        )
        val bare = alert("b", AlertShape.Point(metresNorth(400.0)))
        assertEquals("Camera 400 m", nextAlertAhead(route, 0.0, listOf(bare), now)?.text)
    }

    @Test
    fun picksTheNearestAlertAheadAndIgnoresOnesBehind() {
        val behind = alert("behind", AlertShape.Point(metresNorth(100.0)))
        val far = alert("far", AlertShape.Point(metresNorth(900.0)))
        val near = alert("near", AlertShape.Point(metresNorth(600.0)))
        val chip = nextAlertAhead(route, progressMetres = 300.0, alerts = listOf(behind, far, near), now = now)
        assertEquals("near", chip?.alert?.id)
        assertEquals(300.0, chip!!.distanceMetres, 1.0)
    }

    @Test
    fun nothingBeyondTheLookAheadDistance() {
        val camera = alert("cam", AlertShape.Point(metresNorth(2_500.0)))
        assertNull(nextAlertAhead(route, 0.0, listOf(camera), now, lookAheadMetres = 1_000.0))
        assertEquals("cam", nextAlertAhead(route, 0.0, listOf(camera), now, lookAheadMetres = 3_000.0)?.alert?.id)
    }

    @Test
    fun alertsOffTheRouteAreIgnored() {
        // About 200 m east of the road.
        val offRoad = alert("off", AlertShape.Point(LatLng(startLat + 0.004, lng + 0.0023)))
        assertNull(nextAlertAhead(route, 0.0, listOf(offRoad), now))
    }

    @Test
    fun alertsOutsideTheirValidityAreIgnored() {
        val expired = alert(
            "old",
            AlertShape.Point(metresNorth(400.0)),
            validity = Validity(from = now - Duration.ofDays(2), until = now - Duration.ofDays(1)),
        )
        assertNull(nextAlertAhead(route, 0.0, listOf(expired), now))
    }

    @Test
    fun unmatchedStreetInSuburbAlertsNeverAlert() {
        val unmatched = alert("street", AlertShape.StreetInSuburb("Smith St", listOf("Richmond")), AlertType.MOBILE_APPROVED_SITE)
        assertNull(nextAlertAhead(route, 0.0, listOf(unmatched), now))
    }

    @Test
    fun aRoadSectionAlertsFromWhereItStarts() {
        val zone = alert(
            "p2p",
            AlertShape.RoadSection(listOf(metresNorth(700.0), metresNorth(1_500.0), metresNorth(2_500.0))),
            AlertType.POINT_TO_POINT_ZONE,
        )
        val chip = nextAlertAhead(route, progressMetres = 200.0, alerts = listOf(zone), now = now, lookAheadMetres = 1_000.0)
        assertEquals(500.0, chip!!.distanceMetres, 1.0)
        assertEquals("Point-to-point 500 m", chip.text)
    }

    /** About [m] metres east of the route's start latitude, at [north] metres along it. */
    private fun eastOf(north: Double, m: Double) = LatLng(startLat + north / 111_195.0, lng + m / (111_195.0 * kotlin.math.cos(Math.toRadians(startLat))))

    @Test
    fun aMatchedMobileSiteAlertsWhereTheRouteJoinsItsStreet() {
        // The site's street runs north with the route from 700 m to 1,000 m, then turns off east; the route goes on.
        val site = alert(
            "vic-mobile:Smith Street|Fitzroy#1",
            AlertShape.RoadSection(listOf(metresNorth(700.0), metresNorth(1_000.0), eastOf(1_000.0, 400.0))),
            AlertType.MOBILE_APPROVED_SITE,
        )
        val chip = nextAlertAhead(route, progressMetres = 200.0, alerts = listOf(site), now = now)
        assertEquals(500.0, chip!!.distanceMetres, 5.0)
        assertEquals("Camera 500 m", chip.text)

        // Once on the street, it is behind: nothing more to say.
        assertNull(nextAlertAhead(route, progressMetres = 800.0, alerts = listOf(site), now = now))
    }

    @Test
    fun aMobileSiteOnACrossStreetDoesNotAlert() {
        // An east-west street the route only crosses at 600 m.
        val crossing = alert(
            "vic-mobile:Johnston Street|Fitzroy#1",
            AlertShape.RoadSection(listOf(eastOf(600.0, -300.0), metresNorth(600.0), eastOf(600.0, 300.0))),
            AlertType.MOBILE_APPROVED_SITE,
        )
        assertNull(nextAlertAhead(route, progressMetres = 0.0, alerts = listOf(crossing), now = now))
    }

    @Test
    fun distancesRoundTo50mUnder1kmThenTenthsOfAKm() {
        assertEquals("350 m", formatAlertDistance(374.0))
        assertEquals("400 m", formatAlertDistance(376.0))
        assertEquals("450 m", formatAlertDistance(425.0))
        assertEquals("0 m", formatAlertDistance(20.0))
        assertEquals("950 m", formatAlertDistance(960.0))
        assertEquals("1.0 km", formatAlertDistance(980.0))
        assertEquals("1.2 km", formatAlertDistance(1_240.0))
    }

    @Test
    fun eachKindHasItsChipLabel() {
        assertEquals("Camera", AlertType.FIXED.chipLabel)
        assertEquals("Camera", AlertType.MOBILE_APPROVED_SITE.chipLabel)
        assertEquals("Red-light camera", AlertType.RED_LIGHT.chipLabel)
        assertEquals("Phone camera", AlertType.PHONE_DETECTION_CAMERA.chipLabel)
        assertEquals("Roadworks", AlertType.ROADWORKS.chipLabel)
        assertEquals("Road closed", AlertType.CLOSURE.chipLabel)
        assertEquals("RBT", AlertType.RBT_MARKER.chipLabel)
    }

    @Test
    fun validityIsOpenEndedWhenUnset() {
        assertTrue(Validity.ALWAYS.isValidAt(now))
        val week = Validity(from = now, until = now + Duration.ofDays(7))
        assertTrue(week.isValidAt(now))
        assertFalse(week.isValidAt(now + Duration.ofDays(7)))
        assertFalse(week.isValidAt(now - Duration.ofSeconds(1)))
    }
}
