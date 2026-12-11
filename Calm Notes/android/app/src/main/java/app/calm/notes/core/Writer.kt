package app.calm.notes.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.time.Instant

/**
 * A change the UI or the editor wants saved, shaped like a sync mutation without
 * the bookkeeping (the editor package's `RowPatch`): table, row id, "upsert" or
 * "delete", and only the fields that changed (all of them for a new row).
 */
data class RowPatch(val table: String, val rowId: String, val op: String, val fields: JsonObject = JsonObject(emptyMap())) {
    companion object {
        fun upsert(table: Table, id: String, vararg fields: Pair<String, Any?>) = RowPatch(table.wire, id, "upsert", jsonOf(*fields))
        fun upsert(table: Table, id: String, fields: JsonObject) = RowPatch(table.wire, id, "upsert", fields)
        fun delete(table: Table, id: String) = RowPatch(table.wire, id, "delete")
    }
}

class InvalidChange(message: String) : IllegalArgumentException(message)

/**
 * The mutation path: the ONLY code that writes the synced tables and the outbox
 * (a port of the Mac's `mutation.rs`, so both clients behave the same).
 *
 * Two kinds of writes come through here:
 *
 * 1. **Local changes** ([apply]): the person typed in the editor, renamed a page,
 *    moved a card. Each changed row then has exactly ONE outbox entry (spec §9,
 *    "coalesced per row"):
 *    - a new row → `upsert` with every field, base_version 0;
 *    - an edited row → `upsert` with only the fields that really changed,
 *      base_version = the server version the edit was based on;
 *    - a deleted row → `delete` (a tombstone stays: `deleted_at` is set);
 *    - edited again before the push → merged into the same entry, which keeps the
 *      FIRST base_version and gets a fresh mutation id (see [queue]).
 *    This is also why edits are safe the moment they arrive from the editor: the
 *    row and its outbox entry are written in one SQLite transaction.
 *
 * 2. **Rows from the server** ([applyRemote]): a pulled row (or a push answer)
 *    replaces ours; if we still have an unsent change to that row its fields are
 *    laid back on top, so the screen keeps what the person did until the push
 *    lands. No outbox entries are written for these.
 *
 * `version` is the SERVER's counter and is never bumped locally: keeping the last
 * version the server told us means `base_version` honestly says which server
 * state the person was looking at.
 */
class Writer(private val store: NotesStore, private val clock: () -> Instant = Instant::now) {
    private val index = SearchIndexer(store)

    data class Applied(val table: Table, val rowId: String, val changed: Boolean)

    /** Apply local patches in one transaction (all or nothing) and refresh the search index. */
    fun apply(patches: List<RowPatch>): List<Applied> = store.transaction {
        val touched = LinkedHashSet<String>()
        val out = patches.map { applyIn(it, touched) }
        index.reindex(touched)
        out
    }

    fun apply(vararg patches: RowPatch) = apply(patches.toList())

    private fun now() = nowIso(clock)

    /** The value a patch field has on a row (`prop:<id>` reads inside `props`). */
    private fun fieldOf(row: JsonObject, field: String): JsonElement =
        if (field.startsWith(PROP_PREFIX)) row.obj("props")[field.removePrefix(PROP_PREFIX)] ?: JsonNull
        else row[field] ?: JsonNull

    private fun applyIn(p: RowPatch, touched: MutableSet<String>): Applied {
        val table = Table.fromWire(p.table) ?: throw InvalidChange("unknown table ${p.table}")
        if (!isUuid(p.rowId)) throw InvalidChange("row id ${p.rowId} must be a lowercase UUID")
        val current = store.get(table, p.rowId)
        val ts = now()
        val result = when (p.op) {
            "upsert" -> {
                for (k in p.fields.keys) if (!table.accepts(k)) throw InvalidChange("${table.wire} has no field '$k'")
                if (current == null) {
                    // New row: defaults for anything not given.
                    val row = LinkedHashMap<String, JsonElement>()
                    row["id"] = JsonPrimitive(p.rowId)
                    row["version"] = JsonPrimitive(0)
                    row["created_at"] = JsonPrimitive(ts)
                    row["updated_at"] = JsonPrimitive(ts)
                    row["deleted_at"] = JsonNull
                    for ((col, kind) in table.columns) row[col] = normalise(kind, p.fields[col] ?: table.defaultFor(col), table, col)
                    if (table == Table.PAGES) row["props"] = JsonObject(emptyMap())
                    var written = JsonObject(row)
                    written = writeFields(table, written, JsonObject(p.fields.filterKeys { it.startsWith(PROP_PREFIX) }))
                    store.put(table, written)
                    queue(table, p.rowId, "upsert", JsonObject(emptyMap()), 0)
                    Applied(table, p.rowId, true)
                } else {
                    val restoring = !current.isLive
                    if (restoring && !table.editBeatsDelete) throw InvalidChange("${table.wire} ${p.rowId} was deleted")
                    // Keep only the fields whose value really changes.
                    val diff = JsonObject(p.fields.filter { (k, v) -> fieldOf(current, k) != v })
                    if (diff.isEmpty() && !restoring) return Applied(table, p.rowId, false)
                    var row = current.merged(mapOf("updated_at" to JsonPrimitive(ts)))
                    if (restoring) {
                        row = row.merged(mapOf("deleted_at" to JsonNull))
                        if (table == Table.PAGES) restorePageGroup(p.rowId, current.str("deleted_at") ?: "", touched)
                    }
                    store.put(table, writeFields(table, row, diff))
                    queue(table, p.rowId, "upsert", diff, current.long("version") ?: 0)
                    Applied(table, p.rowId, true)
                }
            }
            "delete" -> {
                if (current == null) throw InvalidChange("${table.wire} ${p.rowId} not found")
                if (!current.isLive) return Applied(table, p.rowId, false) // deleting twice is fine
                store.put(table, current.merged(mapOf("deleted_at" to JsonPrimitive(ts), "updated_at" to JsonPrimitive(ts))))
                queue(table, p.rowId, "delete", JsonObject(emptyMap()), current.long("version") ?: 0)
                Applied(table, p.rowId, true)
            }
            else -> throw InvalidChange("unknown op ${p.op}")
        }
        pageOf(table, p.rowId, store.get(table, p.rowId) ?: current)?.let { touched += it }
        return result
    }

