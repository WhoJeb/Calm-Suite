package app.calm.maps.core.search

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VocabularyTest {
    private val vocab = Vocabulary()
    private val taught = Instant.parse("2026-12-19T00:00:00Z")

    private fun meaning(text: String): AliasMeaning? {
        val runs = vocab.find(Normalise.words(text).ifEmpty { listOf(text) })
        return runs.singleOrNull()?.takeIf { it.start == 0 && it.end == Normalise.words(text).size }?.meaning
    }

    @Test
    fun foodMeansRestaurantsAndTakeaway() {
        // The "Food" chip of search along the route.
        assertEquals(AliasMeaning(categories = setOf("restaurant", "fast_food")), meaning("food"))
    }

    @Test
    fun everyAliasInTheSpecTableMeansWhatTheTableSays() {
        val table = mapOf(
            "servo" to AliasMeaning(categories = setOf("fuel")),
            "bottle-o" to AliasMeaning(categories = setOf("liquor")),
            "bottlo" to AliasMeaning(categories = setOf("liquor")),
            "bottleo" to AliasMeaning(categories = setOf("liquor")),
            "chemist" to AliasMeaning(categories = setOf("pharmacy")),
            "Maccas" to AliasMeaning(brands = setOf("McDonald's")),
            "Woolies" to AliasMeaning(brands = setOf("Woolworths")),
            "Coles" to AliasMeaning(brands = setOf("Coles")),
            "Hungry Jack's" to AliasMeaning(brands = setOf("Hungry Jack's", "Burger King")),
            "op shop" to AliasMeaning(categories = setOf("charity_shop")),
            "the tip" to AliasMeaning(categories = setOf("waste_transfer", "recycling")),
            "pub" to AliasMeaning(categories = setOf("pub")),
            "hotel" to AliasMeaning(categories = setOf("pub", "hotel")),
            "RSL" to AliasMeaning(categories = setOf("club")),
            "bowlo" to AliasMeaning(categories = setOf("club")),
            "leagues club" to AliasMeaning(categories = setOf("club")),
            "milk bar" to AliasMeaning(categories = setOf("convenience")),
            "deli" to AliasMeaning(categories = setOf("convenience", "deli")),
            "newsagent" to AliasMeaning(categories = setOf("newsagent")),
            "newsy" to AliasMeaning(categories = setOf("newsagent")),
            "GP" to AliasMeaning(categories = setOf("doctors")),
            "medical centre" to AliasMeaning(categories = setOf("doctors")),
            "servo with a toilet" to AliasMeaning(categories = setOf("fuel"), attributes = mapOf("toilets" to "yes")),
        )
        table.forEach { (typed, expected) -> assertEquals(expected, meaning(typed), typed) }
    }

    @Test
    fun matchingIgnoresCaseAndPunctuation() {
        val liquor = AliasMeaning(categories = setOf("liquor"))
        listOf("bottle-o", "bottleo", "bottle o", "BOTTLE-O", "Bottle O!").forEach { typed ->
            val runs = vocab.find(Normalise.words(typed))
            assertEquals(liquor, runs.single().meaning, typed)
        }
    }

    @Test
    fun theLongestRunOfWordsWins() {
        val runs = vocab.find(listOf("servo", "with", "a", "toilet", "newtown"))
        assertEquals(1, runs.size)
        assertEquals(0, runs[0].start)
        assertEquals(4, runs[0].end)
    }

    @Test
    fun wordsThatAreNotAliasesAreLeftAlone() {
        val runs = vocab.find(listOf("maccas", "newtown"))
        assertEquals(1, runs.size)
        assertEquals(0 until 1, runs[0].start until runs[0].end)
        assertTrue(vocab.find(listOf("smith", "st")).isEmpty())
    }

    @Test
    fun aUserAliasAddsANewWord() {
        val mine = Vocabulary(listOf(UserAlias("dunny", AliasTarget.CATEGORY, "toilets", taught)))
        assertEquals(AliasMeaning(categories = setOf("toilets")), mine.find(listOf("dunny")).single().meaning)
        assertTrue(vocab.find(listOf("dunny")).isEmpty())
    }

    @Test
    fun aUserAliasOverridesTheBuiltInOne() {
        val mine = Vocabulary(listOf(UserAlias("Servo", AliasTarget.BRAND, "Ampol", taught)))
        assertEquals(AliasMeaning(brands = setOf("Ampol")), mine.find(listOf("servo")).single().meaning)
    }

    @Test
    fun aUserAliasCanMeanOneParticularPlace() {
        val id = "5f0c6a52-7d0e-4c1c-9a57-1f1d1c1e2a3b"
        val mine = Vocabulary(listOf(UserAlias("the good servo", AliasTarget.PLACE, id, taught)))
        val run = mine.find(Normalise.words("the good servo")).single()
        assertEquals(AliasMeaning(placeIds = setOf(id)), run.meaning)
        assertEquals(0 until 3, run.start until run.end)
        assertFalse(run.meaning.isModifierOnly)
    }

    @Test
    fun userAliasesSaveAndLoadAsPlainData() {
        val aliases = listOf(UserAlias("dunny", AliasTarget.CATEGORY, "toilets", taught))
        assertEquals(aliases, UserAlias.fromJson(UserAlias.toJson(aliases)))
    }

    @Test
    fun plainCategoryWordsFindTheirCategory() {
        assertEquals(setOf("fuel"), meaning("petrol")?.categories)
        assertEquals(setOf("cafe"), meaning("coffee")?.categories)
        assertEquals(setOf("pharmacy"), meaning("pharmacy")?.categories)
    }

    @Test
    fun modifiersAddAttributes() {
        val runs = vocab.find(listOf("chemist", "open", "now"))
        assertEquals(2, runs.size)
        assertTrue(runs[1].meaning.openNow)
        assertEquals(mapOf("opening_hours" to "24/7"), vocab.find(Normalise.words("24/7")).single().meaning.attributes)
    }

    @Test
    fun aCategoryKnowsTheWordsThatMeanIt() {
        assertTrue("chemist" in vocab.wordsFor("pharmacy"))
        assertTrue("servo" in vocab.wordsFor("fuel"))
        assertTrue("petrol" in vocab.wordsFor("fuel"))
    }

    @Test
    fun anUnknownWordHasNoMeaning() {
        assertNull(meaning("zzzz"))
    }
}
