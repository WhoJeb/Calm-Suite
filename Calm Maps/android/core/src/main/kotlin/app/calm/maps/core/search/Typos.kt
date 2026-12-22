package app.calm.maps.core.search

/** How a query word matched a word in a candidate, with its text-score weight (ADR 0006 decision 5). */
enum class WordHit(val score: Double) { EXACT(1.0), PREFIX(0.8), TYPO(0.6) }

/**
 * Typo tolerance (ADR 0006 decision 4.4). Words of 3 letters or fewer must be exact (or a prefix, if last);
 * 4–7 letters may have 1 edit; 8 or more may have 2. Edits are insertions, deletions, substitutions and swaps
 * of neighbours (Damerau–Levenshtein, optimal string alignment).
 */
object Typos {
    /** At most this many words come back from [expand]. */
    const val MAX_EXPANSIONS = 5

    /** A misspelt last word is tried as a prefix only from this length on; shorter ones match too much. */
    private const val MIN_FUZZY_PREFIX = 5

    fun allowedEdits(word: String): Int = when {
        word.length <= 3 -> 0
        word.length <= 7 -> 1
        else -> 2
    }

    /** The edit distance between [a] and [b], or null if it is more than [max]. */
    fun distance(a: String, b: String, max: Int): Int? {
        if (kotlin.math.abs(a.length - b.length) > max) return null
        if (a == b) return 0
        val n = a.length
        val m = b.length
        var prev2 = IntArray(m + 1)
        var prev = IntArray(m + 1) { it }
        var cur = IntArray(m + 1)
        for (i in 1..n) {
            cur[0] = i
            var rowMin = cur[0]
            for (j in 1..m) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var v = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) v = minOf(v, prev2[j - 2] + 1)
                cur[j] = v
                if (v < rowMin) rowMin = v
            }
            if (rowMin > max) return null
            val t = prev2; prev2 = prev; prev = cur; cur = t
        }
        return prev[m].takeIf { it <= max }
    }

    /**
     * How query word [q] matches candidate word [c], or null if it doesn't. [isLast] is true for the last word
     * of a query that is still being typed, which may match as a prefix.
     */
    fun match(q: String, c: String, isLast: Boolean): WordHit? {
        if (q == c || Normalise.canonicalWord(q) == Normalise.canonicalWord(c)) return WordHit.EXACT
        if (isLast && c.startsWith(q)) return WordHit.PREFIX
        val budget = allowedEdits(q)
        if (budget == 0) return null
        if (distance(q, c, budget) != null) return WordHit.TYPO
        if (isLast && q.length >= MIN_FUZZY_PREFIX && fuzzyPrefixDistance(q, c, budget) != null) return WordHit.TYPO
        return null
    }

    private fun fuzzyPrefixDistance(q: String, c: String, budget: Int): Int? =
        (q.length - budget..q.length + budget)
            .filter { it in 1 until c.length }
            .mapNotNull { distance(q, c.take(it), budget) }
            .minOrNull()

    /** Every one-letter deletion of [word]: what the index's `term_del` table stores for symmetric-delete lookup. */
    fun deletions(word: String): Set<String> = word.indices.map { word.removeRange(it, it + 1) }.toSet()

    /**
     * Expands a query word against the index's word list ([wordCounts]: word → how common it is) to at most
     * [MAX_EXPANSIONS] candidates, picked by edit distance (prefixes count as 0) and then by how common.
     */
    fun expand(word: String, wordCounts: Map<String, Int>, isLast: Boolean): List<String> {
        val budget = allowedEdits(word)
        return wordCounts.mapNotNull { (candidate, count) ->
            val d = when {
                candidate == word -> 0
                isLast && candidate.startsWith(word) -> 0
                budget == 0 -> null
                else -> distance(word, candidate, budget)
                    ?: if (isLast && word.length >= MIN_FUZZY_PREFIX) fuzzyPrefixDistance(word, candidate, budget) else null
            }
            d?.let { Triple(candidate, it, count) }
        }
            .sortedWith(compareBy<Triple<String, Int, Int>> { it.second }.thenByDescending { it.third }.thenBy { it.first })
            .take(MAX_EXPANSIONS)
            .map { it.first }
    }
}
