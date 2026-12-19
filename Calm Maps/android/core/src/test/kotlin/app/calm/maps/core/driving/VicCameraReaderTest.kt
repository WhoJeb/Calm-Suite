package app.calm.maps.core.driving

import app.calm.maps.core.geo.LatLng
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Victoria, the home state, against saved copies of the real published files, downloaded unchanged on
 * 2026-12-19 into `src/test/resources/driving/` (none are synthetic):
 *
 * - `vic-fixed-road-safety-cameras.json`: the fixed cameras behind "Find a road safety camera"
 *   (https://www.vic.gov.au/find-road-safety-camera), which data.vic.gov.au's "Road Safety Camera Network - Fixed
 *   Camera Locations" (CC BY 4.0) links to. The response of [VicCameraReader.FIXED_QUERY] POSTed to
 *   [VicCameraReader.FIXED_URL].
 * - `vic-approved-mobile-camera-locations.html`: https://www.vic.gov.au/approved-mobile-camera-locations, the page
 *   that links the month's spreadsheet.
 * - `vic-mobile-camera-locations-december-2026.xlsx`: that month's spreadsheet, data.vic.gov.au "Road Safety Camera
 *   Network - Mobile Camera Locations" (CC BY 4.0).
 *
 * Expected counts were taken from the files independently (a separate Python script), not from the reader.
 */
class VicCameraReaderTest {

    private val fetchedAt = Instant.parse("2026-12-19T04:20:00Z")

    private fun sample(name: String): ByteArray =
        requireNotNull(javaClass.getResourceAsStream("/driving/$name")) { "missing sample $name" }.readBytes()

    @Test
    fun fixedCamerasArePointsTypedBySite() {
        val alerts = VicCameraReader.readFixed(sample("vic-fixed-road-safety-cameras.json"), fetchedAt)
        // 351 cameras: 278 at intersections, 39 on freeways, 14 on highways, 20 point-to-point.
        assertEquals(351, alerts.size)
        val byType = alerts.groupingBy { it.type }.eachCount()
        assertEquals(278, byType[AlertType.RED_LIGHT_SPEED])
        assertEquals(53, byType[AlertType.FIXED])
        assertEquals(20, byType[AlertType.POINT_TO_POINT_ZONE])

        val fitzroy = alerts.first { it.id == "vic-fixed:A00" }
        assertEquals(AlertType.RED_LIGHT_SPEED, fitzroy.type)
        assertEquals(AlertShape.Point(LatLng(-37.793722, 144.985021)), fitzroy.shape)
        assertEquals("Alexandra Parade, at the intersection of Alexandra Parade and Smith Street, Fitzroy North", fitzroy.label)
        assertEquals(AlertSource.VIC, fitzroy.source)
        assertEquals(Licence.CC_BY_4_0, fitzroy.licence)
        assertEquals(fetchedAt, fitzroy.fetchedAt)
        assertEquals(Validity.ALWAYS, fitzroy.validity)

        val epping = alerts.first { it.id == "vic-fixed:H18N" }
        assertEquals(AlertType.POINT_TO_POINT_ZONE, epping.type)
        assertEquals(AlertShape.Point(LatLng(-37.6343967, 144.993308)), epping.shape)
    }

    @Test
    fun fixedCamerasNotYetOrNoLongerInUseAreLeftOut() {
        val json = """{"hits":{"hits":[
            {"_source":{"camera_id":"X1","site_type":"Freeway","status":"pre-commissioned","latitude":"-37.8","longitude":"145.0","offence_location":"A"}},
            {"_source":{"camera_id":"X2","site_type":"Freeway","status":"","latitude":"-37.8","longitude":"145.0","offence_location":"B"}},
            {"_source":{"camera_id":"X3","site_type":"Freeway","status":"decommissioned","latitude":"-37.8","longitude":"145.0","offence_location":"C"}}
        ]}}"""
        assertEquals(listOf("vic-fixed:X2"), VicCameraReader.readFixed(json.toByteArray(), fetchedAt).map { it.id })
    }

    @Test
    fun theMonthsMobileListIsFoundOnItsPage() {
        assertEquals(
            "https://www.vic.gov.au/sites/default/files/2026-12/Mobile-Camera-Locations-December-2026.xlsx",
            VicCameraReader.findMobileListUrl(sample("vic-approved-mobile-camera-locations.html")),
        )
        assertNull(VicCameraReader.findMobileListUrl("<html>no list this month</html>".toByteArray()))
    }

    @Test
    fun mobileSitesAreUnmatchedStreetsInSuburbs() {
        val alerts = VicCameraReader.readMobileSites(sample("vic-mobile-camera-locations-december-2026.xlsx"), fetchedAt)
        // 2,094 rows under the header; the last 6 are the reason-code legend (no suburb), leaving 2,088 sites.
        assertEquals(2_088, alerts.size)
        val first = alerts.first()
        assertEquals(AlertType.MOBILE_APPROVED_SITE, first.type)
        assertEquals(AlertShape.StreetInSuburb("Adam Street", listOf("Golden Square")), first.shape)
        assertEquals("Adam Street, Golden Square", first.label)
        assertEquals(AlertSource.VIC, first.source)
        assertEquals(Licence.CC_BY_4_0, first.licence)
        assertTrue(alerts.all { it.shape is AlertShape.StreetInSuburb })
        assertEquals(alerts.size, alerts.map { it.id }.toSet().size)
    }

    @Test
    fun aChangedFileFailsLoudly() {
        val notJson = "<html>maintenance</html>".toByteArray()
        assertFailsWith<CameraListFormatException> { VicCameraReader.readFixed(notJson, fetchedAt) }
        assertFailsWith<CameraListFormatException> { VicCameraReader.readFixed("""{"hits":{"hits":[{"_source":{"id":"1"}}]}}""".toByteArray(), fetchedAt) }
        assertFailsWith<CameraListFormatException> { VicCameraReader.readMobileSites(notJson, fetchedAt) }
    }
}
