package app.calm.maps.data.index

import app.calm.maps.data.index.gnaf.GnafAddressesBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Finding the newest G-NAF zip in data.gov.au's catalogue answer (shaped like the real one, 2026-12-19). */
class GnafReleaseTest {
    private val catalogue = """
        {"success": true, "result": {"license_title": "Creative Commons Attribution 4.0 International", "resources": [
          {"name": "NOV 2026 - Geoscape G-NAF - GDA94", "format": "ZIP",
           "url": "https://data.gov.au/data/dataset/19432f89-dc3a-4ef3-b943-5326ef1dbecc/resource/x/download/g-naf_nov26_allstates_gda94_psv_121.zip"},
          {"name": "AUG 2026 - Geoscape G-NAF - GDA2020", "format": "ZIP", "url": "https://example.invalid/g-naf_aug26_allstates_gda2020_psv_120.zip"},
          {"name": "NOV 2026 - Geoscape G-NAF - GDA2020", "format": "ZIP",
           "url": "https://data.gov.au/data/dataset/19432f89-dc3a-4ef3-b943-5326ef1dbecc/resource/f489b44e-2ed5-4937-81e2-7d6808f9ac80/download/g-naf_nov26_allstates_gda2020_psv_121.zip"},
          {"name": "G-NAF Release Report November 2026", "format": "PDF", "url": "https://example.invalid/report.pdf"}
        ]}}
    """.trimIndent()

    @Test
    fun theNewestGda2020ZipIsChosen() {
        assertEquals(GnafAddressesBuilder.FALLBACK, GnafAddressesBuilder.releaseFrom(catalogue))
    }

    @Test
    fun anAnswerWithoutAZipGivesNothing() {
        assertNull(GnafAddressesBuilder.releaseFrom("""{"result": {"resources": []}}"""))
        assertNull(GnafAddressesBuilder.releaseFrom("not json"))
    }
}
