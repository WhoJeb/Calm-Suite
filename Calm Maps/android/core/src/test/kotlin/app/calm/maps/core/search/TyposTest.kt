package app.calm.maps.core.search

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TyposTest {
    @Test
    fun countsInsertionsDeletionsSubstitutionsAndNeighbourSwapsAsOneEditEach() {
        assertEquals(0, Typos.distance("smith", "smith", 2))
        assertEquals(1, Typos.distance("smth", "smith", 2))
        assertEquals(1, Typos.distance("smiith", "smith", 2))
        assertEquals(1, Typos.distance("smyth", "smith", 2))
        assertEquals(1, Typos.distance("smtih", "smith", 2))
        assertEquals(2, Typos.distance("smtyh", "smith", 2))
    }

    @Test
    fun givesUpPastTheBound() {
        assertNull(Typos.distance("newtown", "fitzroy", 2))
        assertNull(Typos.distance("abcdef", "a", 2))
    }

    @Test
    fun shortWordsMustBeExactMidWordsMayHaveOneEditLongWordsTwo() {
        assertEquals(0, Typos.allowedEdits("st"))
        assertEquals(0, Typos.allowedEdits("pub"))
        assertEquals(1, Typos.allowedEdits("smth"))
        assertEquals(1, Typos.allowedEdits("newtown"))
        assertEquals(2, Typos.allowedEdits("marrickvile"))
    }

    @Test
    fun anExactWordMatchesExactly() {
        assertEquals(WordHit.EXACT, Typos.match("smith", "smith", isLast = false))
    }

    @Test
    fun theLastWordMatchesAsAPrefixWhileTyping() {
        assertEquals(WordHit.PREFIX, Typos.match("newt", "newtown", isLast = true))
        assertNull(Typos.match("newt", "newtown", isLast = false))
    }

    @Test
    fun aWordWithinItsTypoBudgetMatchesAsATypo() {
        assertEquals(WordHit.TYPO, Typos.match("smth", "smith", isLast = false))
        assertEquals(WordHit.TYPO, Typos.match("marrickvile", "marrickville", isLast = false))
        assertEquals(WordHit.TYPO, Typos.match("marickvile", "marrickville", isLast = false))
    }

    @Test
    fun aShortWordWithATypoDoesNotMatch() {
        assertNull(Typos.match("smt", "smith", isLast = false))
        assertNull(Typos.match("pib", "pub", isLast = false))
    }

    @Test
    fun theLastWordMayBeAMisspeltPrefix() {
        assertEquals(WordHit.TYPO, Typos.match("nwetow", "newtown", isLast = true))
    }

    @Test
    fun equivalentWordsMatchExactly() {
        assertEquals(WordHit.EXACT, Typos.match("mount", "mt", isLast = false))
        assertEquals(WordHit.EXACT, Typos.match("saint", "st", isLast = false))
    }

    @Test
    fun deletionsAreEveryOneLetterDeletion() {
        assertEquals(setOf("mith", "sith", "smth", "smih", "smit"), Typos.deletions("smith"))
    }

    @Test
    fun expandingAWordPicksUpToFiveByEditDistanceThenHowCommon() {
        val wordList = mapOf(
            "smith" to 900, "smyth" to 40, "smiths" to 30, "sith" to 1, "smithfield" to 5,
            "sm" to 2, "south" to 800,
        )
        val expanded = Typos.expand("smth", wordList, isLast = false)
        assertEquals(listOf("smith", "smyth", "sith"), expanded.take(3))
        assertTrue("south" !in expanded)
        assertTrue(expanded.size <= 5)
    }

    @Test
    fun expandingTheLastWordIncludesPrefixes() {
        val wordList = mapOf("newtown" to 50, "newton" to 10, "newstead" to 20)
        assertEquals(listOf("newtown", "newton"), Typos.expand("newt", wordList, isLast = true))
    }
}
