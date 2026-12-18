package app.calm.maps.core.search

import java.text.Normalizer

/**
 * The one text normalisation used for the index and for queries (ADR 0006 decision 3): lower-case, accents
 * folded, `&` → `and`, apostrophes dropped, other punctuation a space, spaces collapsed.
 */
object Normalise {
    private val marks = Regex("\\p{M}+")
    private val apostrophes = Regex("['’‘`´]")
    private val punctuation = Regex("[^\\p{L}\\p{N}]+")

    fun text(s: String): String {
        val folded = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(marks, "")
        return folded
            .replace("&", " and ")
            .replace(apostrophes, "")
            .replace(punctuation, " ")
            .trim()
    }

    fun words(s: String): List<String> = text(s).split(' ').filter { it.isNotEmpty() }

    /** All letters and digits run together: `bottle-o`, `bottle o` and `Bottleo` all become `bottleo`. */
    fun compact(s: String): String = text(s).replace(" ", "")

    /**
     * A street in its normalised form, with the type (and suffix) in G-NAF's short form:
     * `SMITH STREET` → `smith st`, `St Kilda Road` → `st kilda rd`, `Smith Street North` → `smith st n`.
     */
    fun street(s: String): String = StreetTypes.split(s).normalised

    /**
     * The form two words are compared in: `mount`/`mt`, `saint`/`st` and the compass suffixes
     * (`north`/`n`…) count as the same word.
     */
    fun canonicalWord(w: String): String = sameWords[w] ?: w

    private val sameWords = mapOf(
        "mount" to "mt", "saint" to "st",
        "north" to "n", "south" to "s", "east" to "e", "west" to "w",
    )
}
