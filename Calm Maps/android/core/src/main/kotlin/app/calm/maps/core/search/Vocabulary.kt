package app.calm.maps.core.search

import app.calm.maps.core.place.Categories
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.time.Instant

/**
 * What an alias stands for: one or more Calm categories, brands (display form, `McDonald's`), particular stored
 * places (their ids, for a word the user taught: "the good servo"), attributes a
 * place must have (`toilets=yes`), or "open now". [asModifier] is the meaning used instead when the query
 * already names a category: `toilets` alone finds public toilets, `servo toilets` finds servos with toilets.
 */
data class AliasMeaning(
    val categories: Set<String> = emptySet(),
    val brands: Set<String> = emptySet(),
    val placeIds: Set<String> = emptySet(),
    val attributes: Map<String, String> = emptyMap(),
    val openNow: Boolean = false,
    val asModifier: AliasMeaning? = null,
) {
    /** True when the meaning only narrows other results (`open now`, `with a toilet`) rather than naming places. */
    val isModifierOnly: Boolean get() = categories.isEmpty() && brands.isEmpty() && placeIds.isEmpty()
}

/** One alias found in a query: words `start until end` mean [meaning]. */
data class AliasRun(val start: Int, val end: Int, val words: List<String>, val meaning: AliasMeaning)

/** What a taught word stands for: a kind of place, a brand, or one particular stored place (its id). */
enum class AliasTarget { CATEGORY, BRAND, PLACE }

/** An alias the user taught ("Didn't find it? Tell me what you meant"), kept as plain data (ADR 0006 decision 4.6). */
data class UserAlias(val term: String, val targetKind: AliasTarget, val target: String, val createdAt: Instant) {
    val meaning: AliasMeaning
        get() = when (targetKind) {
            AliasTarget.CATEGORY -> AliasMeaning(categories = setOf(target))
            AliasTarget.BRAND -> AliasMeaning(brands = setOf(target))
            AliasTarget.PLACE -> AliasMeaning(placeIds = setOf(target))
        }

    companion object {
        @Serializable
        private data class Stored(val term: String, val targetKind: String, val target: String, val createdAt: String)

        private val serializer = ListSerializer(Stored.serializer())

        fun toJson(aliases: List<UserAlias>): String = Json.encodeToString(
            serializer,
            aliases.map { Stored(it.term, it.targetKind.name, it.target, it.createdAt.toString()) },
        )

        fun fromJson(json: String): List<UserAlias> = Json.decodeFromString(serializer, json).map {
            UserAlias(it.term, AliasTarget.valueOf(it.targetKind), it.target, Instant.parse(it.createdAt))
        }
    }
}

/**
 * The Australian vocabulary: the built-in aliases plus the user's own, which override a built-in one with the
 * same words. Matching ignores case and punctuation (`bottle-o` = `bottleo` = `bottle o`).
 */
class Vocabulary(userAliases: List<UserAlias> = emptyList()) {
    private val table: Map<String, AliasMeaning> =
        BuiltInAliases.table + userAliases.associate { Normalise.compact(it.term) to it.meaning }

    private val maxWords = 5

    /** Finds the aliases in [words] (already normalised), longest run first, left to right, never overlapping. */
    fun find(words: List<String>): List<AliasRun> {
        val runs = mutableListOf<AliasRun>()
        var i = 0
        while (i < words.size) {
            val run = (minOf(maxWords, words.size - i) downTo 1).firstNotNullOfOrNull { len ->
                val slice = words.subList(i, i + len)
                table[slice.joinToString("")]?.let { AliasRun(i, i + len, slice.toList(), it) }
            }
            if (run != null) {
                runs += run
                i = run.end
            } else {
                i++
            }
        }
        return runs
    }

    private val wordsByCategory: Map<String, Set<String>> by lazy {
        val out = mutableMapOf<String, MutableSet<String>>()
        BuiltInAliases.terms.forEach { (term, meaning) ->
            meaning.categories.forEach { out.getOrPut(it) { mutableSetOf() } += Normalise.words(term) }
        }
        out
    }

