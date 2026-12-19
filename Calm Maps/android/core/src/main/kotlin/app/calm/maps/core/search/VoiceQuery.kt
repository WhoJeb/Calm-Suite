package app.calm.maps.core.search

/**
 * What was heard, turned into what would have been typed (voice search). The result goes into the search box and
 * runs through [QueryParser] like typed text.
 */
object VoiceQuery {
    private val sentencePunctuation = Regex("[.,!?;:\"]")

    /** Sounds people make while thinking; never part of a place. */
    private val fillers = setOf("um", "umm", "uh", "uhh", "er", "erm", "ah", "hmm", "mm")

    /** Said before the place ("take me to", "find me a"); longest first, removed from the front until none is left. */
    private val leadIns: List<List<String>> = listOf(
        "ok", "okay", "hey", "please",
        "search for", "search", "find me", "find", "look for", "look up", "show me", "where is", "wheres",
        "take me to", "navigate to", "directions to", "drive to", "go to", "get me to", "how do i get to",
        "i want", "i need", "im looking for", "a", "an", "some",
    ).map { it.split(' ') }.sortedByDescending { it.size }

    /** Said after the place. */
    private val tailWords = setOf("please", "thanks")

    /**
     * Cleans [heard]. [isKnown] says whether a word (in [Normalise.compact] form) is a place or word the app knows,
     * so a name the recogniser split in two ("chad stone") can be joined back.
     */
    fun clean(heard: String, isKnown: (String) -> Boolean = { false }): String {
        var words = heard.lowercase().replace("'", "").replace("’", "")
            .replace(sentencePunctuation, " ").split(' ').filter { it.isNotBlank() && it !in fillers }
        words = dropLeadIns(words)
        while (words.isNotEmpty() && words.last() in tailWords) words = words.dropLast(1)
        if (looksLikeAddress(words)) words = abbreviateStreetType(spokenNumbers(words))
        return joinSplitNames(words, isKnown).joinToString(" ")
    }

    /**
     * A name the recogniser doesn't know comes out as words it does ("Chadstone" → "chad stone"): two or three
     * words in a row that together make a known name become that name.
     */
    private fun joinSplitNames(words: List<String>, isKnown: (String) -> Boolean): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < words.size) {
            val len = (minOf(3, words.size - i) downTo 2).firstOrNull { n ->
                val run = words.subList(i, i + n)
                run.none(::isNumber) && isKnown(run.joinToString(""))
            }
            if (len != null) {
                out += words.subList(i, i + len).joinToString("")
                i += len
            } else {
                out += words[i++]
            }
        }
        return out
    }

    private fun dropLeadIns(words: List<String>): List<String> {
        var rest = words
        while (true) {
            val lead = leadIns.firstOrNull { it.size < rest.size && rest.subList(0, it.size) == it } ?: return rest
            rest = rest.drop(lead.size)
        }
    }

    // ---- Spoken addresses ------------------------------------------------------------------------------

    private val ones = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine")
        .withIndex().associate { (i, w) -> w to i }
    private val teens = listOf(
        "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
    ).withIndex().associate { (i, w) -> w to 10 + i }
    private val tens = listOf("twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
        .withIndex().associate { (i, w) -> w to 20 + 10 * i }

    /** Words before a unit, level or lot number: its number stays separate from the house number after it. */
    private val unitWords = setOf("unit", "apartment", "apt", "flat", "level", "lot", "shop", "suite")
    private val digits = Regex("^\\d+[a-z]?$")

    private fun isNumberWord(w: String) = w in ones || w in teens || w in tens || w == "hundred"
    private fun isNumber(w: String) = isNumberWord(w) || digits.matches(w)

    /**
     * Numbers become digits only in something that sounds like an address: "slash" somewhere, or a number (or
     * "unit", "number") first and a street type after it. Elsewhere "Five Dock" and "Seven Hills" keep their words.
     */
    private fun looksLikeAddress(words: List<String>): Boolean {
        if ("slash" in words) return true
        val first = words.firstOrNull() ?: return false
        if (!isNumber(first) && first !in unitWords && first != "number") return false
        return words.drop(1).any { !isNumber(it) && StreetTypes.short(it) != null }
    }

    /** A run of number words read as one number: "one hundred and five" → 105, "twenty one" → 21. */
    private fun readNumber(words: List<String>, from: Int): Pair<Int, Int>? {
        var value = 0
        var i = from
        var last: String? = null // "one", "teen", "tens", "hundred", "and"
        while (i < words.size) {
            val w = words[i]
            val kind = when {
                w in ones && last in setOf(null, "tens", "hundred", "and") -> "one"
                w in teens && last in setOf(null, "hundred", "and") -> "teen"
                w in tens && last in setOf(null, "hundred", "and") -> "tens"
                w == "hundred" && last in setOf("one", "teen") && value < 100 -> "hundred"
                w == "and" && last == "hundred" && words.getOrNull(i + 1)?.let(::isNumberWord) == true -> "and"
                else -> null
            } ?: break
            value = when (kind) {
                "one" -> value + ones.getValue(w)
                "teen" -> value + teens.getValue(w)
                "tens" -> value + tens.getValue(w)
                "hundred" -> value * 100
                else -> value
            }
            last = kind
            i++
        }
        return if (i == from) null else value to i
    }

    /**
     * Number words to digits. Numbers said one after another are one number ("three twelve" → 312), except the
     * first after "unit" or "level"; "slash" joins a unit and a house number ("3/12"); a "number" before one goes.
     */
    private fun spokenNumbers(words: List<String>): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < words.size) {
            val w = words[i]
            val read = readNumber(words, i)
            when {
                w == "number" && words.getOrNull(i + 1)?.let(::isNumber) == true -> i++
                read != null -> {
                    var (value, next) = read
                    var text = value.toString()
                    val afterUnit = out.lastOrNull() in unitWords
                    while (!afterUnit && next < words.size) {
                        val more = readNumber(words, next) ?: break
                        text += more.first.toString()
                        next = more.second
                    }
                    out += text
                    i = next
                }
                else -> {
                    out += w
                    i++
                }
            }
        }
        // "3 slash 12" → "3/12"
        val joined = mutableListOf<String>()
        for (w in out) {
            if (joined.size >= 2 && joined.last() == "slash" && digits.matches(joined[joined.size - 2]) && digits.matches(w)) {
                joined.removeAt(joined.lastIndex)
                joined[joined.lastIndex] = joined.last() + "/" + w
            } else {
                joined += w
            }
        }
        return joined
    }

    /** The first street type after a street name, in its short form: "smith street" → "smith st". */
    private fun abbreviateStreetType(words: List<String>): List<String> {
        val at = words.indices.firstOrNull { i ->
            i >= 1 && !isNumber(words[i]) && StreetTypes.short(words[i]) != null &&
                !isNumber(words[i - 1]) && words[i - 1] !in unitWords && '/' !in words[i - 1]
        } ?: return words
        return words.toMutableList().also { it[at] = StreetTypes.short(words[at])!! }
    }
}