    /** Coerce a value into what its column holds (null object/array → empty). */
    private fun normalise(kind: Kind, v: JsonElement, table: Table, col: String): JsonElement = when (kind) {
        Kind.OBJ -> v as? JsonObject ?: JsonObject(emptyMap())
        Kind.ARR -> v as? JsonArray ?: JsonArray(emptyList())
        Kind.TEXT -> if (v is JsonNull) table.defaultFor(col) else v
        Kind.INT -> if (v is JsonNull) table.defaultFor(col) else (v as? JsonPrimitive)?.let { JsonPrimitive(it.longOrNull ?: it.content.toDoubleOrNull()?.let(Math::round) ?: 0) } ?: v
        Kind.OPT_INT -> if (v is JsonNull) v else (v as? JsonPrimitive)?.let { JsonPrimitive(it.longOrNull ?: it.content.toDoubleOrNull()?.let(Math::round) ?: 0) } ?: v
        Kind.BOOL -> if (v is JsonNull) JsonPrimitive(false) else v
        Kind.OPT_TEXT -> v
    }

    /** Write `fields` onto `row`: columns directly, `prop:*` into `props` (null removes the key). */
    private fun writeFields(table: Table, row: JsonObject, fields: JsonObject): JsonObject {
        val out = row.toMutableMap()
        var props: MutableMap<String, JsonElement>? = null
        for ((k, v) in fields) {
            if (k.startsWith(PROP_PREFIX)) {
                if (props == null) props = row.obj("props").toMutableMap()
                val pid = k.removePrefix(PROP_PREFIX)
                if (v is JsonNull) props.remove(pid) else props[pid] = v
                continue
            }
            val kind = table.kind(k) ?: continue
            out[k] = normalise(kind, v, table, k)
        }
        if (props != null) out["props"] = JsonObject(props)
        return JsonObject(out)
    }

    /**
     * Record a local change in the outbox, coalescing with the row's waiting entry.
     *
     * - No entry yet: a new one.
     * - An entry waits: merge into it. Later fields win; a delete replaces an
     *   upsert (nothing else to say about a deleted row); an upsert after a delete
     *   is a restore (edit beats delete). The FIRST base_version is kept. The entry
     *   gets a fresh mutation id: if the old one is already on its way to the
     *   server, its answer must not remove this newer change (see removeOutbox).
     * - A row the server has never seen (base_version 0) always carries every
     *   field, so a create that was edited before any push still arrives whole.
     */
    private fun queue(table: Table, rowId: String, op: String, fields: JsonObject, baseVersion: Long) {
        val existing = store.outboxEntry(table.wire, rowId)
        var merged: JsonObject
        val base: Long
        if (existing == null) {
            merged = fields; base = baseVersion
        } else {
            merged = when {
                op == "delete" -> JsonObject(emptyMap())
                existing.op == "delete" -> fields
                else -> existing.fields.merged(fields)
            }
            base = existing.baseVersion
        }
        if (op == "upsert" && base == 0L) store.get(table, rowId)?.let { merged = wireFields(table, it) }
        store.putOutbox(OutboxEntry(0, newId(), table.wire, rowId, op, merged, base, now()))
    }

