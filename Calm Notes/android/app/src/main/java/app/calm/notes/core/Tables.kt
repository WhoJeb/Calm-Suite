package app.calm.notes.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/*
 * The seven synced tables of spec §2, described ONCE here as data.
 *
 * Why rows are JSON objects and not seven Kotlin data classes: every row travels
 * to and from the server as a JSON object, the editor sends its edits as JSON
 * patches, and the outbox stores JSON patches. Keeping rows as `JsonObject`
 * end to end (like the Mac's Rust core does with serde_json) means one generic
 * write path for all tables instead of seven copies of the same code. The table
 * descriptions below say which fields exist, what kind each one is (so Room can
 * store it in a typed column) and what a new row gets by default.
 *
 * A page's property values (spec §4) live in ONE JSON object `props` on the
 * device; on the wire every value is its own field `prop:<property id>`, so two
 * devices editing different properties of one row never conflict. The writer
 * (Writer.kt) translates between the two.
 */

/** The one Json configuration the app uses (lenient about unknown keys from newer servers). */
val NotesJson = Json { ignoreUnknownKeys = true; explicitNulls = true; encodeDefaults = true }

const val PROP_PREFIX = "prop:"

/** How a column is stored in SQLite and sent as JSON. */
enum class Kind { TEXT, OPT_TEXT, INT, OPT_INT, BOOL, OBJ, ARR }

enum class Table(val wire: String, val columns: List<Pair<String, Kind>>) {
    PAGES(
        "pages",
        listOf(
            "title" to Kind.TEXT, "icon" to Kind.OPT_TEXT, "cover" to Kind.OPT_TEXT, "cover_position" to Kind.INT,
            "database_id" to Kind.OPT_TEXT, "is_database" to Kind.BOOL, "is_template" to Kind.BOOL,
            "template_of" to Kind.OPT_TEXT, "journal_date" to Kind.OPT_TEXT, "full_width" to Kind.BOOL,
            "source" to Kind.TEXT, "ada_unreviewed" to Kind.BOOL,
        ),
    ),
    PLACEMENTS(
        "placements",
        listOf("page_id" to Kind.TEXT, "parent_page_id" to Kind.OPT_TEXT, "position" to Kind.TEXT, "is_home" to Kind.BOOL),
    ),
    BLOCKS(
        "blocks",
        listOf(
            "page_id" to Kind.TEXT, "parent_block_id" to Kind.OPT_TEXT, "position" to Kind.TEXT, "type" to Kind.TEXT,
            "text" to Kind.ARR, "attrs" to Kind.OBJ, "ada_unreviewed" to Kind.BOOL, "conflict_of" to Kind.OPT_TEXT,
        ),
    ),
    PROPERTIES(
        "properties",
        listOf("database_id" to Kind.TEXT, "name" to Kind.TEXT, "type" to Kind.TEXT, "config" to Kind.OBJ, "position" to Kind.TEXT),
    ),
    VIEWS(
        "views",
        listOf("database_id" to Kind.TEXT, "name" to Kind.TEXT, "type" to Kind.TEXT, "config" to Kind.OBJ, "position" to Kind.TEXT),
    ),
    FAVOURITES("favourites", listOf("page_id" to Kind.TEXT, "position" to Kind.TEXT)),
    ASSETS(
        "assets",
        listOf(
            "sha256" to Kind.TEXT, "mime" to Kind.TEXT, "bytes" to Kind.INT, "filename" to Kind.TEXT,
            "width" to Kind.OPT_INT, "height" to Kind.OPT_INT,
        ),
    );

    fun kind(col: String): Kind? = columns.firstOrNull { it.first == col }?.second

    /** "Edit beats delete" (spec §9 rule 3) holds for these; for the others a delete wins. */
    val editBeatsDelete: Boolean get() = this == PAGES || this == PLACEMENTS || this == BLOCKS

    /** Is `field` something a patch may set on this table? */
    fun accepts(field: String): Boolean =
        kind(field) != null || (this == PAGES && field.startsWith(PROP_PREFIX) && field.length > PROP_PREFIX.length)