    /** Every word that searches for [category] (`pharmacy` → `pharmacy`, `chemist`…), so prefixes find it too. */
    fun wordsFor(category: String): Set<String> = wordsByCategory[category].orEmpty()
}

/** The built-in aliases (ADR 0006 decision 4.6). Bump [VERSION] whenever a word is added or changed. */
object BuiltInAliases {
    const val VERSION = 2

    private fun cat(vararg keys: String) = AliasMeaning(categories = keys.toSet())
    private fun brand(vararg names: String) = AliasMeaning(brands = names.toSet())

    private val toiletsModifier = AliasMeaning(attributes = mapOf("toilets" to "yes"))

    /** The spec's table of Australian words, plus a few that would otherwise be misread. */
    private val australian: List<Pair<String, AliasMeaning>> = listOf(
        "servo" to cat("fuel"),
        "bottle-o" to cat("liquor"), "bottlo" to cat("liquor"),
        "chemist" to cat("pharmacy"),
        "maccas" to brand("McDonald's"),
        "woolies" to brand("Woolworths"),
        "coles" to brand("Coles"),
        "hungry jack's" to brand("Hungry Jack's", "Burger King"),
        "op shop" to cat("charity_shop"),
        "the tip" to cat("waste_transfer", "recycling"), "tip" to cat("waste_transfer", "recycling"),
        "pub" to cat("pub"),
        "hotel" to cat("pub", "hotel"),
        "rsl" to cat("club"), "bowlo" to cat("club"), "leagues club" to cat("club"), "bowls club" to cat("club"),
        "milk bar" to cat("convenience"),
        "deli" to cat("convenience", "deli"),
        "newsagent" to cat("newsagent"), "newsagency" to cat("newsagent"), "newsy" to cat("newsagent"),
        "gp" to cat("doctors"), "medical centre" to cat("doctors"),
        // A meal on the road: sit-down or takeaway (the "Food" chip of search along the route).
        "food" to cat("restaurant", "fast_food"),
        "servo with a toilet" to AliasMeaning(categories = setOf("fuel"), attributes = mapOf("toilets" to "yes")),
        // "7" would otherwise be read as a house number.
        "7-eleven" to brand("7-Eleven"), "seven eleven" to brand("7-Eleven"),
    )

    /** Words that narrow a category search (ADR 0006 decision 4.5). */
    private val modifiers: List<Pair<String, AliasMeaning>> = listOf(
        "with a toilet" to toiletsModifier, "with toilet" to toiletsModifier, "with toilets" to toiletsModifier,
        "toilets" to AliasMeaning(categories = setOf("toilets"), asModifier = toiletsModifier),
        "toilet" to AliasMeaning(categories = setOf("toilets"), asModifier = toiletsModifier),
        "open now" to AliasMeaning(openNow = true),
        "24 hour" to AliasMeaning(attributes = mapOf("opening_hours" to "24/7")),
        "24 hours" to AliasMeaning(attributes = mapOf("opening_hours" to "24/7")),
        "24/7" to AliasMeaning(attributes = mapOf("opening_hours" to "24/7")),
        "ev charging" to AliasMeaning(
            categories = setOf("charging_station"),
            asModifier = AliasMeaning(attributes = mapOf("ev_charging" to "yes")),
        ),
    )

    private val categoryWords: List<Pair<String, AliasMeaning>> =
        Categories.all.flatMap { c -> c.words.map { it to cat(c.key) } }

    /** Every built-in term with its meaning; later entries override earlier ones with the same words. */
    val terms: List<Pair<String, AliasMeaning>> = categoryWords + australian + modifiers

    val table: Map<String, AliasMeaning> = terms.associate { (term, meaning) -> Normalise.compact(term) to meaning }
}
