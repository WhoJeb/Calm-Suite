package app.calm.maps.core.driving

import app.calm.maps.core.geo.LatLng
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Readers against saved copies of each state's real published files, all downloaded unchanged on
 * 2026-12-19 into `src/test/resources/driving/` (none are synthetic):
 * - `qld-active-mobile-speed-camera-sites.csv`: data.qld.gov.au "Active mobile speed camera sites",
 *   https://open-crime-data.s3-ap-southeast-2.amazonaws.com/Crime%20Statistics/QPSActive_parkedMSCamera.csv
 * - `qld-road-safety-camera-trailer-sites.csv`: same dataset, `.../Crime%20Statistics/RSCT_sites.csv`
 * - `nsw-fixed-speed-cameras.csv`, `nsw-red-light-speed-cameras.csv`, `nsw-mobile-speed-camera-locations.csv`:
 *   data.nsw.gov.au dataset d1ee41dd-35ce-4ee6-8615-392a0074a83e (files on opendata.transport.nsw.gov.au)
 * - `act-traffic-speed-camera-locations.csv`: https://www.data.act.gov.au/resource/426s-vdu4.csv?$limit=5000
 *
 * Expected counts were taken from those files independently (a separate script), not from the reader.
 */
class StateCameraReadersTest {

    private val fetchedAt = Instant.parse("2026-12-19T04:20:00Z")

    private fun sample(name: String): ByteArray =
        requireNotNull(javaClass.getResourceAsStream("/driving/$name")) { "missing sample $name" }.readBytes()

    // QLD

    @Test
    fun qldMobileSitesBecomeUnmatchedStreetsInSuburbs() {
        val alerts = QldCameraReader.readMobileSites(sample("qld-active-mobile-speed-camera-sites.csv"), fetchedAt)
        // 3,606 sites listed, 3,068 Active; Parked sites aren't in use and are left out.
        assertEquals(3_068, alerts.size)
        val first = alerts.first()
        assertEquals("qld-mobile:127850001", first.id)
        assertEquals(AlertType.MOBILE_APPROVED_SITE, first.type)
        assertEquals(AlertShape.StreetInSuburb("Endeavour Valley Rd", listOf("Cooktown")), first.shape)
        assertEquals("Endeavour Valley Rd, Cooktown", first.label)
        assertEquals(AlertSource.QLD, first.source)
        assertEquals(Licence.CC_BY_4_0, first.licence)
        assertEquals(fetchedAt, first.fetchedAt)
        assertTrue(alerts.all { it.validity == Validity.ALWAYS })
    }

    @Test
    fun qldStreetDropsTheBracketedRoadName() {
        val alerts = QldCameraReader.readMobileSites(sample("qld-active-mobile-speed-camera-sites.csv"), fetchedAt)
        val site = alerts.first { it.label == "Alchera Dr (Captain Cook Hwy), Mossman" }
        assertEquals(AlertShape.StreetInSuburb("Alchera Dr", listOf("Mossman")), site.shape)
    }

    @Test
    fun qldSchoolSitesAreFlagged() {
        val csv = "Site Number,Site Type,Site Status,Primary Descriptor\n1,School,Active,\"Main St, Town\"\n"
        assertTrue(QldCameraReader.readMobileSites(csv.toByteArray(), fetchedAt).single().schoolZone)
    }

    @Test
    fun qldTrailerSitesDropTheirDirectionTag() {
        val alerts = QldCameraReader.readTrailerSites(sample("qld-road-safety-camera-trailer-sites.csv"), fetchedAt)
        assertEquals(54, alerts.size) // of 125 listed, 54 Active
        val virginia = alerts.first { it.id == "qld-trailer:TCO187908" }
        assertEquals(AlertType.TRAILER_SITE, virginia.type)
        assertEquals(AlertShape.StreetInSuburb("Sandgate Rd", listOf("Virginia")), virginia.shape)
        assertEquals("Sandgate Rd, Virginia [NB]", virginia.label)
    }

    // NSW

    @Test
    fun nswFixedCamerasArePointsOnePerCamera() {
        val alerts = NswCameraReader.readFixed(sample("nsw-fixed-speed-cameras.csv"), fetchedAt)
        assertEquals(125, alerts.size) // 102 sites, 125 cameras with coordinates
        assertEquals(59, alerts.count { it.schoolZone })
        val ashfield = alerts.first()
        assertEquals(AlertType.FIXED, ashfield.type)
        assertEquals(AlertShape.Point(LatLng(-33.89017676, 151.1279851)), ashfield.shape)
        assertEquals("Hume Highway, between Murrell Street and Queen Street (school zone), Ashfield", ashfield.label)
        assertTrue(ashfield.schoolZone)
        assertEquals(AlertSource.NSW, ashfield.source)
        assertEquals(Licence.CC_BY, ashfield.licence)
        assertEquals(alerts.size, alerts.map { it.id }.toSet().size)
    }

