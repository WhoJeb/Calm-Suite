package app.calm.maps.core.speech

import app.calm.maps.core.guidance.Speech

/**
 * Lines made ready for a voice (ADR 0010 decisions 3 and 8). Turn prompts already spell out distances and street names
 * (`Speech`); this catches the rest (stop names, camera lines, anything typed), whichever engine speaks.
 */
object SpeechText {

    /** "300 m" → "300 metres", "km/h" → "kilometres an hour", "Brighton Rd" → "Brighton Road", "2nd" → "second"… */
    fun normalise(line: String): String {
        var s = line.filterNot { it.isSurrogate() }
        s = s.replace("&", " and ")
        s = KMH_AFTER_NUMBER.replace(s) { "${it.groupValues[1]} kilometres an hour" }
        s = KMH.replace(s, "kilometres an hour")
        s = KM.replace(s) { unit(it.groupValues[1], "kilometre") }
        s = METRES.replace(s) { unit(it.groupValues[1], "metre") }
        s = PERCENT.replace(s) { "${it.groupValues[1]} percent" }
        s = ORDINAL.replace(s) { m -> ORDINALS[m.groupValues[1].toInt()] ?: m.value }
        s = SPACES.replace(s, " ").trim()
        return roadWords(s)
    }

    /**
     * [line] cut where a voice would pause, so the first part can play while the rest is made: after commas, colons and
     * semicolons, and between sentences. A one-word piece mid-sentence ("Next,") stays with the next; a one-word end
     * ("60.") with the one before. Decimals ("1.5") are never cut.
     */
    fun clauses(line: String): List<String> {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return emptyList()
        return SENTENCE_BREAK.split(trimmed).flatMap { sentence ->
            val pieces = CLAUSE_BREAK.split(sentence).filter { it.isNotBlank() }.toMutableList()
            var i = 0
            while (i < pieces.size - 1) {
                if (words(pieces[i]) < 2) {
                    pieces[i] = pieces[i] + " " + pieces.removeAt(i + 1)
                } else {
                    i++
                }
            }
            if (pieces.size > 1 && words(pieces.last()) < 2) {
                val last = pieces.removeAt(pieces.lastIndex)
                pieces[pieces.lastIndex] = pieces.last() + " " + last
            }
            pieces
        }
    }

    private fun words(piece: String) = piece.trim().split(SPACES).count { it.isNotEmpty() }

    private fun unit(number: String, word: String) = if (number == "1") "1 $word" else "$number ${word}s"

    /**
     * Road types after a name ("King St" → "King Street") and Saint/Mount before one ("St Kilda" → "Saint Kilda"). A
     * road type is spelled out only after a capitalised word or a number, and only where the name ends there (not
     * before another capitalised word, so "La Trobe" and "Dr Smith" stay as they are).
     */
    private fun roadWords(s: String): String {
        val tokens = s.split(' ').map(::Token)
        return tokens.mapIndexed { i, t ->
            val prev = tokens.getOrNull(i - 1)
            val next = tokens.getOrNull(i + 1)
            val prevIsName = prev != null && prev.trail.isEmpty() && prev.startsLikeName
            val nextIsName = next != null && t.trail.isEmpty() && next.startsLikeName && next.bare !in COMPASS_WORDS
            when {
                t.bare in LEADING && nextIsName && !prevIsName -> LEADING.getValue(t.bare) + t.trail
                t.bare in Speech.STREET_TYPES && prevIsName && !nextIsName -> Speech.STREET_TYPES.getValue(t.bare) + t.dot + t.trail
                else -> t.raw
            }
        }.joinToString(" ")
    }

    /** A word with what follows it split off: "Rd.," is bare "Rd", dot ".", trail ",". */
    private class Token(val raw: String) {
        private val core = raw.trimEnd(',', ';', ':', '!', '?')
        val trail = raw.substring(core.length)
        val dot = if (core.endsWith(".")) "." else ""
        val bare = core.removeSuffix(".")
        val startsLikeName = bare.firstOrNull()?.let { it.isUpperCase() || it.isDigit() } == true && dot.isEmpty()
    }

    private val KMH_AFTER_NUMBER = Regex("""(\d)\s*km/h\b""")
    private val KMH = Regex("""\bkm/h\b""")
    private val KM = Regex("""\b(\d+(?:\.\d+)?)\s*km\b""")
    private val METRES = Regex("""\b(\d+(?:\.\d+)?)\s*m\b""")
    private val PERCENT = Regex("""\b(\d+(?:\.\d+)?)\s*%""")
    private val ORDINAL = Regex("""\b(\d{1,2})(?:st|nd|rd|th)\b""")
    private val SPACES = Regex("""\s+""")
    private val SENTENCE_BREAK = Regex("""(?<=[.!?])\s+""")
    private val CLAUSE_BREAK = Regex("""(?<=[,;:])\s+""")

    private val LEADING = mapOf("St" to "Saint", "Mt" to "Mount")
    private val COMPASS_WORDS = setOf("North", "South", "East", "West", "N", "S", "E", "W")

    private val ORDINALS = listOf(
        "zeroth", "first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth",
        "eleventh", "twelfth", "thirteenth", "fourteenth", "fifteenth", "sixteenth", "seventeenth", "eighteenth",
        "nineteenth", "twentieth",
    ).withIndex().associate { it.index to it.value }.filterKeys { it >= 1 }
}
