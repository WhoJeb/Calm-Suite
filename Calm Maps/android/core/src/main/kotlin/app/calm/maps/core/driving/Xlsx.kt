package app.calm.maps.core.driving

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * A small reader for the first worksheet of an Excel `.xlsx` file, as plain text cells, for camera lists published
 * as spreadsheets (Victoria's monthly mobile list). Shared strings, inline strings and plain values are read;
 * formulas give their cached value; styles, dates and other sheets are ignored. Gaps in a row read as "".
 *
 * Anything that isn't a readable workbook throws [CameraListFormatException], so the app keeps the last good copy.
 */
internal fun readXlsxFirstSheet(bytes: ByteArray, listName: String): List<List<String>> {
    val parts = unzip(bytes, listName)
    fun part(name: String) = parts[name] ?: throw CameraListFormatException("$listName: not a spreadsheet (no $name)")

    val workbook = xml(part("xl/workbook.xml"), listName)
    val firstSheet = workbook.elements("sheet").firstOrNull()
        ?: throw CameraListFormatException("$listName: the workbook has no sheets")
    val relId = firstSheet.getAttribute("r:id")
    val target = parts["xl/_rels/workbook.xml.rels"]?.let { xml(it, listName) }
        ?.elements("Relationship")?.firstOrNull { it.getAttribute("Id") == relId }?.getAttribute("Target")
        ?: "worksheets/sheet1.xml"
    val sheetPath = if (target.startsWith("/")) target.removePrefix("/") else "xl/$target"

    val shared = parts["xl/sharedStrings.xml"]?.let { xml(it, listName) }?.elements("si")?.map { si ->
        // Rich text runs each hold a <t>; phonetic hints (<rPh>) are not part of the text.
        si.elements("t").filter { it.parentNode?.nodeName != "rPh" }.joinToString("") { it.textContent }
    }.orEmpty()

    return xml(part(sheetPath), listName).elements("row").map { row ->
        val cells = sortedMapOf<Int, String>()
        row.childElements("c").forEachIndexed { i, c ->
            val column = c.getAttribute("r").takeIf { it.isNotEmpty() }?.let(::columnIndex) ?: i
            val value = c.childElements("v").firstOrNull()?.textContent.orEmpty()
            cells[column] = when (c.getAttribute("t")) {
                "s" -> value.toIntOrNull()?.let(shared::getOrNull).orEmpty()
                "inlineStr" -> c.elements("t").joinToString("") { it.textContent }
                else -> value
            }
        }
        if (cells.isEmpty()) emptyList() else List(cells.lastKey() + 1) { cells[it].orEmpty() }
    }
}

/** "A1" → 0, "D7" → 3, "AA3" → 26. */
private fun columnIndex(ref: String): Int =
    ref.takeWhile { it.isLetter() }.fold(0) { acc, ch -> acc * 26 + (ch.uppercaseChar() - 'A' + 1) } - 1

private const val MAX_PART_BYTES = 32L * 1024 * 1024

/** The zip's XML parts by name, refusing anything that unpacks huge (a zip bomb rather than a camera list). */
private fun unzip(bytes: ByteArray, listName: String): Map<String, ByteArray> {
    val parts = mutableMapOf<String, ByteArray>()
    try {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory || !entry.name.endsWith(".xml") && !entry.name.endsWith(".rels")) continue
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val n = zip.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > MAX_PART_BYTES) throw CameraListFormatException("$listName: ${entry.name} is too large")
                    out.write(buffer, 0, n)
                }
                parts[entry.name] = out.toByteArray()
            }
        }
    } catch (e: java.io.IOException) {
        throw CameraListFormatException("$listName: not a spreadsheet (${e.message})")
    }
    if (parts.isEmpty()) throw CameraListFormatException("$listName: not a spreadsheet")
    return parts
}

private fun xml(bytes: ByteArray, listName: String): Element {
    val factory = DocumentBuilderFactory.newInstance()
    // No DTDs or external entities: these files come off the internet.
    runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
    runCatching { factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
    factory.isExpandEntityReferences = false
    return try {
        factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes)).documentElement
    } catch (e: Exception) {
        throw CameraListFormatException("$listName: unreadable spreadsheet XML (${e.message})")
    }
}

/** Every descendant element called [name]. */
private fun Element.elements(name: String): List<Element> {
    val list = getElementsByTagName(name)
    return (0 until list.length).map { list.item(it) as Element }
}

/** Direct children called [name]. */
private fun Element.childElements(name: String): List<Element> {
    val out = mutableListOf<Element>()
    var node: Node? = firstChild
    while (node != null) {
        if (node is Element && node.nodeName == name) out += node
        node = node.nextSibling
    }
    return out
}
