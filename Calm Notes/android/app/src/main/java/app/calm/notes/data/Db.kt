package app.calm.notes.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.room.ColumnInfo
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Room
import androidx.room.RoomDatabase
import app.calm.notes.core.IndexHit
import app.calm.notes.core.Kind
import app.calm.notes.core.NotesJson
import app.calm.notes.core.NotesStore
import app.calm.notes.core.OutboxEntry
import app.calm.notes.core.Table
import app.calm.notes.core.parseObject
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

/*
 * The phone's database (Room on SQLite).
 *
 * The seven synced tables mirror spec §2 column for column, under the same names
 * the sync JSON uses (`pages`, `blocks` … — only the server prefixes its own
 * tables with `notes_`), exactly like the Mac's schema (mac/src-tauri/src/db.rs).
 * The entity classes below exist to DECLARE that schema to Room (it creates the
 * tables, checks them and exports `schemas/…/1.json`). Reading and writing rows
 * goes through [RoomStore] with plain SQL driven by Tables.kt, because rows are
 * JSON objects all the way through (see Tables.kt for why) — one generic path
 * instead of seven hand-written mappings.
 *
 * There are no foreign keys between synced tables on purpose: rows arrive from
 * the server in any order (a block before its page).
 *
 * Local-only tables: `outbox` (spec §9), `kv` (server URL, token, cursor, theme),
 * `asset_uploads` (which files the server is known to have) and `search_index`
 * (FTS4 full-text index for offline search).
 */

@Entity(tableName = "pages", indices = [Index("database_id")])
data class PageEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(defaultValue = "") val title: String,
    val icon: String?,
    val cover: String?,
    @ColumnInfo(name = "cover_position", defaultValue = "50") val coverPosition: Long,
    @ColumnInfo(name = "database_id") val databaseId: String?,
    @ColumnInfo(name = "is_database", defaultValue = "0") val isDatabase: Boolean,
    @ColumnInfo(name = "is_template", defaultValue = "0") val isTemplate: Boolean,
    @ColumnInfo(name = "template_of") val templateOf: String?,
    @ColumnInfo(name = "journal_date") val journalDate: String?,
    /** JSON {property_id: value}; on the wire each is its own `prop:<id>` field. */
    @ColumnInfo(defaultValue = "{}") val props: String,
    @ColumnInfo(name = "full_width", defaultValue = "0") val fullWidth: Boolean,
    @ColumnInfo(defaultValue = "android") val source: String,
    @ColumnInfo(name = "ada_unreviewed", defaultValue = "0") val adaUnreviewed: Boolean,
    @ColumnInfo(defaultValue = "0") val version: Long,
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
    @ColumnInfo(name = "deleted_at") val deletedAt: String?,
)

@Entity(tableName = "placements", indices = [Index("page_id"), Index("parent_page_id")])
data class PlacementEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "page_id") val pageId: String,
    @ColumnInfo(name = "parent_page_id") val parentPageId: String?,
    @ColumnInfo(defaultValue = "a0") val position: String,
    @ColumnInfo(name = "is_home", defaultValue = "0") val isHome: Boolean,
    @ColumnInfo(defaultValue = "0") val version: Long,
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
    @ColumnInfo(name = "deleted_at") val deletedAt: String?,
)

@Entity(tableName = "blocks", indices = [Index("page_id")])
data class BlockEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "page_id") val pageId: String,
    @ColumnInfo(name = "parent_block_id") val parentBlockId: String?,
    @ColumnInfo(defaultValue = "a0") val position: String,
    @ColumnInfo(defaultValue = "paragraph") val type: String,
    /** JSON rich text (spec §6). */
    @ColumnInfo(defaultValue = "[]") val text: String,
    /** JSON object (spec §5). */
    @ColumnInfo(defaultValue = "{}") val attrs: String,
    @ColumnInfo(name = "ada_unreviewed", defaultValue = "0") val adaUnreviewed: Boolean,
    @ColumnInfo(name = "conflict_of") val conflictOf: String?,
    @ColumnInfo(defaultValue = "0") val version: Long,
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
    @ColumnInfo(name = "deleted_at") val deletedAt: String?,
)

