package app.calm.maps.data.index

/** How the index writes names for display: G-NAF's capitals as `Smith`, `McKean`, `O'Brien`, `Smith-Jones`. */
object IndexText {
    fun titleCase(s: String): String {
        val out = StringBuilder(s.length)
        var startOfWord = true
        for (i in s.indices) {
            val c = s[i]
            if (c.isLetter()) {
                out.append(if (startOfWord) c.uppercaseChar() else c.lowercaseChar())
                startOfWord = false
                // Mc and Mac names keep their second capital only for Mc (MacKenzie and Macedon are both common).
                if (out.length >= 2 && out.endsWith("Mc") && (out.length == 2 || !out[out.length - 3].isLetter()) && i + 1 < s.length && s[i + 1].isLetter()) {
                    startOfWord = true
                }
            } else {
                out.append(c)
                startOfWord = c == ' ' || c == '-' || c == '\'' || c == '(' || c == '/'
            }
        }
        return out.toString()
    }

    /** `Smith` + `st` + `n` → `Smith St N`. */
    fun streetDisplay(name: String, type: String?, suffix: String?): String = buildString {
        append(name)
        type?.let { append(' ').append(it.replaceFirstChar(Char::uppercaseChar)) }
        suffix?.let { append(' ').append(it.uppercase()) }
    }
}

/** Splits one line of a pipe-separated G-NAF file without regex or extra copies beyond the fields. */
internal fun splitPipes(line: String, into: Array<String?>): Int {
    var field = 0
    var start = 0
    while (field < into.size) {
        val bar = line.indexOf('|', start)
        val end = if (bar < 0) line.length else bar
        into[field++] = if (end == start) null else line.substring(start, end)
        if (bar < 0) break
        start = bar + 1
    }
    for (i in field until into.size) into[i] = null
    return field
}
