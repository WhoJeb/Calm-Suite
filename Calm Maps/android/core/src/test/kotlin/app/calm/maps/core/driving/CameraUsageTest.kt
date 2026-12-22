package app.calm.maps.core.driving

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * SA's "Camera Offence Report" (data.sa.gov.au "Expiation Notice System data", CC BY), read for where mobile cameras
 * were used. `sa-camera-offence-report-sample.csv` is hand-made in the real file's column layout (header copied from
 * `2026-2027 Camera Offence Report.csv`), with made-up rows: quoted commas in the description and vehicle columns,
 * a doubled quote, one-digit days, a fixed camera sharing a mobile code, and a withdrawn notice.
 */
class CameraUsageTest {
    private fun sample(name: String) =
        requireNotNull(javaClass.getResourceAsStream("/driving/$name")) { "missing sample $name" }

    private fun day(s: String) = LocalDate.parse(s)

    @Test
    fun keepsOnlyTheDistinctDaysEachMobileCodeWasUsed() {
        val usage = sample("sa-camera-offence-report-sample.csv").use(SaCameraOffenceReader::readMobileUsage)
        // 186 is a fixed camera; 5120's fixed-camera row on 3 Dec is a different camera with the same number.
        assertEquals(setOf("3071", "5120"), usage.codes)
        // Two notices on 1 Jul count once; the withdrawn notice still shows the camera was there.
        assertEquals(listOf(day("2026-07-01"), day("2026-11-14")), usage.daysAt("3071"))
        assertEquals(listOf(day("2026-11-30")), usage.daysAt("5120"))
        assertEquals(day("2026-11-30"), usage.latestDay)
    }

    @Test
    fun aFileWithoutTheColumnsItNeedsIsAFormatChange() {
        val csv = "Event ID,Incident Date,Camera Category,Location Code\nEV1,1/07/2026,MOBILE CAMERA,1\n"
        assertFailsWith<CameraListFormatException> { SaCameraOffenceReader.readMobileUsage(csv.byteInputStream()) }
    }

    @Test
    fun rowsWithAnUnreadableDateAreSkipped() {
        val csv = "Incident Start Date,Camera Category,Location Code\n,MOBILE CAMERA,1\n31/13/2026,MOBILE CAMERA,1\n2/07/2026,MOBILE CAMERA,2\n"
        val usage = SaCameraOffenceReader.readMobileUsage(csv.byteInputStream())
        assertEquals(setOf("2"), usage.codes)
    }

    @Test
    fun usageFromSeveralFilesMergesAndSurvivesTheCompactCache() {
        val a = MobileCameraUsage.of(mapOf("1" to listOf(day("2025-06-30"), day("2025-06-01")), "2" to listOf(day("2025-05-05"))))
        val b = MobileCameraUsage.of(mapOf("1" to listOf(day("2025-07-01"), day("2025-06-30"))))
        val merged = MobileCameraUsage.merge(listOf(a, b))
        assertEquals(listOf(day("2025-06-01"), day("2025-06-30"), day("2025-07-01")), merged.daysAt("1"))
        assertEquals(day("2025-07-01"), merged.latestDay)

        val back = MobileCameraUsage.decode(merged.encode())
        assertEquals(merged.codes, back.codes)
        assertEquals(merged.daysAt("1"), back.daysAt("1"))
        assertEquals(merged.daysAt("2"), back.daysAt("2"))
        assertNull(MobileCameraUsage.merge(emptyList()).latestDay)
    }

    @Test
    fun aDamagedCacheFailsLoudly() {
        assertFailsWith<CameraListFormatException> { MobileCameraUsage.decode(byteArrayOf(1, 2, 3)) }
    }

    /** `sa-expiation-dataset-package.json`: data.sa.gov.au's real `package_show` answer, saved unchanged on 2026-12-19. */
    @Test
    fun theDatasetListingGivesEachYearsCameraOffenceReportNewestFirst() {
        val urls = SaCameraOffenceReader.offenceReportUrls(sample("sa-expiation-dataset-package.json").readBytes())
        assertEquals(listOf(2026, 2025, 2024, 2023, 2022), urls.map { it.first })
        assertEquals(
            "https://data.sa.gov.au/data/dataset/f8647df4-617b-439c-8de2-6aadfc84826a/resource/" +
                "62602309-d2ef-4816-b3d9-22976b3563e6/download/2026-2027-camera-offence-report.zip",
            urls.first().second,
        )
    }
}