@Entity(tableName = "properties", indices = [Index("database_id")])
data class PropertyEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "database_id") val databaseId: String,
    @ColumnInfo(defaultValue = "") val name: String,
    @ColumnInfo(defaultValue = "text") val type: String,
    @ColumnInfo(defaultValue = "{}") val config: String,
    @ColumnInfo(defaultValue = "a0") val position: String,
    @ColumnInfo(defaultValue = "0") val version: Long,
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
    @ColumnInfo(name = "deleted_at") val deletedAt: String?,
)

@Entity(tableName = "views", indices = [Index("database_id")])
data class ViewEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "database_id") val databaseId: String,
    @ColumnInfo(defaultValue = "") val name: String,
    @ColumnInfo(defaultValue = "table") val type: String,
    @ColumnInfo(defaultValue = "{}") val config: String,
    @ColumnInfo(defaultValue = "a0") val position: String,
    @ColumnInfo(defaultValue = "0") val version: Long,
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
    @ColumnInfo(name = "deleted_at") val deletedAt: String?,
)

@Entity(tableName = "favourites", indices = [Index("page_id")])
data class FavouriteEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "page_id") val pageId: String,
    @ColumnInfo(defaultValue = "a0") val position: String,
    @ColumnInfo(defaultValue = "0") val version: Long,
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
    @ColumnInfo(name = "deleted_at") val deletedAt: String?,
)

@Entity(tableName = "assets", indices = [Index("sha256")])
data class AssetEntity(
    @PrimaryKey val id: String,
    val sha256: String,
    @ColumnInfo(defaultValue = "application/octet-stream") val mime: String,
    @ColumnInfo(defaultValue = "0") val bytes: Long,
    @ColumnInfo(defaultValue = "") val filename: String,
    val width: Long?,
    val height: Long?,
    @ColumnInfo(defaultValue = "0") val version: Long,
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
    @ColumnInfo(name = "deleted_at") val deletedAt: String?,
)

/**
 * The outbox: ONE entry per changed row (spec §9), hence the unique (table, row).
 * `seq` keeps first-change order, so a page is pushed before the blocks made on it.
 */
@Entity(tableName = "outbox", indices = [Index(value = ["table_name", "row_id"], unique = true), Index(value = ["mutation_id"], unique = true)])
data class OutboxRow(
    @PrimaryKey(autoGenerate = true) val seq: Long,
    @ColumnInfo(name = "mutation_id") val mutationId: String,
    @ColumnInfo(name = "table_name") val tableName: String,
    @ColumnInfo(name = "row_id") val rowId: String,
    val op: String,
    /** JSON: the changed fields, wire names (prop:<id>). */
    val fields: String,
    @ColumnInfo(name = "base_version") val baseVersion: Long,
    @ColumnInfo(name = "created_at") val createdAt: String,
)

@Entity(tableName = "kv")
data class KeyValue(@PrimaryKey val key: String, val value: String)

@Entity(tableName = "asset_uploads")
data class AssetUpload(@PrimaryKey val sha256: String)

/** Full-text index: one entry per live page (title + body). `page_id` is stored, not searched. */
@Fts4(tokenizer = FtsOptions.TOKENIZER_UNICODE61, notIndexed = ["page_id"])
@Entity(tableName = "search_index")
data class SearchEntry(@ColumnInfo(name = "page_id") val pageId: String, val title: String, val body: String)

