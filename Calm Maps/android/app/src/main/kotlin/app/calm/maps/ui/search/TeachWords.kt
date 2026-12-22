package app.calm.maps.ui.search

import app.calm.maps.core.place.Categories
import app.calm.maps.core.place.Place
import app.calm.maps.core.search.AliasTarget
import app.calm.maps.core.search.Normalise
import app.calm.maps.core.search.ResultLineFormatter
import app.calm.maps.core.search.UserAlias
import java.time.Instant
import app.calm.maps.core.search.ParsedQuery
import app.calm.maps.core.search.Search
import app.calm.maps.data.search.SearchOutcome

/**
 * Teaching search a new word (ADR 0006 decision 4.6, spec "Australian words"): when a search finds nothing useful,
 * the list offers "Didn't find it? Tell me what you meant", and the typed words become a user alias for a kind of
 * place or one particular place. These are the rules; the search sheet draws them.
 */
object TeachWords {
    /** The vocabulary matches runs of at most this many words, so a longer term could never be found again. */
    const val MAX_WORDS = 5

    /**
     * The words to offer teaching for, or null: the box held a plain query (not a link, coordinates or an address),
     * it has a word worth teaching, and nothing it found is a place (addresses alone aren't what a word means).
     */
    fun offer(outcome: SearchOutcome, search: Search): String? {
        if (!outcome.isQuery || outcome.needsSignal) return null
        if (outcome.results.any { it.place.isNamedPlace }) return null
        val term = clean(outcome.text) ?: return null
        val query = search.parse(term)
        if (query.hasAddressParts || query.postcode != null) return null
        return term
    }

    /** The user picked a kind of place: [term] now means [category] (a Calm category key). */
    fun category(term: String, category: String, now: Instant): UserAlias =
        UserAlias(clean(term) ?: term.trim(), AliasTarget.CATEGORY, category, now)

    /**
     * The user searched again and picked [place]: [term] now means that place. The place must be stored first (it
     * needs its id, and a stored place a word stands for is never pruned).
     */
    fun place(term: String, place: Place, now: Instant): UserAlias {
        val id = requireNotNull(place.id) { "Store the place before teaching a word for it" }
        return UserAlias(clean(term) ?: term.trim(), AliasTarget.PLACE, id.toString(), now)
    }

    /** [alias] under a new word, meaning the same; null when [newTerm] can't be a word to teach. */
    fun rename(alias: UserAlias, newTerm: String): UserAlias? = clean(newTerm)?.let { alias.copy(term = it) }

    /** Line 2 of a row in "Your words": what the word stands for. [places] are stored places by id. */
    fun meaning(alias: UserAlias, places: Map<String, Place>): String = when (alias.targetKind) {
        AliasTarget.CATEGORY -> "Kind of place \u00B7 " + (Categories.displayName(alias.target) ?: alias.target)
        AliasTarget.BRAND -> "Brand \u00B7 " + alias.target
        AliasTarget.PLACE -> "Place \u00B7 " + (places[alias.target]?.let { it.label ?: it.name ?: ResultLineFormatter.streetLine(it.address) ?: it.address.locality } ?: "no longer saved")
    }

    /** [text] tidied as a term to teach (spaces collapsed), or null when it can't be one. */
    fun clean(text: String): String? {
        val term = text.trim().replace(Regex("\\s+"), " ")
        val words = Normalise.words(term)
        if (words.isEmpty() || words.size > MAX_WORDS) return null
        if (words.all { it in ParsedQuery.STOP_WORDS }) return null
        if (words.none { w -> w.any(Char::isLetter) }) return null
        return term
    }
}