    @Test
    fun nswRedLightSpeedCamerasArePoints() {
        val alerts = NswCameraReader.readRedLightSpeed(sample("nsw-red-light-speed-cameras.csv"), fetchedAt)
        assertEquals(222, alerts.size) // 201 sites, 222 cameras
        assertEquals(14, alerts.count { it.schoolZone })
        assertTrue(alerts.all { it.type == AlertType.RED_LIGHT_SPEED })
        assertEquals(AlertShape.Point(LatLng(-32.940335, 151.712118)), alerts.first().shape)
        assertEquals(alerts.size, alerts.map { it.id }.toSet().size)
    }

    @Test
    fun nswMobileSitesAreStreetsInSuburbsOnePerStreet() {
        val alerts = NswCameraReader.readMobile(sample("nsw-mobile-speed-camera-locations.csv"), fetchedAt)
        // 1,166 rows naming 1,890 streets; 22 street-and-suburb pairs are listed twice and merged.
        assertEquals(1_868, alerts.size)
        assertEquals(
            AlertShape.StreetInSuburb("Castlereagh Highway", listOf("Aarons Pass", "Apple Tree Flat", "Cudgegong", "Ilford")),
            alerts.first().shape,
        )
        val young = alerts.takeLast(3).map { it.shape }
        assertEquals(
            listOf("Boorowa Street", "Campbell Street", "Olympic Highway").map { AlertShape.StreetInSuburb(it, listOf("Young")) },
            young,
        )
        assertTrue(alerts.all { it.type == AlertType.MOBILE_APPROVED_SITE && it.source == AlertSource.NSW })
        assertEquals(alerts.size, alerts.map { it.id }.toSet().size)
    }

    // ACT

    @Test
    fun actCamerasByTypeSkippingDecommissionedAndDuplicateRows() {
        val alerts = ActCameraReader.read(sample("act-traffic-speed-camera-locations.csv"), fetchedAt)
        // 1,286 rows; 1,258 current; 1,237 once exact duplicate rows are merged.
        assertEquals(1_237, alerts.size)
        val byType = alerts.groupingBy { it.type }.eachCount()
        assertEquals(1_209, byType[AlertType.MOBILE_APPROVED_SITE])
        assertEquals(13, byType[AlertType.RED_LIGHT_SPEED])
        assertEquals(13, byType[AlertType.FIXED])
        assertEquals(2, byType[AlertType.POINT_TO_POINT_ZONE])
        assertTrue(alerts.all { it.source == AlertSource.ACT && it.licence == Licence.CC_BY_4_0 })

        val barton = alerts.first { it.label == "BARTON HIGHWAY BETWEEN CURRAN DRIVE AND GOLD CREEK ROAD" }
        assertEquals(AlertType.FIXED, barton.type)
        assertEquals(AlertShape.Point(LatLng(-35.19213, 149.08327)), barton.shape)
    }

    @Test
    fun actRowsWithoutCoordinatesBecomeUnmatchedStreets() {
        val alerts = ActCameraReader.read(sample("act-traffic-speed-camera-locations.csv"), fetchedAt)
        val unmatched = alerts.filter { it.shape is AlertShape.StreetInSuburb }
        assertEquals(listOf(AlertShape.StreetInSuburb("Belconnen Way", emptyList())), unmatched.map { it.shape })
    }

    @Test
    fun anActLatitudeThatLostItsDecimalPointIsReadWithItPutBack() {
        val alerts = ActCameraReader.read(sample("act-traffic-speed-camera-locations.csv"), fetchedAt)
        val northcott = alerts.first { it.label == "Northcott Drive, Campbell ACT" }
        assertEquals(AlertShape.Point(LatLng(-35.292233, 149.162066)), northcott.shape)
    }

    @Test
    fun actMobileSiteSuburbComesFromTheAddress() {
        val csv = "\"camera_type\",\"camera_location_code\",\"location_code\",\"latitude\",\"longitude\",\"location_description\",\"location\",\"decommissioned_camera_date\"\n" +
            "\"MOBILE SPEED CAMERA\",\"0001C\",\"0001C\",\"\",\"\",\"Adelaide Ave, Deakin ACT 2600, Australia\",\"\",\n"
        assertEquals(
            AlertShape.StreetInSuburb("Adelaide Ave", listOf("Deakin")),
            ActCameraReader.read(csv.toByteArray(), fetchedAt).single().shape,
        )
    }

    // Format changes

    @Test
    fun aChangedHeaderFailsLoudlyInsteadOfGivingWrongAlerts() {
        val changed = "Site,Kind,State,Where\n1,Primary,Active,\"Main St, Town\"\n".toByteArray()
        assertFailsWith<CameraListFormatException> { QldCameraReader.readMobileSites(changed, fetchedAt) }
        assertFailsWith<CameraListFormatException> { NswCameraReader.readFixed(changed, fetchedAt) }
        assertFailsWith<CameraListFormatException> { NswCameraReader.readMobile(changed, fetchedAt) }
        assertFailsWith<CameraListFormatException> { ActCameraReader.read(changed, fetchedAt) }
    }
}