    /**
     * Restoring a page locally also brings back what was deleted WITH it (the same
     * `deleted_at` stamp), the rule the server applies too, so Trash → Restore
     * shows the whole page at once even offline. No outbox entries: the server
     * restores the group itself when the page's upsert arrives.
     */
    private fun restorePageGroup(pageId: String, stamp: String, touched: MutableSet<String>) {
        if (stamp.isEmpty()) return
        val groups = listOf(
            Table.BLOCKS to "page_id", Table.PLACEMENTS to "page_id", Table.FAVOURITES to "page_id",
            Table.PAGES to "database_id", Table.PROPERTIES to "database_id", Table.VIEWS to "database_id",
        )
        for ((t, col) in groups) {
            for (r in store.where(t, col, pageId)) {
                if (r.str("deleted_at") == stamp) {
                    store.put(t, r.merged(mapOf("deleted_at" to JsonNull)))
                    if (t == Table.PAGES) touched += r.id
                }
            }
        }
    }

    // -----------------------------------------------------------------------
    // Rows from the server
    // -----------------------------------------------------------------------

    /**
     * Store a full row from the server ("server wins"), then lay our own unsent
     * change to it (if any) back on top. Returns true if anything a reader can
     * see changed. Unknown fields (`change_seq` …) are ignored, missing ones get
     * the default, and `prop:<id>` fields become the page's `props`.
     * Call inside a transaction; pages whose index needs refreshing go in `touched`.
     */
    fun applyRemote(table: Table, row: JsonObject, touched: MutableSet<String>): Boolean {
        val id = row.str("id") ?: throw InvalidChange("${table.wire} row from the server has no id")
        val before = store.get(table, id)
        val ts = now()
        val out = LinkedHashMap<String, JsonElement>()
        out["id"] = JsonPrimitive(id)
        out["version"] = JsonPrimitive(row.long("version") ?: 0)
        out["created_at"] = JsonPrimitive(row.str("created_at") ?: ts)
        out["updated_at"] = JsonPrimitive(row.str("updated_at") ?: ts)
        out["deleted_at"] = row.str("deleted_at")?.let { JsonPrimitive(it) } ?: JsonNull
        for ((col, kind) in table.columns) {
            var v = row[col] ?: table.defaultFor(col)
            if (v is JsonNull && kind != Kind.OPT_TEXT && kind != Kind.OPT_INT) v = table.defaultFor(col)
            out[col] = normalise(kind, v, table, col)
        }
        if (table == Table.PAGES) {
            out["props"] = JsonObject(row.filter { (k, v) -> k.startsWith(PROP_PREFIX) && v !is JsonNull }.mapKeys { it.key.removePrefix(PROP_PREFIX) })
        }
        var stored = JsonObject(out)
        stored = overlayPending(table, id, stored)
        store.put(table, stored)
        val changed = strip(before) != strip(stored)
        if (changed) {
            for (r in listOfNotNull(before, stored)) pageOf(table, id, r)?.let { touched += it }
        }
        return changed
    }

    /** Apply server rows (a pull page or a push answer) and refresh the index; call inside a transaction. */
    fun applyRemoteRows(rows: List<Pair<Table, JsonObject>>): Set<String> {
        val touched = LinkedHashSet<String>()
        val changed = LinkedHashSet<String>()
        for ((t, r) in rows) if (applyRemote(t, r, touched)) changed += "${t.wire}:${r.id}"
        index.reindex(touched)
        return changed
    }

    /** Re-apply this row's unsent outbox entry on top of what the server sent. */
    private fun overlayPending(table: Table, id: String, row: JsonObject): JsonObject {
        val e = store.outboxEntry(table.wire, id) ?: return row
        if (e.op == "delete") {
            return if (row.isLive) row.merged(mapOf("deleted_at" to JsonPrimitive(now()))) else row
        }
        // A waiting upsert on a row the server deleted: for pages/placements/blocks
        // our edit will bring it back (edit beats delete), so show it live already.
        val base = if (table.editBeatsDelete) row.merged(mapOf("deleted_at" to JsonNull)) else row
        return writeFields(table, base, e.fields)
    }

    /** A row without the bookkeeping columns, to tell if anything visible changed. */
    private fun strip(row: JsonObject?): Map<String, JsonElement>? =
        row?.filterKeys { it != "version" && it != "updated_at" && it != "created_at" }

    /** The page whose search entry a write to this row affects. */
    private fun pageOf(table: Table, rowId: String, row: JsonObject?): String? = when (table) {
        Table.PAGES -> rowId
        Table.BLOCKS -> row?.str("page_id")
        else -> null
    }

    companion object {
        /** A row as the server wants it in a new-row mutation: every data field, props flattened. */
        fun wireFields(table: Table, row: JsonObject): JsonObject {
            val out = LinkedHashMap<String, JsonElement>()
            for ((c, _) in table.columns) out[c] = row[c] ?: JsonNull
            if (table == Table.PAGES) for ((k, v) in row.obj("props")) out[PROP_PREFIX + k] = v
            return JsonObject(out)
        }

        private val UUID_RE = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

        /** The server only accepts lowercase hyphenated UUIDs as row ids. */
        fun isUuid(s: String) = UUID_RE.matches(s)
    }
}
