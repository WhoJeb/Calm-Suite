package app.calm.notes.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Offline search (spec decisions "search" and the Mac's "search index").
 *
 * The index holds one entry per live page: its title, and a body made of its
 * blocks' plain text plus its property values (option names, numbers, dates,
 * related rows' titles). The writer calls [reindex] for every page a write
 * touched, inside the same transaction, so the index never lags the notes.
 * On the phone the index is an SQLite FTS4 table (see data/Db.kt).
 *
 * Matching follows the server's rule: every word must match, each as a prefix
 * ("gard" finds "Garden"). Title hits come first, then recently edited pages.
 */
class SearchIndexer(private val store: NotesStore) {

    private fun titleOf(id: String) = store.get(Table.PAGES, id)?.str("title") ?: ""

    /** Rebuild the entries of these pages (a deleted page loses its entry). */
    fun reindex(pages: Collection<String>) {
        for (pageId in pages) {
            val page = store.get(Table.PAGES, pageId)
            if (page == null || !page.isLive) { store.unindex(pageId); continue }
            val body = ArrayList<String>()
            store.blocksOf(pageId).filter { it.isLive }.sortedWith(compareBy({ it.str("position") }, { it.id })).forEach {
                val t = plainText(it["text"], ::titleOf)
                if (t.isNotEmpty()) body += t
            }
            for ((pid, v) in page.obj("props")) {
                val t = valueText(pid, v)
                if (t.isNotEmpty()) body += t
            }
            store.index(pageId, page.str("title") ?: "", body.joinToString("\n"))
        }
    }

    fun reindexAll() = reindex(store.all(Table.PAGES).map { it.id })

    /** The searchable text of one property value. */
    private fun valueText(propId: String, value: JsonElement): String {
        val options by lazy {
            store.get(Table.PROPERTIES, propId)?.obj("config")?.arr("options")
                ?.mapNotNull { o -> (o as? JsonObject)?.let { (it.str("id") ?: return@mapNotNull null) to (it.str("name") ?: "") } }
                ?.toMap() ?: emptyMap()
        }
        return when (value) {
            is JsonPrimitive -> if (value.isString) options[value.content] ?: value.content else value.contentOrNull ?: ""
            is JsonArray -> if (value.all { it is JsonPrimitive && it.isString }) {
                // Option ids → names; relation page ids → those pages' titles.
                value.mapNotNull { it.asString() }.joinToString(" ") { options[it] ?: titleOf(it) }
            } else plainText(value, ::titleOf)
            is JsonObject -> listOfNotNull(value.str("start"), value.str("end")).joinToString(" ")
        }
    }
}

/** What the search screen shows per hit. */
data class SearchResult(val pageId: String, val title: String, val icon: String?, val snippet: String, val database: String?)

/** Split a query into words (letters and digits), lowercase. */
fun searchWords(q: String): List<String> = q.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
