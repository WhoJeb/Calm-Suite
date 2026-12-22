package app.calm.maps.core.search

import app.calm.maps.core.geo.LatLng
import app.calm.maps.core.place.Address
import app.calm.maps.core.place.Place
import app.calm.maps.core.place.PlaceSource
import app.calm.maps.core.search.Fixtures.address
import app.calm.maps.core.search.Fixtures.fitzroyUser
import app.calm.maps.core.search.Fixtures.marloweAndFinch
import app.calm.maps.core.search.Fixtures.newtownUser
import app.calm.maps.core.search.Fixtures.offset
import app.calm.maps.core.search.Fixtures.smithStBalmain
import app.calm.maps.core.search.Fixtures.smithStFitzroy
import app.calm.maps.core.search.Fixtures.smithStMarrickville
import app.calm.maps.core.search.Fixtures.smithStNewtown
import app.calm.maps.core.search.Fixtures.smithStSummerHill
import app.calm.maps.core.search.Fixtures.smithStSurryHills
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RankingTest {
    /** Friday 18 Dec 2026, 10 am in Sydney and Melbourne. */
    private val now = Instant.parse("2026-12-17T23:00:00Z")
    private val search = Search()

    private val fiveSmithStreets = listOf(smithStBalmain, smithStSummerHill, smithStNewtown, smithStSurryHills, smithStMarrickville)

    private fun index(vararg places: Place) = places.map { Candidate(it, SearchLayer.ON_PHONE_INDEX) }

    private fun rank(text: String, candidates: List<Candidate>, from: LatLng = newtownUser, s: Search = search) =
        s.rank(s.parse(text), candidates, from, now)

    private fun place(name: String, at: LatLng, category: String? = null, brand: String? = null, locality: String = "Newtown",
                      state: String = "NSW", postcode: String = "2042", id: String = name, hours: String? = null,
                      attributes: Map<String, String> = emptyMap()) = Place(
        point = at, name = name, category = category, brand = brand, source = PlaceSource.OSM, sourceId = id,
        openingHours = hours, attributes = attributes,
        address = Address(locality = locality, state = state, postcode = postcode),
    )

    private fun List<RankedResult>.localities() = map { it.place.address.locality }

    // ---- Addresses -------------------------------------------------------------------------------------

    @Test
    fun theSameNumberAndStreetInFiveSuburbsAreAllExactAndListedClosestFirst() {
        val results = rank("12 smith st", index(*fiveSmithStreets.toTypedArray(), smithStFitzroy))
        assertEquals(listOf("Newtown", "Marrickville", "Surry Hills", "Summer Hill", "Balmain", "Fitzroy"), results.localities())
        assertTrue(results.all { it.exactAddress })
    }

    @Test
    fun aSuburbNarrowsItDown() {
        val results = rank("12 smith st newtown", index(*fiveSmithStreets.toTypedArray(), smithStFitzroy))
        assertEquals(listOf("Newtown"), results.localities())
        assertTrue(results.single().exactAddress)
    }

    @Test
    fun aMisspeltUnfinishedAddressStillFindsTheHouse() {
        val results = rank("12 smth newt", index(*fiveSmithStreets.toTypedArray()))
        assertEquals(listOf("Newtown"), results.localities())
        assertFalse(results.single().exactAddress)
    }

    @Test
    fun theStreetTypeCanBeLeftOut() {
        assertEquals(listOf("Newtown"), rank("12 smith newtown", index(*fiveSmithStreets.toTypedArray())).localities())
    }

    @Test
    fun anExactAddressBeatsACloserTypoMatch() {
        val smyth = address("12", "Smyth St", "Newtown", "NSW", "2042", offset(newtownUser, 50.0, 0.0))
        val results = rank("12 smith st newtown", index(smyth, smithStNewtown))
        assertEquals(listOf("Smith St", "Smyth St"), results.map { it.place.address.street })
    }

    @Test
    fun aTypedHouseNumberMustMatch() {
        val fourteen = address("14", "Smith St", "Newtown", "NSW", "2042", newtownUser)
        assertEquals(listOf("12"), rank("12 smith st", index(fourteen, smithStNewtown)).map { it.place.address.houseNumber })
    }

    @Test
    fun aHouseNumberInsideARangeMatches() {
        val range = address("10-14", "Smith St", "Newtown", "NSW", "2042", newtownUser)
        assertEquals(1, rank("12 smith st", index(range)).size)
        assertEquals(1, rank("14-16 smith st", index(range)).size)
    }

    @Test
    fun aRangeOnlyHoldsNumbersOnItsOwnSideOfTheStreet() {
        // G-NAF's "11-13 Smith St" is one building on the odd side: 12 is across the road.
        val odd = address("11-13", "Smith St", "Fitzroy", "VIC", "3065", fitzroyUser)
        assertEquals(0, rank("12 smith st", index(odd)).size)
        assertEquals(1, rank("13 smith st", index(odd)).size)
        // A range whose ends differ in odd and even spans both sides (a corner block): anything inside counts.
        val corner = address("11-14", "Smith St", "Fitzroy", "VIC", "3065", fitzroyUser)
        assertEquals(1, rank("12 smith st", index(corner)).size)
    }

    @Test
    fun aStreetWithAnUntypedWordInItsNameIsNotAnExactMatch() {
        // "1 collins st melbourne": Little Collins St is nearer, but 1 Collins St is what was typed.
        val little = address("1", "Little Collins St", "Melbourne", "VIC", "3000", offset(fitzroyUser, 0.0, -1500.0))
        val collins = address("1", "Collins St", "Melbourne", "VIC", "3000", offset(fitzroyUser, 0.0, -1800.0))
        val ranked = rank("1 collins st melbourne", index(little, collins), from = fitzroyUser)
        assertEquals(listOf("Collins St", "Little Collins St"), ranked.map { it.place.address.street })
        assertEquals(listOf(true, false), ranked.map { it.exactAddress })
        // Typing the extra word makes it exact again.
        assertTrue(rank("1 little collins st", index(little)).single().exactAddress)
    }

    @Test
    fun aSuburbNamedInFullBeatsALongerSuburbThatStartsTheSame() {
        // "smith st fitzroy": Smith St in Fitzroy North is nearer, but Fitzroy is the suburb typed.
        val north = address(null, "Smith St", "Fitzroy North", "VIC", "3068", offset(fitzroyUser, 600.0, 0.0))
        val fitzroy = address(null, "Smith St", "Fitzroy", "VIC", "3065", offset(fitzroyUser, 0.0, 900.0))
        assertEquals(listOf("Fitzroy", "Fitzroy North"), rank("smith st fitzroy", index(north, fitzroy), from = fitzroyUser).localities())
        // With no suburb typed, the nearer one comes first.
        assertEquals(listOf("Fitzroy North", "Fitzroy"), rank("smith st", index(north, fitzroy), from = fitzroyUser).localities())
    }

    @Test
    fun aNumberSuffixMustMatchWhenTypedAndIsInexactWhenNot() {
        val twelveA = address("12A", "Smith St", "Newtown", "NSW", "2042", newtownUser)
        assertFalse(rank("12 smith st", index(twelveA)).single().exactAddress)
        assertTrue(rank("12a smith st", index(twelveA)).single().exactAddress)
        assertTrue(rank("12a smith st", index(smithStNewtown)).isEmpty())
    }

    @Test
    fun aTypedStreetTypeStateOrPostcodeMustMatch() {
        val road = address("12", "Smith Rd", "Newtown", "NSW", "2042", newtownUser)
        assertEquals(listOf("Smith Rd"), rank("12 smith rd", index(road, smithStNewtown)).map { it.place.address.street })
        assertEquals(listOf("Fitzroy"), rank("12 smith st vic", index(*fiveSmithStreets.toTypedArray(), smithStFitzroy)).localities())
        assertEquals(listOf("Fitzroy"), rank("smith st 3065", index(*fiveSmithStreets.toTypedArray(), smithStFitzroy)).localities())
    }

    @Test
    fun aUnitFindsTheUnitFirstThenTheBuildingLabelledWithTheUnit() {
        val unit3 = smithStNewtown.copy(sourceId = "u3", address = smithStNewtown.address.copy(unit = "3"))
        val unit5 = smithStNewtown.copy(sourceId = "u5", address = smithStNewtown.address.copy(unit = "5"))
        val results = rank("3/12 smith st newtown", index(smithStNewtown, unit5, unit3))
        assertEquals(2, results.size)
        assertTrue(results[0].exactAddress)
        assertEquals("u3", results[0].place.sourceId)
        assertFalse(results[1].exactAddress)
        assertEquals("3", results[1].place.address.unit)
    }

    @Test
    fun stKildaRoadInStKilda() {
        val stKildaRd = address("12", "St Kilda Rd", "St Kilda", "VIC", "3182", fitzroyUser)
        val smith = address("12", "Smith St", "St Kilda", "VIC", "3182", fitzroyUser)
        assertEquals(listOf("St Kilda Rd"), rank("12 st kilda rd st kilda", index(smith, stKildaRd), fitzroyUser).map { it.place.address.street })
        assertEquals(listOf("St Kilda Rd"), rank("12 saint kilda road", index(smith, stKildaRd), fitzroyUser).map { it.place.address.street })
    }

    @Test
    fun aStreetWithNoNumber() {
        val streets = fiveSmithStreets.map { it.copy(address = it.address.copy(houseNumber = null), sourceId = it.address.locality) }
        val results = rank("smith st", index(*streets.toTypedArray()))
        assertEquals(5, results.size)
        assertEquals("Newtown", results.first().place.address.locality)
        assertTrue(results.none { it.exactAddress })
    }

    // ---- Own places ------------------------------------------------------------------------------------

    @Test
    fun aLabelledPinComesFirstEvenWhenFarAway() {
        val mums = smithStBalmain.copy(label = "Mum's", source = PlaceSource.USER, sourceId = null)
        val candidates = index(*fiveSmithStreets.toTypedArray()) + Candidate(mums, SearchLayer.OWN_PLACES)
        val results = rank("12 smith st", candidates)
        assertEquals("Mum's", results.first().place.label)
        assertEquals(ResultGroup.YOUR_PLACES, results.first().group)
        assertEquals(5, results.size)
    }

    @Test
    fun aLabelIsSearchable() {
        val mums = smithStBalmain.copy(label = "Mum's", source = PlaceSource.USER, sourceId = null)
        assertEquals("Mum's", rank("mums", listOf(Candidate(mums, SearchLayer.OWN_PLACES))).single().place.label)
    }

    @Test
    fun anAddressFixIsTheTopExactResult() {
        val fix = smithStNewtown.copy(correctedByUser = true, point = smithStNewtown.point.copy(lat = smithStNewtown.point.lat + 0.0005))
        val results = rank("12 smith st newtown", index(smithStNewtown) + Candidate(fix, SearchLayer.OWN_PLACES))
        assertEquals(listOf(fix), results.map { it.place })
        assertTrue(results.single().exactAddress)
    }

    // ---- Distance bands and text score -----------------------------------------------------------------

    @Test
    fun withinABandABetterTextMatchBeatsBeingAFewMetresCloser() {
        val exact = place("Marlowe & Finch", offset(newtownUser, 0.0, -1130.0), "cafe")
        val prefix = place("Marlowebrook Cafe", offset(newtownUser, 0.0, -1100.0), "cafe")
        assertEquals(listOf("Marlowe & Finch", "Marlowebrook Cafe"), rank("marlowe", index(prefix, exact)).map { it.place.name })
    }

    @Test
    fun aCloserBandBeatsABetterTextMatch() {
        val exact = place("Marlowe & Finch", offset(newtownUser, 0.0, -1130.0), "cafe")
        val prefix = place("Marlowebrook Cafe", offset(newtownUser, 0.0, -300.0), "cafe")
        assertEquals(listOf("Marlowebrook Cafe", "Marlowe & Finch"), rank("marlowe", index(exact, prefix)).map { it.place.name })
    }

    @Test
    fun aNameHitScoresAboveASuburbHit() {
        val pub = place("Newtown Hotel", offset(newtownUser, 0.0, 300.0), "pub")
        val street = address("1", "King St", "Newtown", "NSW", "2042", offset(newtownUser, 0.0, 200.0))
        val results = rank("newtown", index(street, pub))
        assertEquals("Newtown Hotel", results.first().place.name)
        assertTrue(results[0].textScore > results[1].textScore)
    }

    @Test
    fun stopWordsAreOptional() {
        assertEquals(1, rank("marlowe and finch in newtown", index(marloweAndFinch)).size)
    }

    @Test
    fun everyRequiredWordMustMatchSomething() {
        assertTrue(rank("marlowe zebra", index(marloweAndFinch)).isEmpty())
    }

    // ---- Australian vocabulary -------------------------------------------------------------------------

    private val servoWithToilet = place("Ampol Foodary Newtown", offset(newtownUser, 800.0, 0.0), "fuel", attributes = mapOf("toilets" to "yes"))
    private val servoNoToilet = place("United Petroleum", offset(newtownUser, 300.0, 0.0), "fuel", id = "u")
    private val bottlo = place("Dan Murphy's", offset(newtownUser, 0.0, 500.0), "liquor")
    private val maccas = place("McDonald's Newtown", offset(newtownUser, 100.0, 0.0), "fast_food")
    private val burgerKing = place("Burger King", offset(newtownUser, 0.0, 900.0), "fast_food", brand = "Burger King")
    private val chemistWarehouse = place("Chemist Warehouse", offset(newtownUser, 0.0, 700.0), category = null)
    private val pharmacy = place("Priceline Pharmacy", offset(newtownUser, 0.0, 600.0), "pharmacy")
    private val fitzroyBottlo = place("BWS Fitzroy", fitzroyUser, "liquor", locality = "Fitzroy", state = "VIC", postcode = "3065")
    private val everything = index(servoWithToilet, servoNoToilet, bottlo, maccas, burgerKing, chemistWarehouse, pharmacy, fitzroyBottlo, marloweAndFinch, smithStNewtown)

    @Test
    fun servoFindsPetrolStationsClosestFirst() {
        assertEquals(listOf("United Petroleum", "Ampol Foodary Newtown"), rank("servo", everything).map { it.place.name })
    }

    @Test
    fun servoNearMeIsJustServo() {
        val servos = listOf("United Petroleum", "Ampol Foodary Newtown")
        assertEquals(servos, rank("servo near me", everything).map { it.place.name })
        assertEquals(servos, rank("nearest servo nearby", everything).map { it.place.name })
    }

    @Test
    fun servoWithAToiletOnlyFindsServosWithToilets() {
        assertEquals(listOf("Ampol Foodary Newtown"), rank("servo with a toilet", everything).map { it.place.name })
    }

    @Test
    fun maccasFindsMcDonaldsByNameEvenWithoutABrandTag() {
        assertEquals(listOf("McDonald's Newtown"), rank("maccas", everything).map { it.place.name })
    }

    @Test
    fun hungryJacksAlsoFindsBurgerKing() {
        assertEquals(listOf("Burger King"), rank("hungry jack's", everything).map { it.place.name })
    }

    @Test
    fun chemistFindsPharmaciesAndPlacesNamedChemist() {
        // Same band; the name hit (weight 1.0) beats the category hit (0.6).
        assertEquals(listOf("Chemist Warehouse", "Priceline Pharmacy"), rank("chemist", everything).map { it.place.name })
    }

    @Test
    fun aSuburbAfterAnAliasNarrowsIt() {
        assertEquals(listOf("BWS Fitzroy"), rank("bottle-o fitzroy", everything).map { it.place.name })
        assertEquals(listOf("Dan Murphy's", "BWS Fitzroy"), rank("bottlo", everything).map { it.place.name })
    }

    @Test
    fun openNowNeedsKnownHoursThatAreOpen() {
        val open = pharmacy.copy(openingHours = "Mo-Su 08:00-21:00")
        val closed = chemistWarehouse.copy(category = "pharmacy", openingHours = "Mo-Su 18:00-21:00")
        assertEquals(listOf("Priceline Pharmacy"), rank("chemist open now", index(open, closed, pharmacy.copy(sourceId = "x", name = "Unknown Chemist", openingHours = null))).map { it.place.name })
    }

    @Test
    fun aPrefixOfACategoryWordFindsTheCategoryWhileTyping() {
        assertEquals(listOf("Chemist Warehouse", "Priceline Pharmacy"), rank("chem", everything).map { it.place.name })
    }

    @Test
    fun accentsDontMatter() {
        val cafe = place("Café Lafayette", offset(newtownUser, 0.0, 100.0), "restaurant")
        assertEquals(1, rank("cafe lafayette", index(cafe)).size)
        assertEquals(1, rank("Café Lafayette", index(cafe)).size)
    }

    @Test
    fun aNameFindsTheNearestStoresClosestFirst() {
        val alexandria = place("Bunnings Alexandria", offset(newtownUser, 0.0, 3000.0), "hardware", brand = "Bunnings", locality = "Alexandria")
        val ashfield = place("Bunnings Ashfield", offset(newtownUser, 0.0, -6000.0), "hardware", brand = "Bunnings", locality = "Ashfield")
        val results = rank("bunnings", index(ashfield, alexandria, marloweAndFinch))
        assertEquals(listOf("Bunnings Alexandria", "Bunnings Ashfield"), results.map { it.place.name })
    }

    @Test
    fun aPlainCategoryWordFindsThatCategory() {
        assertEquals(listOf("United Petroleum", "Ampol Foodary Newtown"), rank("petrol", everything).map { it.place.name })
    }

    @Test
    fun namesInOtherScriptsAreFound() {
        val jiefangbei = place("解放碑", LatLng(29.557, 106.577), "restaurant", locality = "重庆", state = "Chongqing", postcode = "400010")
        assertEquals(1, rank("解放碑", index(jiefangbei), from = LatLng(29.56, 106.58)).size)
    }

    @Test
    fun aUserAliasFindsWhatTheUserTaughtIt() {
        val dunny = place("Public toilets", offset(newtownUser, 0.0, 100.0), "toilets")
        val taught = Search(listOf(UserAlias("dunny", AliasTarget.CATEGORY, "toilets", now)))
        assertEquals(1, rank("dunny", index(dunny), s = taught).size)
    }

    @Test
    fun aWordTaughtForOnePlaceFindsOnlyThatPlace() {
        val good = place("Ampol Foodary Newtown", offset(newtownUser, 0.0, 900.0), "fuel", brand = "Ampol")
            .copy(id = java.util.UUID.fromString("5f0c6a52-7d0e-4c1c-9a57-1f1d1c1e2a3b"))
        val other = place("United Petroleum", offset(newtownUser, 0.0, 200.0), "fuel")
        val taught = Search(listOf(UserAlias("the good servo", AliasTarget.PLACE, good.id.toString(), now)))
        assertEquals(listOf("Ampol Foodary Newtown"), rank("the good servo", index(good, other), s = taught).map { it.place.name })
    }

    // ---- Closest house, empty queries, groups ----------------------------------------------------------

    @Test
    fun theClosestHouseRowRanksBelowExactMatches() {
        val typed = address("12", "Smith St", "Newtown", "NSW", "2042", newtownUser, sourceId = null)
        val listed = address("10", "Smith St", "Newtown", "NSW", "2042", newtownUser)
        val candidates = index(smithStMarrickville) + Candidate(typed, SearchLayer.ON_PHONE_INDEX, nearestListed = listed)
        val results = rank("12 smith st", candidates)
        assertEquals(listOf("Marrickville", "Newtown"), results.localities())
        assertTrue(results[1].inexact)
    }

    @Test
    fun anEmptyQueryFindsNothing() {
        assertTrue(rank("", everything).isEmpty())
        assertTrue(rank("   ", everything).isEmpty())
    }

    @Test
    fun rowsAreGroupedAndGroupsAreOrderedByTheirBestRow() {
        val mums = smithStBalmain.copy(label = "Mum's", source = PlaceSource.USER, sourceId = null)
        val results = rank("12 smith st", index(*fiveSmithStreets.toTypedArray(), marloweAndFinch) + Candidate(mums, SearchLayer.OWN_PLACES))
        val groups = Search.group(results)
        assertEquals(listOf(ResultGroup.YOUR_PLACES, ResultGroup.ADDRESSES, ResultGroup.PLACES), groups.map { it.first })
        assertEquals(listOf("Marlowe & Finch"), groups[2].second.map { it.place.name })
    }
}