@Database(
    entities = [
        PageEntity::class, PlacementEntity::class, BlockEntity::class, PropertyEntity::class, ViewEntity::class,
        FavouriteEntity::class, AssetEntity::class, OutboxRow::class, KeyValue::class, AssetUpload::class, SearchEntry::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class NotesDatabase : RoomDatabase() {
    companion object {
        fun open(context: Context): NotesDatabase =
            Room.databaseBuilder(context, NotesDatabase::class.java, "calm-notes.db").build()
    }
}

/**
 * The phone's [NotesStore]: Room tables, plain SQL generated from the table
 * descriptions in Tables.kt. One SQLite transaction per writer call, so a row
 * and its outbox entry are always saved together.
 */
class RoomStore(private val db: NotesDatabase) : NotesStore {
    private val sql get() = db.openHelper.writableDatabase

    override fun <T> transaction(block: () -> T): T = db.runInTransaction<T> { block() }

    // ---- rows

    private fun read(c: Cursor, table: Table): JsonObject {
        val out = LinkedHashMap<String, JsonElement>()
        fun text(col: String) = c.getColumnIndex(col).let { if (it < 0 || c.isNull(it)) null else c.getString(it) }
        fun long(col: String) = c.getColumnIndex(col).let { if (it < 0 || c.isNull(it)) null else c.getLong(it) }
        out["id"] = JsonPrimitive(text("id"))
        out["version"] = JsonPrimitive(long("version") ?: 0)
        out["created_at"] = JsonPrimitive(text("created_at") ?: "")
        out["updated_at"] = JsonPrimitive(text("updated_at") ?: "")
        out["deleted_at"] = text("deleted_at")?.let(::JsonPrimitive) ?: JsonNull
        for ((col, kind) in table.columns) {
            out[col] = when (kind) {
                Kind.TEXT -> JsonPrimitive(text(col) ?: "")
                Kind.OPT_TEXT -> text(col)?.let(::JsonPrimitive) ?: JsonNull
                Kind.INT -> JsonPrimitive(long(col) ?: 0)
                Kind.OPT_INT -> long(col)?.let(::JsonPrimitive) ?: JsonNull
                Kind.BOOL -> JsonPrimitive((long(col) ?: 0) != 0L)
                Kind.OBJ, Kind.ARR -> text(col)?.let { runCatching { NotesJson.parseToJsonElement(it) }.getOrNull() } ?: table.defaultFor(col)
            }
        }
        if (table == Table.PAGES) out["props"] = text("props")?.let(::parseObject) ?: JsonObject(emptyMap())
        return JsonObject(out)
    }

    private fun rows(table: Table, where: String, args: Array<Any?>): List<JsonObject> =
        sql.query("SELECT * FROM ${table.wire} WHERE $where", args).use { c ->
            val out = ArrayList<JsonObject>(c.count)
            while (c.moveToNext()) out += read(c, table)
            out
        }

    override fun get(table: Table, id: String) = rows(table, "id = ?", arrayOf(id)).firstOrNull()
    override fun all(table: Table) = rows(table, "1 = 1", emptyArray())
    override fun blocksOf(pageId: String) = rows(Table.BLOCKS, "page_id = ?", arrayOf(pageId))
    override fun where(table: Table, column: String, value: String): List<JsonObject> {
        require(column == "id" || table.kind(column) != null) { "unknown column $column" }
        return rows(table, "\"$column\" = ?", arrayOf(value))
    }

    override fun put(table: Table, row: JsonObject) {
        val v = ContentValues()
        fun prim(e: JsonElement?) = e as? JsonPrimitive
        v.put("id", prim(row["id"])?.content)
        v.put("version", prim(row["version"])?.longOrNull ?: 0)
        v.put("created_at", prim(row["created_at"])?.content ?: "")
        v.put("updated_at", prim(row["updated_at"])?.content ?: "")
        v.put("deleted_at", (row["deleted_at"] as? JsonPrimitive)?.takeIf { it.isString }?.content)
        for ((col, kind) in table.columns) {
            val e = row[col]
            when (kind) {
                Kind.TEXT -> v.put(col, prim(e)?.takeIf { it !is JsonNull }?.content ?: "")
                Kind.OPT_TEXT -> v.put(col, prim(e)?.takeIf { it.isString }?.content)
                Kind.INT -> v.put(col, prim(e)?.longOrNull ?: prim(e)?.content?.toDoubleOrNull()?.toLong() ?: 0L)
                Kind.OPT_INT -> v.put(col, prim(e)?.longOrNull)
                Kind.BOOL -> v.put(col, if (prim(e)?.booleanOrNull == true) 1 else 0)
                Kind.OBJ, Kind.ARR -> v.put(col, (e ?: table.defaultFor(col)).toString())
            }
        }
        if (table == Table.PAGES) v.put("props", (row["props"] as? JsonObject ?: JsonObject(emptyMap())).toString())
        sql.insert(table.wire, SQLiteDatabase.CONFLICT_REPLACE, v)
    }

    // ---- outbox

    private fun entry(c: Cursor) = OutboxEntry(
        seq = c.getLong(c.getColumnIndexOrThrow("seq")),
        mutationId = c.getString(c.getColumnIndexOrThrow("mutation_id")),
        table = c.getString(c.getColumnIndexOrThrow("table_name")),
        rowId = c.getString(c.getColumnIndexOrThrow("row_id")),
        op = c.getString(c.getColumnIndexOrThrow("op")),
        fields = parseObject(c.getString(c.getColumnIndexOrThrow("fields"))),
        baseVersion = c.getLong(c.getColumnIndexOrThrow("base_version")),
        createdAt = c.getString(c.getColumnIndexOrThrow("created_at")),
    )

    private fun entries(where: String, args: Array<Any?>, limit: Int): List<OutboxEntry> =
        sql.query("SELECT * FROM outbox WHERE $where ORDER BY seq LIMIT $limit", args).use { c ->
            val out = ArrayList<OutboxEntry>()
            while (c.moveToNext()) out += entry(c)
            out
        }

    override fun outboxEntry(table: String, rowId: String) = entries("table_name = ? AND row_id = ?", arrayOf(table, rowId), 1).firstOrNull()

    override fun putOutbox(entry: OutboxEntry) {
        // Keep the row's place in line (its seq) when an entry is coalesced.
        sql.execSQL(
            """INSERT INTO outbox (mutation_id, table_name, row_id, op, fields, base_version, created_at)
               VALUES (?, ?, ?, ?, ?, ?, ?)
               ON CONFLICT(table_name, row_id) DO UPDATE SET
                 mutation_id = excluded.mutation_id, op = excluded.op, fields = excluded.fields, base_version = excluded.base_version""",
            arrayOf(entry.mutationId, entry.table, entry.rowId, entry.op, entry.fields.toString(), entry.baseVersion, entry.createdAt),
        )
    }

    override fun removeOutbox(mutationId: String): Boolean = sql.delete("outbox", "mutation_id = ?", arrayOf(mutationId)) > 0
    override fun pendingOutbox(limit: Int) = entries("1 = 1", emptyArray(), limit)
    override fun outboxCount(): Int = sql.query("SELECT COUNT(*) FROM outbox").use { it.moveToFirst(); it.getInt(0) }

    // ---- key/value

    override fun getValue(key: String): String? = sql.query("SELECT value FROM kv WHERE `key` = ?", arrayOf(key)).use { if (it.moveToFirst()) it.getString(0) else null }
    override fun setValue(key: String, value: String?) {
        if (value == null) sql.delete("kv", "`key` = ?", arrayOf(key))
        else sql.insert("kv", SQLiteDatabase.CONFLICT_REPLACE, ContentValues().apply { put("key", key); put("value", value) })
    }

    // ---- assets the server has

    override fun assetUploaded(sha256: String) = sql.query("SELECT 1 FROM asset_uploads WHERE sha256 = ?", arrayOf(sha256)).use { it.moveToFirst() }
    override fun markAssetUploaded(sha256: String) {
        sql.insert("asset_uploads", SQLiteDatabase.CONFLICT_IGNORE, ContentValues().apply { put("sha256", sha256) })
    }
    override fun forgetAssetUploads() { sql.delete("asset_uploads", null, null) }

    // ---- search

    override fun index(pageId: String, title: String, body: String) {
        unindex(pageId)
        sql.insert("search_index", SQLiteDatabase.CONFLICT_NONE, ContentValues().apply { put("page_id", pageId); put("title", title); put("body", body) })
    }

    override fun unindex(pageId: String) { sql.delete("search_index", "page_id = ?", arrayOf(pageId)) }

    override fun searchIndex(words: List<String>, limit: Int): List<IndexHit> {
        if (words.isEmpty()) return emptyList()
        // Every word as a prefix ("gard*"). Words keep only letters and digits and
        // are lower-cased: FTS operators (AND, OR, NOT, NEAR) are upper-case only,
        // so a search for "and" is a word, not an operator. (A quoted phrase with a
        // column filter, title:"gard*", is not accepted by every SQLite build.)
        val clean = words.map { w -> w.filter { it.isLetterOrDigit() }.lowercase() }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) return emptyList()
        val any = clean.joinToString(" ") { "$it*" }
        val inTitle = clean.joinToString(" ") { "title:$it*" }
        fun ids(q: String) = sql.query("SELECT page_id FROM search_index WHERE search_index MATCH ? LIMIT $limit", arrayOf(q)).use { c ->
            val out = ArrayList<String>(); while (c.moveToNext()) out += c.getString(0); out
        }
        val titles = runCatching { ids(inTitle) }.getOrDefault(emptyList())
        val all = runCatching { ids(any) }.getOrDefault(emptyList())
        return titles.map { IndexHit(it, true) } + all.filter { it !in titles }.map { IndexHit(it, false) }
    }
}
