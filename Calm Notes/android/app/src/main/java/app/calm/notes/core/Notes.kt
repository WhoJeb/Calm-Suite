package app.calm.notes.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One line of the page tree: a placement of a page, with its children. */
data class TreeNode(val placementId: String, val page: JsonObject, val children: List<TreeNode>, val depth: Int)

/** Everything the home screen shows. */
data class Sidebar(
    val tree: List<TreeNode> = emptyList(),
    val favourites: List<JsonObject> = emptyList(),
    val databases: List<JsonObject> = emptyList(),
    /** Live rows per database id (the counts next to databases). */
    val rowCounts: Map<String, Int> = emptyMap(),
)

/** A database with what its screens need. */
data class DatabaseData(
    val page: JsonObject,
    val properties: List<PropertyDef>,
    val views: List<JsonObject>,
    val rows: List<JsonObject>,
)

/** What a capture (share, quick note) adds to a page. */
sealed interface Capture {
    data class Text(val text: String) : Capture
    data class Link(val url: String, val title: String? = null) : Capture
    data class Image(val sha256: String, val mime: String, val bytes: Long, val filename: String, val width: Int?, val height: Int?) : Capture
}

/**
 * The app's operations above single-row patches: the tree, new pages and
 * databases, the daily note, Trash, favourites, captures. They read through the
 * store and write ONLY through [Writer.apply], so everything lands in the outbox
 * and the search index like any other edit. (The Mac's `store.rs` does the same.)
 *
 * Deleting a page here tombstones only the page row; the server cascades to its
 * blocks, placements and favourites (spec §9 rule 4) and those tombstones come
 * back with the next pull. Until then the readers below skip anything whose
 * page is deleted.
 */
