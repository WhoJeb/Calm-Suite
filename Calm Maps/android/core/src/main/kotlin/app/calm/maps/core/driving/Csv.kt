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

/**
 * The same CSV rules as [parseCsv], read a row at a time from [reader], for files too big to hold (SA's camera
 * offence reports are over 100 MB unzipped). [onRow] gets each non-blank row; the list is reused, so copy what you keep.
 */
internal fun forEachCsvRow(reader: java.io.Reader, onRow: (List<String>) -> Unit) {
    val input = if (reader is java.io.BufferedReader) reader else java.io.BufferedReader(reader, 64 * 1024)
    val row = ArrayList<String>(32)
    val field = StringBuilder()
    var inQuotes = false
    var first = true
    var pendingQuote = false // inside quotes, a '"' was seen: either the closing quote or the first of a doubled one

    fun endRow() {
        row.add(field.toString())
        field.setLength(0)
        if (!(row.size == 1 && row[0].isEmpty())) onRow(row)
        row.clear()
    }

    while (true) {
        val code = input.read()
        if (code < 0) break
        val c = code.toChar()
        if (first) {
            first = false
            if (c == '\uFEFF') continue
        }
        if (pendingQuote) {
            pendingQuote = false
            if (c == '"') { field.append('"'); continue }
            inQuotes = false // that quote closed the field; read c as outside quotes
        }
        if (inQuotes) {
            if (c == '"') pendingQuote = true else field.append(c)
            continue
        }
        when (c) {
            '"' -> inQuotes = true
            ',' -> { row.add(field.toString()); field.setLength(0) }
            '\r' -> Unit
            '\n' -> endRow()
            else -> field.append(c)
        }
    }
    if (field.isNotEmpty() || row.isNotEmpty()) endRow()
}