    /** The value a new row gets for a field nobody gave (matches the server's defaults). */
    fun defaultFor(col: String): JsonElement = when {
        this == PAGES && col == "cover_position" -> JsonPrimitive(50)
        this == PAGES && col == "source" -> JsonPrimitive("android")
        col == "position" -> JsonPrimitive("a0")
        this == BLOCKS && col == "type" -> JsonPrimitive("paragraph")
        this == PROPERTIES && col == "type" -> JsonPrimitive("text")
        this == VIEWS && col == "type" -> JsonPrimitive("table")
        this == ASSETS && col == "mime" -> JsonPrimitive("application/octet-stream")
        else -> when (kind(col)) {
            Kind.TEXT -> JsonPrimitive("")
            Kind.INT -> JsonPrimitive(0)
            Kind.BOOL -> JsonPrimitive(false)
            Kind.OBJ -> JsonObject(emptyMap())
            Kind.ARR -> JsonArray(emptyList())
            else -> JsonNull
        }
    }

    companion object {
        fun fromWire(name: String): Table? = entries.firstOrNull { it.wire == name }
    }
}

// ---------------------------------------------------------------------------
// Small JSON helpers, so the rest of the code reads like plain Kotlin.
// ---------------------------------------------------------------------------

fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
fun JsonObject.bool(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull ?: false
fun JsonObject.obj(key: String): JsonObject = this[key] as? JsonObject ?: JsonObject(emptyMap())
fun JsonObject.arr(key: String): JsonArray = this[key] as? JsonArray ?: JsonArray(emptyList())
val JsonObject.id: String get() = str("id") ?: ""
val JsonObject.isLive: Boolean get() = this["deleted_at"].let { it == null || it is JsonNull }
fun JsonElement?.asString(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
fun JsonElement?.asDouble(): Double? = (this as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

/** Build a JsonObject from Kotlin values (String, Number, Boolean, null, JsonElement, List, Map). */
fun jsonOf(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { (k, v) -> k to toJson(v) })

fun toJson(v: Any?): JsonElement = when (v) {
    null -> JsonNull
    is JsonElement -> v
    is String -> JsonPrimitive(v)
    is Boolean -> JsonPrimitive(v)
    is Number -> JsonPrimitive(v)
    is List<*> -> JsonArray(v.map { toJson(it) })
    is Map<*, *> -> JsonObject(v.entries.associate { (k, x) -> k.toString() to toJson(x) })
    else -> JsonPrimitive(v.toString())
}

fun JsonObject.merged(other: Map<String, JsonElement>): JsonObject = JsonObject(this.toMutableMap().apply { putAll(other) })

fun parseObject(s: String): JsonObject = NotesJson.parseToJsonElement(s) as? JsonObject ?: JsonObject(emptyMap())

/** Now, as the server writes timestamps: ISO UTC with milliseconds and a Z. */
fun nowIso(clock: () -> Instant = Instant::now): String = clock().truncatedTo(ChronoUnit.MILLIS).toString()

/** A new row id: lowercase UUID, which is what the server insists on. */
fun newId(): String = UUID.randomUUID().toString()

/** Rich text (spec §6) of plain words. */
fun richText(text: String): JsonArray =
    if (text.isEmpty()) JsonArray(emptyList()) else JsonArray(listOf(jsonOf("t" to text, "m" to JsonObject(emptyMap()))))

/** Plain text of rich text: the runs' `t` joined; a mention adds the mentioned page's title. */
fun plainText(text: JsonElement?, titleOf: (String) -> String = { "" }): String {
    val runs = text as? JsonArray ?: return (text as? JsonPrimitive)?.contentOrNull ?: ""
    val sb = StringBuilder()
    for (r in runs) {
        val o = r as? JsonObject ?: continue
        val t = o.str("t")
        if (t != null) sb.append(t) else o.obj("mention").str("page_id")?.let { sb.append(titleOf(it)) }
    }
    return sb.toString()
}
