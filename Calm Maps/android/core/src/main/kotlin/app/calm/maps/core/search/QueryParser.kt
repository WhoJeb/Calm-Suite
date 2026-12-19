package app.calm.maps.core.search

import app.calm.maps.core.geo.AuState
import java.text.Normalizer

/**
 * A typed query, understood (ADR 0006 decision 4). Only the address parts that can't be confused are taken out;
 * everything else stays in [words] (normalised), which the matcher tries against a candidate's name, street and
 * locality together. [aliases] are the alias runs that name places (categories or brands); modifiers are folded
 * into [attributes] and [openNow].
 */
data class ParsedQuery(
    val raw: String,
    val unit: String? = null,
    val unitType: String? = null,
    val level: String? = null,
    val houseNumber: String? = null,
    val lot: String? = null,
    val streetType: String? = null,
    val state: String? = null,
    val postcode: String? = null,
    val words: List<String> = emptyList(),
    val lastWordIsPrefix: Boolean = false,
    val aliases: List<AliasRun> = emptyList(),
    val attributes: Map<String, String> = emptyMap(),
    val openNow: Boolean = false,
) {
    val categories: Set<String> get() = aliases.flatMapTo(mutableSetOf()) { it.meaning.categories }
    val brands: Set<String> get() = aliases.flatMapTo(mutableSetOf()) { it.meaning.brands }

    val hasAddressParts: Boolean
        get() = houseNumber != null || unit != null || lot != null || streetType != null

    val isEmpty: Boolean
        get() = words.isEmpty() && aliases.isEmpty() && !hasAddressParts && state == null && postcode == null &&
            attributes.isEmpty() && !openNow && level == null

    /**
     * The query names a category or brand and no address: search for those places near the search point.
     * Leftover words (a suburb, part of a name) still have to match.
     */
    val isCategorySearch: Boolean
        get() = (categories.isNotEmpty() || brands.isNotEmpty()) && !hasAddressParts

    /** Words that don't have to match anything (`the`, `in`, `near`, the `me` of "servo near me"…). */
    fun isOptional(word: String): Boolean = word in STOP_WORDS

    companion object {
        /** Results are already near the search point, so "near me", "nearby" and "nearest" ask for nothing more. */
        val STOP_WORDS = setOf(
            "the", "in", "near", "at", "of", "on", "by", "around", "and",
            "me", "here", "nearby", "nearest", "closest",
        )
    }
}

/** Turns typed text into a [ParsedQuery]: aliases first, then address parts, the rest as free words. */
class QueryParser(private val vocabulary: Vocabulary = Vocabulary()) {

    private val unitWords = mapOf(
        "unit" to "unit", "apt" to "apt", "apartment" to "apt", "flat" to "flat", "shop" to "shop",
        "suite" to "suite", "villa" to "villa", "townhouse" to "townhouse",
    )
    private val levelWords = setOf("level", "lvl", "floor")
    private val unitValue = Regex("^[a-z]?\\d+[a-z]?$")
    private val shortUnit = Regex("^u(\\d+[a-z]?)$")
    private val slashForm = Regex("^([a-z]?\\d+[a-z]?)/(\\d+[a-z]?(?:-\\d+[a-z]?)?)$")
    private val number = Regex("^\\d+[a-z]?(?:-\\d+[a-z]?)?$")
    private val postcodeForm = Regex("^\\d{4}$")

    /** `vic` → `VIC`, and `new south wales` (as words) → `NSW`: the short code an address's `state` holds. */
    private val stateAbbreviations = AuState.entries.associate { it.code.lowercase() to it.code }
    private val stateNames = AuState.entries.associate { it.fullName.lowercase().split(' ') to it.code }

