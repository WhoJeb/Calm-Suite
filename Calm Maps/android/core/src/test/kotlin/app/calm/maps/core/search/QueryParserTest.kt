package app.calm.maps.core.search

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QueryParserTest {
    private val parser = QueryParser()
    private fun parse(text: String) = parser.parse(text)

    // ---- Addresses -------------------------------------------------------------------------------------

    @Test
    fun slashFormGivesUnitAndHouseNumber() {
        val q = parse("3/12 smith st newtown")
        assertEquals("3", q.unit)
        assertEquals("12", q.houseNumber)
        assertEquals("st", q.streetType)
        assertEquals(listOf("smith", "newtown"), q.words)
        assertTrue(q.lastWordIsPrefix)
    }

    @Test
    fun unitWordThenNumberThenHouseNumber() {
        val q = parse("unit 3 12 Smith Street")
        assertEquals("3", q.unit)
        assertEquals("unit", q.unitType)
        assertEquals("12", q.houseNumber)
        assertEquals("st", q.streetType)
        assertEquals(listOf("smith"), q.words)
    }

    @Test
    fun otherWaysOfWritingAUnit() {
        assertEquals("3" to "unit", parse("u3 12 smith st").let { it.unit to it.unitType })
        assertEquals("3" to "apt", parse("apt 3 12 smith st").let { it.unit to it.unitType })
        assertEquals("3" to "flat", parse("flat 3, 12 smith st").let { it.unit to it.unitType })
        assertEquals("3" to "shop", parse("shop 3 12 smith st").let { it.unit to it.unitType })
        assertEquals("3" to "suite", parse("Suite 3 12 smith st").let { it.unit to it.unitType })
        assertEquals("G01", parse("G01/12 smith st").unit)
        assertEquals("12", parse("u3 12 smith st").houseNumber)
    }

    @Test
    fun levelIsKeptButLotIsAHouseNumberOfItsOwn() {
        val q = parse("level 2 12 smith st")
        assertEquals("2", q.level)
        assertEquals("12", q.houseNumber)
        assertEquals("5", parse("lot 5 smith rd").lot)
        assertNull(parse("lot 5 smith rd").houseNumber)
    }

    @Test
    fun misspeltAndUnfinishedAddressKeepsItsWordsForTheMatcher() {
        val q = parse("12 smth newt")
        assertEquals("12", q.houseNumber)
        assertEquals(listOf("smth", "newt"), q.words)
        assertTrue(q.lastWordIsPrefix)
    }

    @Test
    fun commaStateAndPostcode() {
        val q = parse("12 smith st, newtown vic 3000")
        assertEquals("12", q.houseNumber)
        assertEquals("st", q.streetType)
        assertEquals(listOf("smith", "newtown"), q.words)
        assertEquals("VIC", q.state)
        assertEquals("3000", q.postcode)
        assertFalse(q.lastWordIsPrefix)
    }

    @Test
    fun caseDoesNotMatter() {
        assertEquals(parse("12 smith st newtown").copy(raw = ""), parse("12 SMITH St NewTown").copy(raw = ""))
    }

    @Test
    fun streetTypesAreReadInEitherForm() {
        val cases = mapOf(
            "12 smith road" to "rd", "12 smith rd" to "rd", "12 smith ave" to "ave", "12 smith avenue" to "ave",
            "12 pacific hwy" to "hwy", "12 marine pde" to "pde", "12 smith cres" to "cres", "12 smith ct" to "ct",
            "12 smith pl" to "pl", "12 smith dr" to "dr", "12 smith cl" to "cl", "12 smith tce" to "tce",
            "12 smith bvd" to "bvd", "12 smith boulevard" to "bvd", "12 the esp" to "esp", "12 smith gr" to "gr",
        )
        cases.forEach { (typed, type) -> assertEquals(type, parse(typed).streetType, typed) }
    }

    @Test
    fun stAtTheStartOfANameIsSaint() {
        val q = parse("12 st kilda rd st kilda")
        assertEquals("rd", q.streetType)
        assertEquals(listOf("st", "kilda", "st", "kilda"), q.words)
        assertNull(parse("st kilda").streetType)
    }

    @Test
    fun aRareStreetTypeWithoutAHouseNumberStaysAWord() {
        val q = parse("box hill")
        assertNull(q.streetType)
        assertEquals(listOf("box", "hill"), q.words)
    }

    @Test
    fun houseNumbersWithSuffixesAndRanges() {
        assertEquals("12A", parse("12a smith st").houseNumber)
        assertEquals("12-14", parse("12-14 smith st").houseNumber)
    }

    @Test
    fun aStateNameInsideAStreetNameIsNotAState() {
        val street = parse("12 victoria st richmond")
        assertNull(street.state)
        assertEquals(listOf("victoria", "richmond"), street.words)
        assertEquals("VIC", parse("12 smith st fitzroy victoria").state)
        assertEquals("NSW", parse("12 smith st newtown new south wales").state)
        assertNull(parse("queen victoria market").state)
        assertNull(parse("vic").state)
    }

    @Test
    fun aStreetWithNoNumber() {
        val q = parse("smith st")
        assertNull(q.houseNumber)
        assertEquals("st", q.streetType)
        assertEquals(listOf("smith"), q.words)
    }

    // ---- Edge cases ------------------------------------------------------------------------------------

    @Test
    fun emptyAndBlankQueries() {
        assertTrue(parse("").isEmpty)
        assertTrue(parse("   ").isEmpty)
        assertTrue(parse(" , . ").isEmpty)
    }

    @Test
    fun numbersOnly() {
        assertEquals("12", parse("12").houseNumber)
        assertTrue(parse("12").words.isEmpty())
        val unitOnly = parse("3/12")
        assertEquals("3" to "12", unitOnly.unit to unitOnly.houseNumber)
        val postcode = parse("2042")
        assertEquals("2042", postcode.postcode)
        assertNull(postcode.houseNumber)
    }

    @Test
    fun unicodeIsFoldedOrKept() {
        assertEquals(listOf("lafayette"), parse("Café Lafayette").words)
        assertEquals(listOf("重庆"), parse("重庆").words)
    }

    @Test
    fun aTrailingSpaceMeansTheLastWordIsFinished() {
        assertFalse(parse("12 smith ").lastWordIsPrefix)
        assertTrue(parse("12 smith").lastWordIsPrefix)
    }

    @Test
    fun hyphenatedWordsAreKeptTogether() {
        assertEquals(listOf("smithjones"), parse("12 smith-jones st").words)
    }

    // ---- Vocabulary ------------------------------------------------------------------------------------

    @Test
    fun anAliasBecomesACategorySearch() {
        val q = parse("servo")
        assertEquals(setOf("fuel"), q.categories)
        assertTrue(q.words.isEmpty())
        assertTrue(q.isCategorySearch)
    }

    @Test
    fun wordsLeftAfterAnAliasStayAsFreeWords() {
        val q = parse("bottle-o fitzroy")
        assertEquals(setOf("liquor"), q.categories)
        assertEquals(listOf("fitzroy"), q.words)
        assertTrue(q.isCategorySearch)
    }

    @Test
    fun brandAliases() {
        assertEquals(setOf("McDonald's"), parse("Maccas").brands)
        assertEquals(setOf("Hungry Jack's", "Burger King"), parse("hungry jacks").brands)
        assertEquals(setOf("7-Eleven"), parse("7-eleven").brands)
        assertNull(parse("7-eleven").houseNumber)
    }

    @Test
    fun servoWithAToiletIsACategoryPlusAnAmenity() {
        val q = parse("servo with a toilet")
        assertEquals(setOf("fuel"), q.categories)
        assertEquals(mapOf("toilets" to "yes"), q.attributes)
        assertTrue(q.words.isEmpty())
    }

    @Test
    fun aModifierNarrowsACategory() {
        val toilets = parse("servo toilets")
        assertEquals(setOf("fuel"), toilets.categories)
        assertEquals(mapOf("toilets" to "yes"), toilets.attributes)
        assertEquals(setOf("toilets"), parse("toilets").categories)
        assertTrue(parse("chemist open now").openNow)
        val allDay = parse("24/7 servo")
        assertEquals(mapOf("opening_hours" to "24/7"), allDay.attributes)
        assertNull(allDay.unit)
    }

    @Test
    fun anAddressIsNotACategorySearch() {
        assertFalse(parse("12 smith st").isCategorySearch)
        assertFalse(parse("smith st").isCategorySearch)
    }

    @Test
    fun userAliasesAreUsed() {
        val mine = QueryParser(Vocabulary(listOf(UserAlias("dunny", AliasTarget.CATEGORY, "toilets", Instant.EPOCH))))
        assertEquals(setOf("toilets"), mine.parse("dunny").categories)
    }
}
