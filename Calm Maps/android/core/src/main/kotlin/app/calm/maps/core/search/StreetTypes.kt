package app.calm.maps.core.search

/** A street split into its name words, its type and its suffix, all normalised. */
data class StreetParts(val nameWords: List<String>, val type: String?, val suffix: String?) {
    val normalised: String get() = (nameWords + listOfNotNull(type, suffix)).joinToString(" ")
}

/**
 * Australian street types and suffixes, in both directions (ADR 0006 decision 3): every way of writing a type
 * maps to G-NAF's short form (`street`/`st` → `st`), and each short form has its full name and display form.
 * Taken from G-NAF's `STREET_TYPE_AUT` and `STREET_SUFFIX_AUT` tables (the commonly used part of them).
 */
object StreetTypes {
    private class Type(val short: String, val full: String, val spellings: List<String>, val common: Boolean)

    private fun t(short: String, full: String, vararg others: String, common: Boolean = false) =
        Type(short, full, listOf(short, full) + others, common)

    private val types = listOf(
        t("st", "street", "str", common = true),
        t("rd", "road", common = true),
        t("ave", "avenue", "av", "avn", common = true),
        t("hwy", "highway", common = true),
        t("pde", "parade", common = true),
        t("cres", "crescent", "cr", "cresent", common = true),
        t("ct", "court", "crt", common = true),
        t("dr", "drive", "drv", common = true),
        t("pl", "place", common = true),
        t("tce", "terrace", "terr", common = true),
        t("cl", "close", common = true),
        t("bvd", "boulevard", "blvd", "boulevarde", "bvde", common = true),
        t("la", "lane", "ln", common = true),
        t("esp", "esplanade", common = true),
        t("cct", "circuit", common = true),
        t("gr", "grove", "gve", common = true),
        t("sq", "square", common = true),
        t("fwy", "freeway", common = true),
        t("mwy", "motorway", common = true),
        t("pkwy", "parkway", "pwy", common = true),
        t("wy", "way"),
        t("cir", "circle"),
        t("prom", "promenade"),
        t("app", "approach"),
        t("arc", "arcade"),
        t("ally", "alley"),
        t("bend", "bend", "bnd"),
        t("bwy", "broadway"),
        t("bypa", "bypass"),
        t("cway", "causeway"),
        t("ch", "chase"),
        t("con", "concourse"),
        t("cnr", "corner"),
        t("cove", "cove"),
        t("crst", "crest"),
        t("dale", "dale"),
        t("ent", "entrance"),
        t("gdns", "gardens"),
        t("gte", "gate"),
        t("gld", "glade"),
        t("gln", "glen"),
        t("grn", "green"),
        t("hts", "heights"),
        t("hill", "hill"),
        t("jnc", "junction"),
        t("link", "link"),
        t("loop", "loop"),
        t("mall", "mall"),
        t("mews", "mews"),
        t("otlk", "outlook"),
        t("pass", "pass"),
        t("path", "path"),
        t("pway", "pathway"),
        t("plza", "plaza"),
        t("pnt", "point"),
        t("qy", "quay"),
        t("res", "reserve"),
        t("rtt", "retreat"),
        t("rdge", "ridge"),
        t("rise", "rise"),
        t("row", "row"),
        t("strp", "strip"),
        t("tlwy", "tollway"),
        t("trk", "track"),
        t("trl", "trail"),
        t("vale", "vale"),
        t("vw", "view"),
        t("vsta", "vista"),
        t("walk", "walk", "wk"),
        t("whrf", "wharf"),
        t("wynd", "wynd"),
    )

    private val bySpelling: Map<String, Type> = types.flatMap { type -> type.spellings.map { it to type } }.toMap()
    private val byShort: Map<String, Type> = types.associateBy { it.short }

    private val suffixes = mapOf(
        "n" to "n", "north" to "n", "s" to "s", "south" to "s", "e" to "e", "east" to "e", "w" to "w", "west" to "w",
        "ne" to "ne", "nw" to "nw", "se" to "se", "sw" to "sw",
        "ext" to "ex", "ex" to "ex", "extension" to "ex", "lr" to "lr", "lower" to "lr", "up" to "up", "upper" to "up",
        "cn" to "cn", "central" to "cn",
    )

    /** The short form for any spelling of a street type (`Street`, `st`, `STR` → `st`), or null if it isn't one. */
    fun short(word: String): String? = bySpelling[Normalise.text(word)]?.short

    /** The full name of a type in any spelling (`st` → `street`). */
    fun fullName(word: String): String? = bySpelling[Normalise.text(word)]?.full

    /** The display form of a type (`street` → `St`, `boulevard` → `Bvd`). */
    fun display(word: String): String? = short(word)?.replaceFirstChar { it.uppercase() }

    /**
     * True for types that are almost never anything else (`st`, `rd`, `ave`…). Rarer ones (`hill`, `green`,
     * `view`) are read as a type only when the query also has a house number, so `box hill` stays a suburb.
     */
    fun isCommon(word: String): Boolean = bySpelling[Normalise.text(word)]?.common == true

    fun suffix(word: String): String? = suffixes[Normalise.text(word)]

    /** Splits a street (`St Kilda Road`, `Smith St N`) into name words, type and suffix. A lone word is all name. */
    fun split(street: String): StreetParts {
        val words = Normalise.words(street)
        if (words.size < 2) return StreetParts(words, null, null)
        val last = words.last()
        val beforeLast = words[words.size - 2]
        if (words.size >= 3 && suffix(last) != null && byShort.containsKey(short(beforeLast) ?: "")) {
            return StreetParts(words.dropLast(2), short(beforeLast), suffix(last))
        }
        val type = short(last) ?: return StreetParts(words, null, null)
        return StreetParts(words.dropLast(1), type, null)
    }
}
