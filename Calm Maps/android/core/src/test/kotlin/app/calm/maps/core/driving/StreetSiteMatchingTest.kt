package app.calm.maps.core.driving

import app.calm.maps.core.geo.LatLng
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Matching street-in-suburb camera sites to the streets a city download holds (ADR 0008 point 3). Site rows are real,
 * from the saved lists in `src/test/resources/driving/`; the street lines are small and drawn by hand.
 */
class StreetSiteMatchingTest {

    @Test
    fun streetNamesCompareTheWaySearchDoes() {
        assertEquals(SiteNames.street("Smith Street"), SiteNames.street("SMITH ST"))
        assertEquals(SiteNames.street("Nepean Highway"), SiteNames.street("Nepean Hwy"))
        assertEquals(SiteNames.street("Nepean Highway"), SiteNames.street("Nepean Hwy (Service Rd)"))
        assertEquals(SiteNames.street("Mount Alexander Road"), SiteNames.street("Mt Alexander Rd"))
        assertEquals(SiteNames.street("Gisborne-Melton Road"), SiteNames.street("Gisborne - Melton Road"))
        assertEquals(SiteNames.street("Colac-Ballarat Road"), SiteNames.street("Colac-Ballarat  Road"))
        assertEquals("smith st", SiteNames.street("Smith Street"))
        assertEquals(false, SiteNames.street("Smith Street") == SiteNames.street("Smith Road"))
    }

    private val fetchedAt = Instant.parse("2026-12-19T00:00:00Z")

    private fun sample(name: String): ByteArray =
        requireNotNull(javaClass.getResourceAsStream("/driving/$name")) { "missing sample $name" }.readBytes()

    private val vic by lazy { VicCameraReader.readMobileSites(sample("vic-mobile-camera-locations-december-2026.xlsx"), fetchedAt) }
    private val sa by lazy { SaCameraReader.readMobileSites(sample("sa-mobile-camera-location-codes.csv"), fetchedAt) }

    private fun site(list: List<Alert>, label: String) = list.single { it.label.equals(label, ignoreCase = true) }

    /** Streets by literal keys, as a city download's index would hold them. */
    private class FakeStreets(private val lines: Map<Pair<String, String>, List<List<LatLng>>>) : StreetLineLookup {
        override fun hasSuburb(suburbKey: String) = lines.keys.any { it.second == suburbKey }
        override fun lines(streetKey: String, suburbKey: String) = lines[streetKey to suburbKey].orEmpty()
    }

    // Albert Street, East Melbourne: its two carriageways either side of the median, west to east.
    private val albertNorth = listOf(LatLng(-37.80905, 144.97440), LatLng(-37.80880, 144.98120))
    private val albertSouth = listOf(LatLng(-37.80925, 144.97445), LatLng(-37.80900, 144.98125))
    private val eastMelbourne = FakeStreets(mapOf(("albert st" to "east melbourne") to listOf(albertNorth, albertSouth)))

    @Test
    fun aSiteOnADownloadedStreetBecomesShadedStretchesOfThatRoad() {
        val albert = site(vic, "Albert Street, East Melbourne")
        val result = matchStreetSites(listOf(albert), eastMelbourne)
        assertEquals(emptyList(), result.unmatched)
        assertEquals(listOf("${albert.id}#1", "${albert.id}#2"), result.matched.map { it.id })
        assertEquals(listOf(AlertShape.RoadSection(albertNorth), AlertShape.RoadSection(albertSouth)), result.matched.map { it.shape })
        // The camera card's lines come from the site: name, suburb, source and list date.
        assertTrue(result.matched.all { it.label == "Albert Street, East Melbourne" && it.source == AlertSource.VIC && it.fetchedAt == fetchedAt })
        assertTrue(result.matched.all { it.type == AlertType.MOBILE_APPROVED_SITE })
        assertEquals(1, result.shownCount)
    }

