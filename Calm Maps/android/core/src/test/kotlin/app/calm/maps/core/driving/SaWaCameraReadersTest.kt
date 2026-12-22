package app.calm.maps.core.driving

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * South and Western Australia, against saved copies of the real published files, downloaded unchanged on
 * 2026-12-19 into `src/test/resources/driving/` (none are synthetic):
 *
 * - `sa-mobile-camera-location-codes.csv`: SA Police "Mobile Camera Location Codes", in data.sa.gov.au's
 *   "Expiation Notice System data" (Creative Commons Attribution), [SaCameraReader.MOBILE_URL].
 * - `wa-red-light-and-speed-camera-locations.html`: the WA Government page [WaCameraReader.PAGE_URL] (no open
 *   licence: personal use only).
 *
 * Expected counts were taken from the files independently (a separate Python script), not from the reader.
 */
class SaWaCameraReadersTest {

    private val fetchedAt = Instant.parse("2026-12-19T04:20:00Z")

    private fun sample(name: String): ByteArray =
        requireNotNull(javaClass.getResourceAsStream("/driving/$name")) { "missing sample $name" }.readBytes()

    // SA

    @Test
    fun saMobileSitesAreUnmatchedStreetsOnePerStreetAndSuburb() {
        val alerts = SaCameraReader.readMobileSites(sample("sa-mobile-camera-location-codes.csv"), fetchedAt)
        // 5,505 location codes; a street often has one code per direction, giving 4,095 street-and-suburb pairs.
        assertEquals(4_095, alerts.size)
        val first = alerts.first()
        assertEquals("sa-mobile:ADAM ST|HINDMARSH", first.id)
        assertEquals(AlertType.MOBILE_APPROVED_SITE, first.type)
        assertEquals(AlertShape.StreetInSuburb("Adam St", listOf("Hindmarsh")), first.shape)
        assertEquals("Adam St, Hindmarsh", first.label)
        assertEquals(AlertSource.SA, first.source)
        assertEquals(Licence.CC_BY, first.licence)
        assertEquals(alerts.size, alerts.map { it.id }.toSet().size)
    }

    // WA

    @Test
    fun waCamerasAreReadFromThePagesTables() {
        val alerts = WaCameraReader.read(sample("wa-red-light-and-speed-camera-locations.html"), fetchedAt)
        val byType = alerts.groupingBy { it.type }.eachCount()
        assertEquals(51, byType[AlertType.RED_LIGHT_SPEED])
        assertEquals(14, byType[AlertType.FIXED])
        assertEquals(2, byType[AlertType.POINT_TO_POINT_ZONE])
        assertEquals(67, alerts.size)
        assertTrue(alerts.all { it.source == AlertSource.WA && it.licence == Licence.PERSONAL_USE })
        assertEquals(alerts.size, alerts.map { it.id }.toSet().size)
    }

    @Test
    fun aWaIntersectionCameraIsOnItsFirstRoadInItsSuburb() {
        val alerts = WaCameraReader.read(sample("wa-red-light-and-speed-camera-locations.html"), fetchedAt)
        val atwell = alerts.first { it.type == AlertType.RED_LIGHT_SPEED }
        assertEquals(AlertShape.StreetInSuburb("Beeliar Drive", listOf("Atwell")), atwell.shape)
        assertEquals("Beeliar Drive and Kwinana Freeway, Atwell", atwell.label)
        // "Morley Drive&nbsp;and Alexander Drive" reads as plain text.
        assertTrue(alerts.any { it.label == "Morley Drive and Alexander Drive, Dianella" })
    }

    @Test
    fun waFixedAndAverageSpeedCameras() {
        val alerts = WaCameraReader.read(sample("wa-red-light-and-speed-camera-locations.html"), fetchedAt)
        val embleton = alerts.first { it.type == AlertType.FIXED && it.label == "Tonkin Highway, Embleton" }
        assertEquals(AlertShape.StreetInSuburb("Tonkin Highway", listOf("Embleton")), embleton.shape)
        val zone = alerts.first { it.type == AlertType.POINT_TO_POINT_ZONE }
        assertEquals(AlertShape.StreetInSuburb("Forrest Highway", emptyList()), zone.shape)
        assertEquals("Forrest Highway south bound, between Lake Clifton and Binningup", zone.label)
    }

    @Test
    fun aChangedPageOrFileFailsLoudly() {
        assertFailsWith<CameraListFormatException> { WaCameraReader.read("<html><h2>Something else</h2></html>".toByteArray(), fetchedAt) }
        assertFailsWith<CameraListFormatException> { SaCameraReader.readMobileSites("Code,Road\n1,X".toByteArray(), fetchedAt) }
    }
}
