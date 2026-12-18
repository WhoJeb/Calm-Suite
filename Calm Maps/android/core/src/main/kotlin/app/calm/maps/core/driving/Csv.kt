package app.calm.maps.core.driving

/**
 * A small RFC 4180 CSV reader for the state camera lists: quoted fields, doubled quotes, line breaks
 * inside quotes, CRLF, a leading byte-order mark. Blank lines are skipped.
 */
internal fun parseCsv(text: String): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    val field = StringBuilder()
    var inQuotes = false
    var i = if (text.startsWith('\uFEFF')) 1 else 0

    fun endRow() {
        row.add(field.toString())
        field.clear()
        if (!(row.size == 1 && row[0].isEmpty())) rows.add(row)
        row = mutableListOf()
    }

    while (i < text.length) {
        val c = text[i]
        if (inQuotes) {
            when {
                c == '"' && i + 1 < text.length && text[i + 1] == '"' -> { field.append('"'); i++ }
                c == '"' -> inQuotes = false
                else -> field.append(c)
            }
        } else {
            when (c) {
                '"' -> inQuotes = true
                ',' -> { row.add(field.toString()); field.clear() }
                '\r' -> Unit
                '\n' -> endRow()
                else -> field.append(c)
            }
        }
        i++
    }
    if (field.isNotEmpty() || row.isNotEmpty()) endRow()
    return rows
}

/** A camera list whose columns no longer match what its reader expects: keep the last good copy. */
class CameraListFormatException(message: String) : Exception(message)

/** CSV rows read by header name, so a reordered file still reads and a renamed column fails loudly. */
internal class CsvTable(bytes: ByteArray, required: List<String>, listName: String) {
    private val rows = parseCsv(bytes.toString(Charsets.UTF_8))
    val header: List<String> = rows.firstOrNull().orEmpty().map { it.trim() }

    init {
        val missing = required.filter { it !in header }
        if (missing.isNotEmpty()) {
            throw CameraListFormatException("$listName: missing column(s) ${missing.joinToString()}; found ${header.joinToString()}")
        }
    }

    /** Each data row as a lookup by column name; absent cells read as "". */
    val records: List<(String) -> String> = rows.drop(1).map { cells ->
        { name: String -> header.indexOf(name).let { if (it in cells.indices) cells[it].trim() else "" } }
    }
}