class Notes(
    private val store: NotesStore,
    val writer: Writer = Writer(store),
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val clock: () -> Instant = Instant::now,
) {
    fun today(): LocalDate = LocalDate.ofInstant(clock(), zone())

    private fun live(table: Table) = store.all(table).filter { it.isLive }
    private fun byPosition(rows: List<JsonObject>) = Positions.sorted(rows, { it.str("position") ?: "" }, { it.id })

    fun page(id: String): JsonObject? = store.get(Table.PAGES, id)
    fun title(id: String): String = page(id)?.str("title") ?: ""

    // ---------------------------------------------------------------- reading

    fun sidebar(): Sidebar {
        val pages = live(Table.PAGES).associateBy { it.id }
        val placements = live(Table.PLACEMENTS).filter { pages[it.str("page_id")]?.bool("is_template") == false }
        val byParent = placements.groupBy { it.str("parent_page_id") }
        fun build(parent: String?, depth: Int, seen: Set<String>): List<TreeNode> =
            byPosition(byParent[parent] ?: emptyList()).mapNotNull { pl ->
                val pid = pl.str("page_id") ?: return@mapNotNull null
                val page = pages[pid] ?: return@mapNotNull null
                if (pid in seen) return@mapNotNull null // never loop, whatever arrives
                TreeNode(pl.id, page, build(pid, depth + 1, seen + pid), depth)
            }
        // A placement whose parent page is gone (deleted) is hidden with it, like on the Mac.
        val favourites = byPosition(live(Table.FAVOURITES)).mapNotNull { f -> pages[f.str("page_id")] }
        val databases = pages.values.filter { it.bool("is_database") && !it.bool("is_template") }.sortedBy { (it.str("title") ?: "").lowercase() }
        val counts = pages.values.filter { it.str("database_id") != null && !it.bool("is_template") }.groupingBy { it.str("database_id")!! }.eachCount()
        return Sidebar(build(null, 0, emptySet()), favourites, databases, counts)
    }

    /** A page's live blocks in document order (parents before children, siblings by position). */
    fun blocks(pageId: String): List<JsonObject> {
        val all = store.blocksOf(pageId).filter { it.isLive }
        val byParent = all.groupBy { it.str("parent_block_id") }
        val ids = all.map { it.id }.toSet()
        val out = ArrayList<JsonObject>()
        fun walk(parent: String?) { for (b in byPosition(byParent[parent] ?: emptyList())) { out += b; walk(b.id) } }
        walk(null)
        // Orphans (parent deleted or not pulled yet) go last rather than vanish.
        all.filter { it.str("parent_block_id")?.let { p -> p !in ids } == true }.forEach { if (it !in out) out += it }
        return out
    }

    fun database(id: String): DatabaseData? {
        val page = page(id)?.takeIf { it.isLive } ?: return null
        val props = byPosition(store.where(Table.PROPERTIES, "database_id", id).filter { it.isLive }).map(PropertyDef::from)
        val views = byPosition(store.where(Table.VIEWS, "database_id", id).filter { it.isLive })
        val rows = store.where(Table.PAGES, "database_id", id).filter { it.isLive && !it.bool("is_template") }
        return DatabaseData(page, props, views, rows)
    }

    /** Rows of a view in order (spec §7 filter + sorts, the shared evaluator). */
    fun viewRows(db: DatabaseData, config: JsonObject, today: LocalDate = today()): List<JsonObject> {
        val ctx = queryContext(today)
        val byId = db.rows.associateBy { it.id }
        return Query.rows(db.rows.map(QueryRow::from), db.properties, config["filter"], Query.sortsOf(config), ctx).mapNotNull { byId[it.id] }
    }

    fun queryContext(today: LocalDate = today()): QueryContext {
        val now = java.time.LocalDateTime.ofInstant(clock(), zone()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"))
        return QueryContext(today.toString(), now, zone(), titleOf = ::title)
    }

    /** Page titles for mentions in the editor (id, title, icon). */
    fun pageSummaries(): List<JsonObject> = live(Table.PAGES).filter { !it.bool("is_template") }.map {
        jsonOf("id" to it.id, "title" to (it.str("title") ?: ""), "icon" to it.str("icon"))
    }

    /** The path above a page, by home placements ("Projects › Calm Notes"). */
    fun breadcrumb(pageId: String): List<JsonObject> {
        val out = ArrayList<JsonObject>()
        var current: String? = pageId
        val seen = HashSet<String>()
        while (current != null && seen.add(current)) {
            val page = page(current) ?: break
            val dbId = page.str("database_id")
            val parent = if (dbId != null) dbId else store.where(Table.PLACEMENTS, "page_id", current).filter { it.isLive }
                .sortedByDescending { it.bool("is_home") }.firstOrNull()?.str("parent_page_id")
            if (current != pageId) out.add(0, page)
            current = parent
        }
        return out
    }

    fun isFavourite(pageId: String) = store.where(Table.FAVOURITES, "page_id", pageId).any { it.isLive }

    // ---------------------------------------------------------------- search

    fun search(q: String, limit: Int = 30): List<SearchResult> {
        val words = searchWords(q)
        if (words.isEmpty()) return emptyList()
        val hits = store.searchIndex(words, limit * 3)
        // Title hits first (the index already orders them), then most recently edited.
        return hits.mapNotNull { h -> page(h.pageId)?.takeIf { it.isLive }?.let { h to it } }
            .sortedWith(compareByDescending<Pair<IndexHit, JsonObject>> { it.first.titleHit }.thenByDescending { it.second.str("updated_at") ?: "" })
            .take(limit)
            .map { (_, p) -> SearchResult(p.id, p.str("title") ?: "", p.str("icon"), snippet(p.id, words), p.str("database_id")?.let(::title)) }
    }

    private fun snippet(pageId: String, words: List<String>): String {
        for (b in blocks(pageId)) {
            val t = plainText(b["text"], ::title)
            val lower = t.lowercase()
            val at = words.map { lower.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: continue
            val from = (at - 30).coerceAtLeast(0)
            return (if (from > 0) "…" else "") + t.substring(from, (at + 70).coerceAtMost(t.length))
        }
        return ""
    }

    // ---------------------------------------------------------------- writing

    /** A key after the last sibling under `parent` in the tree. */
    private fun endOfTree(parent: String?): String =
        Positions.after(live(Table.PLACEMENTS).filter { it.str("parent_page_id") == parent }.mapNotNull { it.str("position") })

    /** A new page under `parent` (null = top level), at the end. Returns its id. */
    fun createPage(parent: String?, title: String, icon: String? = null): String {
        val id = newId()
        writer.apply(
            RowPatch.upsert(Table.PAGES, id, "title" to title, "icon" to icon, "source" to "android"),
            RowPatch.upsert(Table.PLACEMENTS, newId(), "page_id" to id, "parent_page_id" to parent, "position" to endOfTree(parent), "is_home" to true),
        )
        return id
    }

    /** A new database: the page, its title column "Name" and a "Table" view (the server's shape). */
    fun createDatabase(parent: String?, title: String): String {
        val id = newId()
        writer.apply(
            RowPatch.upsert(Table.PAGES, id, "title" to title, "is_database" to true, "source" to "android"),
            RowPatch.upsert(Table.PLACEMENTS, newId(), "page_id" to id, "parent_page_id" to parent, "position" to endOfTree(parent), "is_home" to true),
            RowPatch.upsert(Table.PROPERTIES, newId(), "database_id" to id, "name" to "Name", "type" to "title", "config" to emptyMap<String, Any>(), "position" to "a0"),
            RowPatch.upsert(Table.VIEWS, newId(), "database_id" to id, "name" to "Table", "type" to "table",
                "config" to mapOf("filter" to mapOf("and" to emptyList<Any>()), "sorts" to emptyList<Any>()), "position" to "a0"),
        )
        return id
    }

    /** A new row of a database, with optional property values (`prop id → value`). */
    fun createRow(databaseId: String, title: String, values: Map<String, JsonElement> = emptyMap()): String {
        val id = newId()
        val fields = LinkedHashMap<String, JsonElement>()
        fields["title"] = toJson(title); fields["database_id"] = toJson(databaseId); fields["source"] = toJson("android")
        for ((k, v) in values) fields[PROP_PREFIX + k] = v
        writer.apply(RowPatch.upsert(Table.PAGES, id, JsonObject(fields)))
        return id
    }

    fun setTitle(pageId: String, title: String) { writer.apply(RowPatch.upsert(Table.PAGES, pageId, "title" to title, "ada_unreviewed" to false)) }

    /** Set (or clear, with null) one property value of a row. */
    fun setProperty(pageId: String, propertyId: String, value: JsonElement?) {
        writer.apply(RowPatch.upsert(Table.PAGES, pageId, JsonObject(mapOf(PROP_PREFIX + propertyId to (value ?: JsonNull)))))
    }

    /** Several property values of one row in one patch (a calendar drag may set a start and an end). */
    fun setProperties(pageId: String, values: Map<String, JsonElement?>) {
        if (values.isEmpty()) return
        writer.apply(RowPatch.upsert(Table.PAGES, pageId, JsonObject(values.entries.associate { (k, v) -> PROP_PREFIX + k to (v ?: JsonNull) })))
    }

    fun setViewConfig(viewId: String, config: JsonObject) { writer.apply(RowPatch.upsert(Table.VIEWS, viewId, JsonObject(mapOf("config" to config)))) }

    /** Trash: tombstone the page row only (the server cascades). */
    fun deletePage(pageId: String) { writer.apply(RowPatch.delete(Table.PAGES, pageId)) }

    /** Restore from Trash: an edit beats a delete (the writer brings its group back too). */
    fun restorePage(pageId: String) { writer.apply(RowPatch.upsert(Table.PAGES, pageId, "ada_unreviewed" to false)) }

    fun trash(): List<JsonObject> = store.all(Table.PAGES).filter { !it.isLive }.sortedByDescending { it.str("deleted_at") }

    fun toggleFavourite(pageId: String) {
        val existing = store.where(Table.FAVOURITES, "page_id", pageId).filter { it.isLive }
        if (existing.isNotEmpty()) writer.apply(existing.map { RowPatch.delete(Table.FAVOURITES, it.id) })
        else writer.apply(RowPatch.upsert(Table.FAVOURITES, newId(), "page_id" to pageId,
            "position" to Positions.after(live(Table.FAVOURITES).mapNotNull { it.str("position") })))
    }

    // ---------------------------------------------------------------- Journal

    /** The Journal database, made on first use ("Journal" with a "Date" property, newest first). */
    fun journalDatabase(): String {
        live(Table.PAGES).filter { it.bool("is_database") && (it.str("title") ?: "").equals(JOURNAL, ignoreCase = true) }
            .sortedWith(compareBy({ it.str("created_at") }, { it.id })).firstOrNull()?.let { return it.id }
        val id = createDatabase(null, JOURNAL)
        val dateProp = newId()
        val view = store.where(Table.VIEWS, "database_id", id).first().id
        writer.apply(
            RowPatch.upsert(Table.PAGES, id, "icon" to "◇"),
            RowPatch.upsert(Table.PROPERTIES, dateProp, "database_id" to id, "name" to "Date", "type" to "date", "config" to emptyMap<String, Any>(), "position" to "a1"),
            RowPatch.upsert(Table.VIEWS, view, "config" to mapOf("filter" to mapOf("and" to emptyList<Any>()),
                "sorts" to listOf(mapOf("property" to dateProp, "direction" to "desc")), "visible" to listOf(dateProp))),
        )
        return id
    }

    /** The day's note if it exists (never creates anything: the widget only reads). */
    fun findDailyNote(day: LocalDate = today()): String? {
        val iso = day.toString()
        return store.where(Table.PAGES, "journal_date", iso).filter { it.isLive && it.str("database_id") != null }
            .sortedWith(compareBy({ it.str("created_at") }, { it.id })).firstOrNull()?.id
    }

    /** The day's note (spec §2: the Journal row whose `journal_date` is that day), made if missing. */
    fun dailyNote(day: LocalDate = today()): String {
        findDailyNote(day)?.let { return it }
        val db = journalDatabase()
        val iso = day.toString()
        val dateProp = byPosition(store.where(Table.PROPERTIES, "database_id", db).filter { it.isLive && it.str("type") == "date" }).firstOrNull()?.id
        val template = store.where(Table.PAGES, "template_of", db).filter { it.isLive && it.bool("is_template") }
            .sortedWith(compareBy({ it.str("title") }, { it.id })).firstOrNull()
        val id = newId()
        val fields = LinkedHashMap<String, JsonElement>()
        if (template != null) fields.putAll(Writer.wireFields(Table.PAGES, template))
        fields["title"] = toJson(journalTitle(day)); fields["database_id"] = toJson(db); fields["journal_date"] = toJson(iso)
        fields["is_template"] = toJson(false); fields["template_of"] = JsonNull; fields["source"] = toJson("android"); fields["ada_unreviewed"] = toJson(false)
        if (dateProp != null) fields[PROP_PREFIX + dateProp] = jsonOf("start" to iso, "end" to null, "tz" to null)
        val patches = arrayListOf(RowPatch.upsert(Table.PAGES, id, JsonObject(fields)))
        if (template != null) patches += copyBlocks(template.id, id)
        writer.apply(patches)
        return id
    }

    /** Patches copying every live block of `from` onto page `to`, with fresh ids and nesting kept. */
    private fun copyBlocks(from: String, to: String): List<RowPatch> {
        val blocks = blocks(from)
        val fresh = blocks.associate { it.id to newId() }
        return blocks.mapNotNull { b ->
            val parent = b.str("parent_block_id")?.let { fresh[it] ?: return@mapNotNull null }
            val f = Writer.wireFields(Table.BLOCKS, b).toMutableMap()
            f["page_id"] = toJson(to); f["parent_block_id"] = toJson(parent); f["ada_unreviewed"] = toJson(false); f["conflict_of"] = JsonNull
            RowPatch.upsert(Table.BLOCKS, fresh.getValue(b.id), JsonObject(f))
        }
    }

    // ---------------------------------------------------------------- captures

    /** Add captured things at the end of a page, as top-level blocks. */
    fun append(pageId: String, items: List<Capture>) {
        if (items.isEmpty()) return
        var pos = Positions.after(store.blocksOf(pageId).filter { it.isLive && it.str("parent_block_id") == null }.mapNotNull { it.str("position") })
        val patches = ArrayList<RowPatch>()
        for (c in items) {
            when (c) {
                is Capture.Text -> for (line in c.text.trim().split(Regex("\n\\s*\n"))) {
                    if (line.isBlank()) continue
                    patches += block(pageId, pos, "paragraph", richText(line.trim()), JsonObject(emptyMap())); pos = Positions.between(pos, null)
                }
                is Capture.Link -> {
                    patches += block(pageId, pos, "bookmark", JsonArray(emptyList()),
                        jsonOf("url" to c.url, "title" to (c.title ?: ""), "description" to "", "image_url" to null, "site" to hostOf(c.url)))
                    pos = Positions.between(pos, null)
                }
                is Capture.Image -> {
                    patches += RowPatch.upsert(Table.ASSETS, newId(), "sha256" to c.sha256, "mime" to c.mime, "bytes" to c.bytes,
                        "filename" to c.filename, "width" to c.width, "height" to c.height)
                    patches += block(pageId, pos, "image", JsonArray(emptyList()), jsonOf("asset" to c.sha256, "caption" to JsonArray(emptyList()), "width" to null))
                    pos = Positions.between(pos, null)
                }
            }
        }
        writer.apply(patches)
    }

    private fun block(pageId: String, pos: String, type: String, text: JsonArray, attrs: JsonObject) = RowPatch.upsert(
        Table.BLOCKS, newId(), "page_id" to pageId, "parent_block_id" to null, "position" to pos, "type" to type,
        "text" to text, "attrs" to attrs, "ada_unreviewed" to false, "conflict_of" to null,
    )

    companion object {
        const val JOURNAL = "Journal"
        private val TITLE = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)

        /** "Fri 11 Dec 2026", the daily note's title (as the server and the Mac make it). */
        fun journalTitle(day: LocalDate): String = day.format(TITLE)

        fun hostOf(url: String): String = runCatching { java.net.URI(url).host?.removePrefix("www.") }.getOrNull() ?: ""

        /** Split shared text into a link (if it is just a URL, maybe after a subject line) and the rest. */
        /** A title for a database row made from a capture: the link's title, else the first line of text. */
        fun captureTitle(items: List<Capture>): String = items.firstNotNullOfOrNull {
            when (it) {
                is Capture.Link -> it.title ?: hostOf(it.url)
                is Capture.Text -> it.text.lineSequence().first().take(80)
                is Capture.Image -> null
            }
        } ?: "Picture"

        fun classify(text: String, subject: String?): List<Capture> {
            val t = text.trim()
            val url = Regex("https?://\\S+").find(t)?.value
            return when {
                url != null && t == url -> listOf(Capture.Link(url, subject))
                url != null && t.replace(url, "").isBlank() -> listOf(Capture.Link(url, subject))
                t.isEmpty() -> emptyList()
                else -> listOf(Capture.Text(t))
            }
        }
    }
}