    fun parse(text: String): ParsedQuery {
        val tokens = tokenize(text)
        if (tokens.isEmpty()) return ParsedQuery(raw = text)

        val aliasRuns = findAliases(tokens)
        val aliasTokens = aliasRuns.flatMapTo(mutableSetOf()) { it.tokenRange }

        // The tail: a postcode, then a state, as long as something comes before them.
        var end = tokens.size
        var postcode: String? = null
        if (end - 1 !in aliasTokens && postcodeForm.matches(tokens[end - 1]) && (end > 1 || tokens.size == 1)) {
            postcode = tokens[end - 1]
            end--
        }
        var state: String? = null
        val looksLikeAddress = tokens.any { number.matches(it) || slashForm.matches(it) } ||
            tokens.drop(1).any { StreetTypes.isCommon(it) }
        if (end > 1 && end - 1 !in aliasTokens) {
            val abbreviation = stateAbbreviations[tokens[end - 1]]
            if (abbreviation != null) {
                state = abbreviation
                end--
            } else if (looksLikeAddress) {
                for ((words, code) in stateNames) {
                    val start = end - words.size
                    if (start >= 1 && tokens.subList(start, end) == words && (start until end).none { it in aliasTokens }) {
                        state = code
                        end = start
                        break
                    }
                }
            }
        }

        var unit: String? = null
        var unitType: String? = null
        var level: String? = null
        var houseNumber: String? = null
        var lot: String? = null
        var streetType: String? = null
        val words = mutableListOf<String>()
        var prevWasName = false
        var lastTokenIsWord = false

        var i = 0
        while (i < end) {
            val tok = tokens[i]
            val next = tokens.getOrNull(i + 1)?.takeIf { i + 1 < end && i + 1 !in aliasTokens }
            lastTokenIsWord = false
            when {
                i in aliasTokens -> {
                    prevWasName = true
                }
                unit == null && tok in unitWords && next != null && unitValue.matches(next) -> {
                    unit = next.uppercase(); unitType = unitWords.getValue(tok); i++; prevWasName = false
                }
                unit == null && shortUnit.matches(tok) -> {
                    unit = shortUnit.find(tok)!!.groupValues[1].uppercase(); unitType = "unit"; prevWasName = false
                }
                level == null && tok in levelWords && next != null && unitValue.matches(next) -> {
                    level = next.uppercase(); i++; prevWasName = false
                }
                lot == null && tok == "lot" && next != null && number.matches(next) -> {
                    lot = next.uppercase(); i++; prevWasName = false
                }
                houseNumber == null && slashForm.matches(tok) -> {
                    val m = slashForm.find(tok)!!
                    if (unit == null) unit = m.groupValues[1].uppercase()
                    houseNumber = m.groupValues[2].uppercase()
                    prevWasName = false
                }
                houseNumber == null && number.matches(tok) -> {
                    houseNumber = tok.uppercase(); prevWasName = false
                }
                streetType == null && prevWasName && StreetTypes.short(tok) != null &&
                    (StreetTypes.isCommon(tok) || houseNumber != null) -> {
                    streetType = StreetTypes.short(tok); prevWasName = false
                }
                else -> {
                    words += freeWords(tok)
                    prevWasName = true
                    lastTokenIsWord = true
                }
            }
            i++
        }

        val endsOpen = text.isNotEmpty() && (text.last().isLetterOrDigit() || text.last() == '-')
        val resolved = resolve(aliasRuns.map { it.run })
        return ParsedQuery(
            raw = text,
            unit = unit, unitType = unitType, level = level, houseNumber = houseNumber, lot = lot,
            streetType = streetType, state = state, postcode = postcode,
            words = words,
            lastWordIsPrefix = endsOpen && end == tokens.size && lastTokenIsWord && words.isNotEmpty(),
            aliases = resolved.filter { !it.meaning.isModifierOnly },
            attributes = resolved.fold(emptyMap()) { acc, run -> acc + run.meaning.attributes },
            openNow = resolved.any { it.meaning.openNow },
        )
    }

    /** Lower-case, accents folded, apostrophes dropped; `/` and `-` kept inside tokens for units and ranges. */
    private fun tokenize(text: String): List<String> {
        val folded = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace("&", " and ")
            .replace(Regex("['’‘`´]"), "")
            .replace(Regex("[^\\p{L}\\p{N}/\\-]+"), " ")
        return folded.split(' ').map { it.trim('/', '-') }.filter { it.isNotEmpty() }
    }

    /** A token as free words: a hyphenated or slashed token is kept as one word (`smith-jones` → `smithjones`). */
    private fun freeWords(tok: String): List<String> =
        if (tok.contains('-') || tok.contains('/')) listOf(Normalise.compact(tok)).filter { it.isNotEmpty() }
        else Normalise.words(tok)

    private class TokenRun(val tokenRange: IntRange, val run: AliasRun)

    /** Aliases are found on normalised words, but only runs that cover whole tokens count. */
    private fun findAliases(tokens: List<String>): List<TokenRun> {
        val words = mutableListOf<String>()
        val tokenOf = mutableListOf<Int>()
        tokens.forEachIndexed { t, tok -> Normalise.words(tok).forEach { words += it; tokenOf += t } }
        return vocabulary.find(words).mapNotNull { run ->
            val first = tokenOf[run.start]
            val last = tokenOf[run.end - 1]
            val startsToken = run.start == 0 || tokenOf[run.start - 1] != first
            val endsToken = run.end == words.size || tokenOf[run.end] != last
            if (startsToken && endsToken) TokenRun(first..last, run) else null
        }
    }

    /** Words like `toilets` mean a category alone, but a modifier when another alias already names places. */
    private fun resolve(runs: List<AliasRun>): List<AliasRun> {
        val namesPlaces = runs.any { it.meaning.asModifier == null && !it.meaning.isModifierOnly }
        return runs.map { run ->
            val modifier = run.meaning.asModifier
            if (namesPlaces && modifier != null) run.copy(meaning = modifier) else run
        }
    }
}
