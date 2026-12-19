package app.calm.maps.core.driving

import app.calm.maps.core.geo.LatLng
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * South Australia's fixed and red-light cameras from OpenStreetMap, against `sa-osm-cameras-overpass.json`: the real
 * answer to [OsmCameraReader.query] for `AU-SA` from overpass-api.de on 2026-12-20 (OSM data as of
 * 2026-12-19T13:51Z, © OpenStreetMap contributors, ODbL), trimmed to 39 of its 502 elements with every value unchanged:
 *
 * - both `average_speed` relations (the Southern Expressway's point-to-point zone, one each way) and their cameras;
 * - three `traffic_signals` relations with a camera as `device`, two of them with an untagged-ref duplicate node
 *   about 10 m away, and one mapped with the camera as `from` and an untagged node as `device`;
 * - one `traffic_signals` relation with no camera at all;
 * - ten `highway=speed_camera` nodes in no relation, including two "Reg Safety Camera" ones 56 m apart and two with
 *   the same ref 44 m apart.
 *
 * SA has no `enforcement=maxspeed` relation, so that kind is tested on a small hand-written answer.
 * Expected values come from a separate Python script over the same file, not from the reader.
 */
class OsmCameraReaderTest {

    private val fetchedAt = Instant.parse("2026-12-20T01:00:00Z")

    private fun sample(name: String): ByteArray =
        requireNotNull(javaClass.getResourceAsStream("/driving/$name")) { "missing sample $name" }.readBytes()

    private fun readSa(bytes: ByteArray = sample("sa-osm-cameras-overpass.json")) =
        OsmCameraReader.read(bytes, fetchedAt, Licence.ODBL, AlertSource.SA, "sa-fixed")

    @Test
    fun eachCameraIsOneAlertOfItsKind() {
        val alerts = readSa()
        val byType = alerts.groupingBy { it.type }.eachCount()
        assertEquals(8, byType[AlertType.FIXED])
        assertEquals(4, byType[AlertType.RED_LIGHT_SPEED])
        assertEquals(4, byType[AlertType.POINT_TO_POINT_ZONE])
        assertEquals(16, alerts.size)
        assertTrue(alerts.all { it.source == AlertSource.SA && it.licence == Licence.ODBL && it.fetchedAt == fetchedAt })
        assertTrue(alerts.all { it.shape is AlertShape.Point && it.validity == Validity.ALWAYS })
    }

    @Test
    fun idsComeFromTheOsmNode() {
        val alerts = readSa()
        assertEquals(alerts.size, alerts.map { it.id }.toSet().size)
        val plain = alerts.single { it.id == "sa-fixed:n8653655045" }
        assertEquals(AlertType.FIXED, plain.type)
        // Mount Gambier, "84 Safety Camera 50 Km/h".
        assertEquals(AlertShape.Point(LatLng(-37.8264881, 140.7745485)), plain.shape)
        assertEquals(50, plain.limitKmh)
        assertEquals("Safety camera 84", plain.label)
    }

    @Test
    fun aCameraThatIsAlsoARelationsDeviceIsReadOnceAsRedLightAndSpeedWithItsDirectionOfTravel() {
        val alerts = readSa()
        val camera = alerts.filter { it.id == "sa-fixed:n8660760269" }.single()
        assertEquals(AlertType.RED_LIGHT_SPEED, camera.type)
        // from (250120350) towards to (250120325): 217.3° in the Python check.
        assertEquals(217.3, assertNotNull(camera.travelBearing), 0.1)
        assertEquals(50, camera.limitKmh)
        assertEquals("Safety camera 147", camera.label)
    }

    @Test
    fun aNodeAFewMetresFromAnotherCameraIsADuplicate() {
        val ids = readSa().map { it.id }.toSet()
        // 13396471078 is 10.5 m from camera 147, 13396471077 9.9 m from camera 148; neither has a ref.
        assertTrue("sa-fixed:n13396471078" !in ids)
        assertTrue("sa-fixed:n13396471077" !in ids)
        // Two cameras with the same ref 44 m apart are both kept.
        assertTrue("sa-fixed:n9176459768" in ids && "sa-fixed:n9176459769" in ids)
    }

    @Test
    fun averageSpeedZonesGiveTheirCamerasAtBothEnds() {
        val zones = readSa().filter { it.type == AlertType.POINT_TO_POINT_ZONE }
        assertEquals(
            setOf("sa-fixed:n8663680045", "sa-fixed:n8663680046", "sa-fixed:n8663709633", "sa-fixed:n8663709634"),
            zones.map { it.id }.toSet(),
        )
        assertTrue(zones.all { it.limitKmh == 110 })
        // Each relation runs from its `from` camera to its `device` camera, one carriageway each way.
        assertEquals(227.1, assertNotNull(zones.single { it.id == "sa-fixed:n8663680046" }.travelBearing), 0.1)
        assertEquals(47.2, assertNotNull(zones.single { it.id == "sa-fixed:n8663709634" }.travelBearing), 0.1)
        assertEquals("Safety cameras 631, 633, 635", zones.single { it.id == "sa-fixed:n8663680046" }.label)
    }

    @Test
    fun aRelationWithTheCameraInAnotherRoleUsesTheCameraNotTheUntaggedDevice() {
        val alerts = readSa()
        val ids = alerts.map { it.id }.toSet()
        assertTrue("sa-fixed:n246854884" !in ids)
        val camera = alerts.single { it.id == "sa-fixed:n8978485379" }
        assertEquals(AlertType.RED_LIGHT_SPEED, camera.type)
        assertEquals(271.5, assertNotNull(camera.travelBearing), 0.1)
    }

    @Test
    fun aPlainSpeedCameraHasNoDirectionBecauseOsmDirectionIsWhereItFaces() {
        // 8653782517 is tagged direction=229: the way the camera points, which may be towards or away from traffic.
        val camera = readSa().single { it.id == "sa-fixed:n8653782517" }
        assertEquals(AlertType.FIXED, camera.type)
        assertNull(camera.travelBearing)
        assertEquals(60, camera.limitKmh)
    }

    @Test
    fun aRefWithoutASiteNumberGivesAPlainLabel() {
        val alerts = readSa()
        assertEquals("Safety cameras 613, 615, 617", alerts.single { it.id == "sa-fixed:n9176459768" }.label)
        assertEquals(OsmCameraReader.NO_REF_LABEL, alerts.single { it.id == "sa-fixed:n9213020098" }.label)
    }

    @Test
    fun aRedLightRelationWhoseDeviceIsNoSpeedCameraIsARedLightCamera() {
        val json = overpass(
            """{"type":"node","id":1,"lat":-34.90,"lon":138.60}""",
            """{"type":"node","id":2,"lat":-34.9001,"lon":138.60}""",
            """{"type":"node","id":3,"lat":-34.9005,"lon":138.60,"tags":{"highway":"traffic_signals"}}""",
            """{"type":"relation","id":10,"members":[{"type":"node","ref":1,"role":"from"},{"type":"node","ref":2,"role":"device"},{"type":"node","ref":3,"role":"to"}],"tags":{"type":"enforcement","enforcement":"traffic_signals"}}""",
        )
        val camera = readSa(json).single()
        assertEquals("sa-fixed:n2", camera.id)
        assertEquals(AlertType.RED_LIGHT, camera.type)
        assertEquals(180.0, assertNotNull(camera.travelBearing), 0.5)
    }

    @Test
    fun aMaxspeedRelationIsAFixedCameraWithItsLimit() {
        val json = overpass(
            """{"type":"node","id":1,"lat":-34.90,"lon":138.60}""",
            """{"type":"node","id":2,"lat":-34.90,"lon":138.601,"tags":{"highway":"speed_camera"}}""",
            """{"type":"relation","id":10,"members":[{"type":"node","ref":2,"role":"device"},{"type":"node","ref":1,"role":"from"}],"tags":{"type":"enforcement","enforcement":"maxspeed","maxspeed":"80"}}""",
        )
        val camera = readSa(json).single()
        assertEquals(AlertType.FIXED, camera.type)
        assertEquals(80, camera.limitKmh)
        assertEquals(90.0, assertNotNull(camera.travelBearing), 0.5)
    }

    @Test
    fun otherEnforcementKindsAreLeftOut() {
        val json = overpass(
            """{"type":"node","id":2,"lat":-34.90,"lon":138.601,"tags":{"highway":"speed_camera"}}""",
            """{"type":"relation","id":10,"members":[{"type":"node","ref":2,"role":"device"}],"tags":{"type":"enforcement","enforcement":"toll"}}""",
        )
        // The camera node is still a camera; the toll relation doesn't make it anything else.
        assertEquals(AlertType.FIXED, readSa(json).single().type)
    }

    @Test
    fun aMalformedAnswerIsAFormatError() {
        assertFailsWith<CameraListFormatException> { readSa("<html><p>runtime error</p></html>".toByteArray()) }
        assertFailsWith<CameraListFormatException> { readSa("""{"version":0.6}""".toByteArray()) }
        // Overpass reports a timeout inside a 200 answer, with whatever it had found so far.
        assertFailsWith<CameraListFormatException> {
            readSa("""{"version":0.6,"elements":[],"remark":"runtime error: Query timed out in \"query\" at line 4 after 61 seconds."}""".toByteArray())
        }
    }

    @Test
    fun saCameraUseNeverHidesTheFixedCamerasAndTheyAlertWithMobileAlertsOff() {
        // With SA's usage data on the phone, unused mobile sites are dropped; fixed cameras are no mobile site.
        val alerts = readSa()
        assertEquals(alerts, withCameraUsage(alerts, mapOf(AlertSource.SA to emptyMap()), HotspotWindow.MONTHS_12, showAllApproved = false))
        assertEquals(alerts, alertsForDrive(alerts, mobileSiteAlerts = false))
    }

    @Test
    fun theQueryAsksForTheStatesCamerasAndEnforcementDevicesAsJson() {
        val q = OsmCameraReader.query("AU-SA")
        assertTrue(q.startsWith("[out:json][timeout:"), q)
        assertTrue("""area["ISO3166-2"="AU-SA"]""" in q, q)
        assertTrue("""node["highway"="speed_camera"]""" in q, q)
        assertTrue("maxspeed|traffic_signals|average_speed" in q, q)
        assertTrue("node(r.rels)" in q, q)
    }

    private fun overpass(vararg elements: String) =
        """{"version":0.6,"elements":[${elements.joinToString(",")}]}""".toByteArray()
}
