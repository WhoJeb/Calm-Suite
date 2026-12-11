package app.calm.notes.core

import kotlinx.serialization.json.JsonObject

/**
 * One waiting change in the outbox (spec §9): ONE entry per changed row, holding
 * the merged changed-field patch (wire names, so `prop:<id>` for property values)
 * and the server version the FIRST unsent change was based on.
 * `seq` keeps first-change order, so a page is pushed before the blocks made on it.
 */
data class OutboxEntry(
    val seq: Long,
    val mutationId: String,
    val table: String,
    val rowId: String,
    /** "upsert" or "delete". */
    val op: String,
    val fields: JsonObject,
    val baseVersion: Long,
    val createdAt: String,
)

/** A full-text search hit: the page and how it matched (title hits rank first). */
data class IndexHit(val pageId: String, val titleHit: Boolean)

/**
 * Storage as the writer and the sync engine see it. Implemented by Room on the
 * phone ([app.calm.notes.data.RoomStore]) and by plain maps in tests
 * ([MemoryStore]). Rows are whole JSON objects (see Tables.kt for why).
 * Every method blocks; call them off the main thread.
 */
interface NotesStore {
    fun <T> transaction(block: () -> T): T

    // ---- synced rows (tombstones included)
    fun get(table: Table, id: String): JsonObject?
    fun put(table: Table, row: JsonObject)
    fun all(table: Table): List<JsonObject>
    /** Blocks of one page (live and deleted). */
    fun blocksOf(pageId: String): List<JsonObject> = all(Table.BLOCKS).filter { it.str("page_id") == pageId }
    /** Rows of a table whose `column` equals `value` (database_id, page_id …). */
    fun where(table: Table, column: String, value: String): List<JsonObject> = all(table).filter { it.str(column) == value }

    // ---- outbox
    fun outboxEntry(table: String, rowId: String): OutboxEntry?
    /** Insert, or replace the entry for the same (table, row) keeping its `seq`. */
    fun putOutbox(entry: OutboxEntry)
    /** Remove the entry with this mutation id; false if it was replaced meanwhile. */
    fun removeOutbox(mutationId: String): Boolean
    fun pendingOutbox(limit: Int): List<OutboxEntry>
    fun outboxCount(): Int

    // ---- this device's settings (server URL, token, cursor, theme …)
    fun getValue(key: String): String?
    fun setValue(key: String, value: String?)

    // ---- which asset files the server is known to have
    fun assetUploaded(sha256: String): Boolean
    fun markAssetUploaded(sha256: String)
    fun forgetAssetUploads()

    // ---- the search index (FTS on the phone)
    fun index(pageId: String, title: String, body: String)
    fun unindex(pageId: String)
    /** Pages matching every word as a prefix, title hits first. */
    fun searchIndex(words: List<String>, limit: Int): List<IndexHit>
}

/** A simple in-memory [NotesStore] (JVM tests, previews). */
class MemoryStore : NotesStore {
    private val rows = HashMap<Table, LinkedHashMap<String, JsonObject>>()
    private val box = LinkedHashMap<Pair<String, String>, OutboxEntry>()
    private val kv = HashMap<String, String>()
    private val uploaded = HashSet<String>()
    private val idx = LinkedHashMap<String, Pair<String, String>>()
    private var seq = 0L

    @Synchronized
    override fun <T> transaction(block: () -> T): T {
        // Snapshot so a failing block leaves nothing half-written, like SQLite would.
        val snapRows = rows.mapValues { LinkedHashMap(it.value) }
        val snapBox = LinkedHashMap(box)
        val snapKv = HashMap(kv)
        val snapUp = HashSet(uploaded)
        val snapIdx = LinkedHashMap(idx)
        try {
            return block()
        } catch (t: Throwable) {
            rows.clear(); rows.putAll(snapRows.mapValues { LinkedHashMap(it.value) })
            box.clear(); box.putAll(snapBox)
            kv.clear(); kv.putAll(snapKv)
            uploaded.clear(); uploaded.addAll(snapUp)
            idx.clear(); idx.putAll(snapIdx)
            throw t
        }
    }

    private fun table(t: Table) = rows.getOrPut(t) { LinkedHashMap() }
    override fun get(table: Table, id: String) = table(table)[id]
    override fun put(table: Table, row: JsonObject) { table(table)[row.id] = row }
    override fun all(table: Table) = table(table).values.toList()

    override fun outboxEntry(table: String, rowId: String) = box[table to rowId]
    override fun putOutbox(entry: OutboxEntry) {
        val key = entry.table to entry.rowId
        val old = box[key]
        box[key] = entry.copy(seq = old?.seq ?: ++seq)
    }
    override fun removeOutbox(mutationId: String): Boolean {
        val key = box.entries.firstOrNull { it.value.mutationId == mutationId }?.key ?: return false
        box.remove(key); return true
    }
    override fun pendingOutbox(limit: Int) = box.values.sortedBy { it.seq }.take(limit)
    override fun outboxCount() = box.size

    override fun getValue(key: String) = kv[key]
    override fun setValue(key: String, value: String?) { if (value == null) kv.remove(key) else kv[key] = value }

    override fun assetUploaded(sha256: String) = sha256 in uploaded
    override fun markAssetUploaded(sha256: String) { uploaded += sha256 }
    override fun forgetAssetUploads() = uploaded.clear()

    override fun index(pageId: String, title: String, body: String) { idx[pageId] = title to body }
    override fun unindex(pageId: String) { idx.remove(pageId) }
    override fun searchIndex(words: List<String>, limit: Int): List<IndexHit> {
        if (words.isEmpty()) return emptyList()
        fun tokens(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        val out = ArrayList<IndexHit>()
        for ((page, tb) in idx) {
            val t = tokens(tb.first)
            val all = t + tokens(tb.second)
            if (words.all { w -> all.any { it.startsWith(w.lowercase()) } }) {
                out += IndexHit(page, words.all { w -> t.any { it.startsWith(w.lowercase()) } })
            }
        }
        return out.sortedByDescending { it.titleHit }.take(limit)
    }
}