    @Test
    fun suburbAndStreetSpellingsMeetInTheMiddle() {
        // "Nepean Highway, MOUNT ELIZA" in the list; OpenStreetMap says "Nepean Highway" in "Mount Eliza".
        val stretch = listOf(LatLng(-38.1890, 145.0870), LatLng(-38.1990, 145.0800))
        val streets = FakeStreets(mapOf(("nepean hwy" to "mt eliza") to listOf(stretch)))
        val result = matchStreetSites(listOf(site(vic, "Nepean Highway, Mount Eliza")), streets)
        assertEquals(listOf(AlertShape.RoadSection(stretch)), result.matched.map { it.shape })
    }

    @Test
    fun aSiteStaysOffTheMapWithTheReason() {
        val notDownloaded = site(vic, "Adam Street, Golden Square")
        val noSuchStreet = site(vic, "Wellington Parade South, East Melbourne")
        val noSuburb = Alert(
            id = "act-mobile:x", type = AlertType.MOBILE_APPROVED_SITE,
            shape = AlertShape.StreetInSuburb("Tuggeranong Parkway", emptyList()),
            validity = Validity.ALWAYS, source = AlertSource.ACT, licence = Licence.CC_BY_4_0, fetchedAt = fetchedAt,
        )
        val result = matchStreetSites(listOf(notDownloaded, noSuchStreet, noSuburb), eastMelbourne)
        assertEquals(emptyList(), result.matched)
        assertEquals(
            listOf(
                UnmatchedSite(notDownloaded, UnmatchedReason.SUBURB_NOT_DOWNLOADED),
                UnmatchedSite(noSuchStreet, UnmatchedReason.NO_SUCH_STREET),
                UnmatchedSite(noSuburb, UnmatchedReason.NO_SUBURB_GIVEN),
            ),
            result.unmatched,
        )
        assertEquals(1, result.needDownloadCount)
        assertEquals(2, result.notFoundCount)
    }

    @Test
    fun aSiteNamingTwoSuburbsIsFoundInEither() {
        // SA code 11000: "FREDERICK RD, GRANGE/SEATON", a road between the two suburbs.
        val frederick = sa.single { it.id == "sa-mobile:FREDERICK RD|GRANGE/SEATON" }
        val inSeaton = listOf(LatLng(-34.9050, 138.4980), LatLng(-34.8950, 138.4985))
        val result = matchStreetSites(listOf(frederick), FakeStreets(mapOf(("frederick rd" to "seaton") to listOf(inSeaton))))
        assertEquals(listOf(AlertShape.RoadSection(inSeaton)), result.matched.map { it.shape })

        // A country stretch named from turn-off to town isn't a suburb at all.
        val stretch = sa.single { it.id == "sa-mobile:PORT WAKEFIELD RD|TWO WELLS T/OFF-DUBLIN" }
        assertEquals(UnmatchedReason.SUBURB_NOT_DOWNLOADED, matchStreetSites(listOf(stretch), eastMelbourne).unmatched.single().reason)
    }

    @Test
    fun aWholeListCountsWhatIsShownAndWhatWaits() {
        val result = matchStreetSites(vic, eastMelbourne)
        val inEastMelbourne = vic.count { (it.shape as AlertShape.StreetInSuburb).suburbs == listOf("East Melbourne") }
        assertEquals(1, result.shownCount)
        assertEquals(inEastMelbourne - 1, result.notFoundCount)
        assertEquals(vic.size - inEastMelbourne, result.needDownloadCount)
    }

    @Test
    fun otherAlertsAreLeftAlone() {
        val fixed = Alert(
            id = "vic-fixed:1", type = AlertType.FIXED, shape = AlertShape.Point(LatLng(-37.8, 144.9)),
            validity = Validity.ALWAYS, source = AlertSource.VIC, licence = Licence.CC_BY_4_0, fetchedAt = fetchedAt,
        )
        assertEquals(SiteMatches.NONE, matchStreetSites(listOf(fixed), eastMelbourne))
    }
}
