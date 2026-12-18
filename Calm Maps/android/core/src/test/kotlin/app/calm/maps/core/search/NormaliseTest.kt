package app.calm.maps.core.search

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NormaliseTest {
    @Test
    fun lowerCasesFoldsAccentsAndCollapsesSpaces() {
        assertEquals("cafe de la paix", Normalise.text("  Café  DE la Paix "))
    }

    @Test
    fun ampersandBecomesAndAndApostrophesAreDropped() {
        assertEquals("marlowe and finch", Normalise.text("Marlowe & Finch"))
        assertEquals("hungry jacks", Normalise.text("Hungry Jack's"))
        assertEquals("mcdonalds", Normalise.text("McDonald’s"))
    }

    @Test
    fun otherPunctuationBecomesASpace() {
        assertEquals("bottle o", Normalise.text("Bottle-O"))
        assertEquals("smith st newtown", Normalise.text("smith st, newtown."))
    }

    @Test
    fun compactRunsLettersAndDigitsTogether() {
        assertEquals("bottleo", Normalise.compact("bottle-o"))
        assertEquals("bottleo", Normalise.compact("Bottle O"))
        assertEquals("bottleo", Normalise.compact("BOTTLEO"))
    }

    @Test
    fun keepsLettersFromOtherScripts() {
        assertEquals("重庆 解放碑", Normalise.text("重庆 · 解放碑"))
        assertEquals("", Normalise.text("  !!  "))
    }

    @Test
    fun mountAndSaintAndCompassWordsShareACanonicalForm() {
        assertEquals(Normalise.canonicalWord("mt"), Normalise.canonicalWord("mount"))
        assertEquals(Normalise.canonicalWord("st"), Normalise.canonicalWord("saint"))
        assertEquals(Normalise.canonicalWord("n"), Normalise.canonicalWord("north"))
    }
}

class StreetTypesTest {
    @Test
    fun everySpellingOfATypeGivesGnafsShortForm() {
        val cases = mapOf(
            "street" to "st", "st" to "st", "road" to "rd", "rd" to "rd", "avenue" to "ave", "av" to "ave",
            "highway" to "hwy", "parade" to "pde", "crescent" to "cres", "cr" to "cres", "court" to "ct",
            "drive" to "dr", "place" to "pl", "terrace" to "tce", "close" to "cl", "boulevard" to "bvd",
            "blvd" to "bvd", "lane" to "la", "ln" to "la", "esplanade" to "esp", "circuit" to "cct",
            "grove" to "gr", "STREET" to "st", "Bvd" to "bvd",
        )
        cases.forEach { (typed, short) -> assertEquals(short, StreetTypes.short(typed), typed) }
    }

    @Test
    fun shortFormsExpandToFullNamesAndDisplayForms() {
        assertEquals("street", StreetTypes.fullName("st"))
        assertEquals("esplanade", StreetTypes.fullName("esp"))
        assertEquals("St", StreetTypes.display("street"))
        assertEquals("Hwy", StreetTypes.display("highway"))
    }

    @Test
    fun ordinaryWordsAreNotTypes() {
        assertNull(StreetTypes.short("smith"))
        assertNull(StreetTypes.short("newtown"))
    }

    @Test
    fun onlyRareTypesNeedAHouseNumberToBeReadAsAType() {
        assertTrue(StreetTypes.isCommon("st"))
        assertTrue(StreetTypes.isCommon("road"))
        assertFalse(StreetTypes.isCommon("hill"))
        assertFalse(StreetTypes.isCommon("green"))
    }

    @Test
    fun splitsAStreetIntoNameTypeAndSuffix() {
        assertEquals(StreetParts(listOf("smith"), "st", null), StreetTypes.split("Smith Street"))
        assertEquals(StreetParts(listOf("st", "kilda"), "rd", null), StreetTypes.split("St Kilda Rd"))
        assertEquals(StreetParts(listOf("smith"), "st", "n"), StreetTypes.split("Smith St North"))
        assertEquals(StreetParts(listOf("the"), "esp", null), StreetTypes.split("The Esplanade"))
        assertEquals(StreetParts(listOf("broadway"), null, null), StreetTypes.split("Broadway"))
    }

    @Test
    fun normalisedStreetUsesShortForms() {
        assertEquals("smith st", Normalise.street("SMITH STREET"))
        assertEquals("st kilda rd", Normalise.street("St Kilda Road"))
    }
}
