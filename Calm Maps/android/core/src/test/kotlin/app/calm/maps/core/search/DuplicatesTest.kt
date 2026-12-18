package app.calm.maps.core.search

import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.search.Fixtures.marloweAndFinch
import app.calm.maps.core.search.Fixtures.offset
import app.calm.maps.core.search.Fixtures.smithStNewtown
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DuplicatesTest {
    private fun own(p: Place) = Candidate(p, SearchLayer.OWN_PLACES)
    private fun index(p: Place) = Candidate(p, SearchLayer.ON_PHONE_INDEX)
    private fun online(p: Place) = Candidate(p, SearchLayer.ONLINE)

    @Test
    fun theSameRecordInTwoLayersIsOneRowAndTheOwnPlaceKeepsItsLabel() {
        val saved = smithStNewtown.copy(label = "Mum's", lists = setOf("favourites"))
        val merged = Duplicates.merge(listOf(index(smithStNewtown), own(saved), online(smithStNewtown)))
        assertEquals(1, merged.size)
        assertEquals(SearchLayer.OWN_PLACES, merged.single().layer)
        assertEquals("Mum's", merged.single().place.label)
    }

    @Test
    fun theIndexBeatsOnline() {
        val merged = Duplicates.merge(listOf(online(marloweAndFinch), index(marloweAndFinch)))
        assertEquals(SearchLayer.ON_PHONE_INDEX, merged.single().layer)
    }

    @Test
    fun anAddressFixReplacesTheAddressItCorrects() {
        val fix = smithStNewtown.copy(
            lat = smithStNewtown.lat + 0.0003, correctedByUser = true, source = PlaceSource.GNAF, sourceId = smithStNewtown.sourceId,
        )
        val merged = Duplicates.merge(listOf(index(smithStNewtown), own(fix)))
        assertEquals(listOf(fix), merged.map { it.place })
    }

    @Test
    fun anAddressFixAlsoReplacesTheSameAddressFromAnotherSource() {
        val fix = smithStNewtown.copy(correctedByUser = true, lat = smithStNewtown.lat + 0.001)
        val fromOsm = smithStNewtown.copy(source = PlaceSource.OSM, sourceId = "node/77")
        assertEquals(listOf(fix), Duplicates.merge(listOf(online(fromOsm), own(fix))).map { it.place })
    }

    @Test
    fun theSameAddressFromSeveralSourcesKeepsTheBestSource() {
        val osm = smithStNewtown.copy(source = PlaceSource.OSM, sourceId = "node/5")
        val stadia = smithStNewtown.copy(source = PlaceSource.STADIA, sourceId = "openaddresses:1")
        val merged = Duplicates.merge(listOf(online(stadia), online(osm), index(smithStNewtown)))
        assertEquals(PlaceSource.GNAF, merged.single().place.source)
    }

    @Test
    fun theSameNumberAndStreetWithinThirtyMetresIsOneAddress() {
        val near = offset(smithStNewtown.point, 20.0, 0.0)
        val osm = smithStNewtown.copy(
            lat = near.lat, lon = near.lon, source = PlaceSource.OSM, sourceId = "way/9",
            address = smithStNewtown.address.copy(postcode = null, street = "Smith Street"),
        )
        assertEquals(1, Duplicates.merge(listOf(index(smithStNewtown), online(osm))).size)
        val far = offset(smithStNewtown.point, 60.0, 0.0)
        assertEquals(2, Duplicates.merge(listOf(index(smithStNewtown), online(osm.copy(lat = far.lat, lon = far.lon)))).size)
    }

    @Test
    fun theSameStreetNumberInAnotherSuburbIsNotADuplicate() {
        assertEquals(2, Duplicates.merge(listOf(index(smithStNewtown), index(Fixtures.smithStMarrickville))).size)
    }

    @Test
    fun placesMergeWhenNamesAgreeWithinSeventyFiveMetresInTheSameGroup() {
        val near = offset(marloweAndFinch.point, 0.0, 40.0)
        val overture = marloweAndFinch.copy(
            lat = near.lat, lon = near.lon, name = "Marlowe and Finch Cafe", source = PlaceSource.OVERTURE,
            sourceId = "08f2a", openingHours = null, phone = "02 9000 0000", website = "https://marlowe.example",
            category = "restaurant",
        )
        val merged = Duplicates.merge(listOf(index(overture), index(marloweAndFinch))).single().place
        assertEquals("Marlowe & Finch", merged.name)
        assertEquals(marloweAndFinch.lat, merged.lat)
        assertEquals("Mo-Su 07:00-15:00", merged.openingHours)
        assertEquals("02 9000 0000", merged.phone)
        assertEquals("cafe", merged.category)
        assertEquals(PlaceSource.OSM, merged.source)
        assertEquals("node/1001", merged.sourceId)
    }

    @Test
    fun placesSharingABrandMerge() {
        val near = offset(marloweAndFinch.point, 30.0, 0.0)
        val a = marloweAndFinch.copy(name = "McDonald's", brand = "McDonald's", category = "fast_food", sourceId = "node/1")
        val b = a.copy(name = "Maccas King St", source = PlaceSource.OVERTURE, sourceId = "x", lat = near.lat, lon = near.lon)
        assertEquals(1, Duplicates.merge(listOf(index(a), index(b))).size)
    }

    @Test
    fun placesTooFarApartOrInDifferentGroupsStaySeparate() {
        val far = offset(marloweAndFinch.point, 100.0, 0.0)
        val twin = marloweAndFinch.copy(source = PlaceSource.OVERTURE, sourceId = "y", lat = far.lat, lon = far.lon)
        assertEquals(2, Duplicates.merge(listOf(index(marloweAndFinch), index(twin))).size)
        val chemist = marloweAndFinch.copy(source = PlaceSource.OVERTURE, sourceId = "z", category = "pharmacy")
        assertEquals(2, Duplicates.merge(listOf(index(marloweAndFinch), index(chemist))).size)
    }

    @Test
    fun anOwnPlaceWinsOverTheIndexPlaceItDuplicatesAndBorrowsMissingDetails() {
        val saved = marloweAndFinch.copy(source = PlaceSource.USER, sourceId = null, openingHours = null, note = "Miso cookie", lists = setOf("fav"))
        val merged = Duplicates.merge(listOf(index(marloweAndFinch), own(saved))).single()
        assertEquals(SearchLayer.OWN_PLACES, merged.layer)
        assertEquals("Miso cookie", merged.place.note)
        assertEquals("Mo-Su 07:00-15:00", merged.place.openingHours)
    }

    @Test
    fun anAddressAndAPlaceAtItAreNotDuplicates() {
        assertEquals(2, Duplicates.merge(listOf(index(smithStNewtown), index(marloweAndFinch))).size)
        assertNull(smithStNewtown.name)
    }
}
