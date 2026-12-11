package app.calm.notes.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/*
 * Database view queries: filters and sorts (spec §7), in Kotlin.
 *
 * A port of the editor package's `query.ts` (used by the Mac's views). The
 * server does the same in Python for Ada. All of them must agree on every case
 * in `shared/test-vectors/query.json` (its header is the rulebook;
 * QueryVectorsTest runs them), otherwise a view would show different rows on
 * the phone and on the Mac.
 *
 * The main idea: turn each property value into a small comparable form first
 * (plain text, a number, an option index, a day string …) with ONE notion of
 * empty, and then every filter op and sort key works on that form.
 */

/** A row of the `properties` table (spec §2/§4). */
data class PropertyDef(val id: String, val name: String, val type: String, val config: JsonObject) {
    val options: List<SelectOption>
        get() = config.arr("options").mapNotNull { o ->
            (o as? JsonObject)?.let { SelectOption(it.str("id") ?: return@mapNotNull null, it.str("name") ?: "", it.str("colour"), it.str("glyph")) }
        }

    companion object {
        fun from(row: JsonObject) = PropertyDef(row.id, row.str("name") ?: "", row.str("type") ?: "text", row.obj("config"))
    }
}

data class SelectOption(val id: String, val name: String, val colour: String?, val glyph: String?)

/** A database row as views see it: a page with props keyed by property id. */
data class QueryRow(val id: String, val title: String, val createdAt: String, val updatedAt: String, val props: JsonObject) {
    companion object {
        fun from(page: JsonObject) = QueryRow(page.id, page.str("title") ?: "", page.str("created_at") ?: "", page.str("updated_at") ?: "", page.obj("props"))
    }
}

data class SortSpec(val property: String, val direction: String)

class QueryContext(
    /** Local date "YYYY-MM-DD" (for relative filters and formulas). */
    val today: String,
    /** Local wall clock "YYYY-MM-DDTHH:MM" for now(); defaults to today 00:00. */
    val now: String = "${today}T00:00",
    val zone: ZoneId = ZoneId.systemDefault(),
    /** Page title by id, for relation values in formulas. */
    val titleOf: (String) -> String = { "" },
    /** Value of a rollup (needs other databases, so the caller computes it). */
    val rollup: ((QueryRow, PropertyDef) -> Any?)? = null,
)

object Query {
    private val LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")

    /** A UTC timestamp "…Z" as local "YYYY-MM-DDTHH:MM" in `zone` ("" if unreadable). */
    fun localDateTime(utc: String, zone: ZoneId): String =
        runCatching { Instant.parse(utc).atZone(zone).format(LOCAL) }.getOrDefault("")

    private fun textOf(v: JsonElement?): String = when (v) {
        is JsonPrimitive -> if (v.isString) v.content else ""
        is JsonArray -> plainText(v)
        else -> ""
    }

    private fun idsOf(v: JsonElement?): List<String> = (v as? JsonArray)?.mapNotNull { it.asString() } ?: emptyList()

    /**
     * Property values converted to formula values (spec §8): select/status → the
     * option name, multi_select → names joined with ", ", etc. Used by
     * prop("Name") and to filter/sort formula columns.
     */
    class RowValues(private val properties: List<PropertyDef>, private val row: QueryRow, private val ctx: QueryContext) : PropLookup {
        private val byName = properties.associateBy { it.name }
        private val cache = HashMap<String, Any?>()
        private val evaluating = HashSet<String>()

        override fun has(name: String) = byName.containsKey(name)
        override fun get(name: String): Any? = byName[name]?.let { formulaValue(it) }

        fun formulaValue(p: PropertyDef): Any? {
            val raw = row.props[p.id]
            return when (p.type) {
                "title" -> row.title.ifEmpty { null }
                "text", "url", "email", "phone" -> textOf(raw).ifEmpty { null }
                "number" -> raw.asDouble()
                "select", "status" -> p.options.firstOrNull { it.id == raw.asString() }?.name
                "multi_select" -> idsOf(raw).mapNotNull { id -> p.options.firstOrNull { it.id == id }?.name }.joinToString(", ").ifEmpty { null }
                "relation" -> idsOf(raw).joinToString(", ") { ctx.titleOf(it) }.ifEmpty { null }
                "checkbox" -> (raw as? JsonPrimitive)?.booleanOrNull == true
                "date" -> (raw as? JsonObject)?.str("start")?.let { DateValue.parse(it) }
                "created_time" -> DateValue.parse(localDateTime(row.createdAt, ctx.zone))
                "last_edited_time" -> DateValue.parse(localDateTime(row.updatedAt, ctx.zone))
                "rollup" -> ctx.rollup?.invoke(row, p)
                "formula" -> {
                    if (cache.containsKey(p.id)) return cache[p.id]
                    // A formula that (indirectly) refers to itself is an error, not a hang.
                    if (p.id in evaluating) throw FormulaCycle()
                    evaluating += p.id
                    try {
                        val v = Formula.evaluate(p.config.str("expression") ?: "", FormulaContext(this, ctx.now, ctx.today))
                        cache[p.id] = v
                        v
                    } finally {
                        evaluating -= p.id
                    }
                }
                else -> null
            }
        }
    }

    // ---------------------------------------------------------------- filtering

    private val NO_VALUE_OPS = setOf("is_empty", "is_not_empty")
    private val NUMBER_OPS = setOf("=", "!=", ">", ">=", "<", "<=")
    private val DATE_OPS = setOf("before", "after", "on_or_before", "on_or_after")

    private fun addDays(day: String, n: Long) = LocalDate.parse(day).plusDays(n).toString()

    /** A filter date value → an inclusive day range [lo, hi]. */
    fun dayRange(value: JsonElement?, today: String): Pair<String, String>? {
        value.asString()?.let { s ->
            val day = s.take(10)
            return if (DateValue.parse(day) != null) day to day else null
        }
        val rel = (value as? JsonObject)?.str("relative") ?: return null
        val t = LocalDate.parse(today)
        val monday = addDays(today, -(t.dayOfWeek.value - 1).toLong())
        return when (rel) {
            "today" -> today to today
            "tomorrow" -> addDays(today, 1).let { it to it }
            "yesterday" -> addDays(today, -1).let { it to it }
            "this_week" -> monday to addDays(monday, 6)
            "next_week" -> addDays(monday, 7) to addDays(monday, 13)
            "past_7_days" -> addDays(today, -6) to today
            "next_7_days" -> today to addDays(today, 6)
            "this_month" -> t.withDayOfMonth(1).toString() to t.withDayOfMonth(t.lengthOfMonth()).toString()
            else -> null
        }
    }

    private fun matchDay(day: String?, op: String, value: JsonElement?, today: String): Boolean {
        if (op == "is_empty") return day == null
        if (op == "is_not_empty") return day != null
        val range = dayRange(value, today)
        if (range == null || day == null) return false // empty dates match none of these
        val (lo, hi) = range
        return when (op) {
            "is" -> lo <= day && day <= hi
            "before" -> day < lo
            "after" -> day > hi
            "on_or_before" -> day <= hi
            "on_or_after" -> day >= lo
            else -> false
        }
    }

    private fun valueString(v: JsonElement?): String = when (v) {
        null, JsonNull -> ""
        is JsonPrimitive -> v.content
        else -> v.toString()
    }

    private fun matchText(text: String, op: String, value: JsonElement?): Boolean {
        val v = text.lowercase()
        val q = valueString(value).lowercase()
        return when (op) {
            "is" -> v == q
            "is_not" -> v != q // matches empty values too
            "contains" -> v.contains(q)
            "does_not_contain" -> !v.contains(q)
            "starts_with" -> v.startsWith(q)
            "ends_with" -> v.endsWith(q)
            "is_empty" -> v.isEmpty()
            "is_not_empty" -> v.isNotEmpty()
            else -> true // unknown op: ignore the condition
        }
    }

    private fun matchNumber(n: Double?, op: String, value: JsonElement?): Boolean {
        if (op == "is_empty") return n == null
        if (op == "is_not_empty") return n != null
        val q = (value as? JsonPrimitive)?.let { it.doubleOrNull ?: it.content.toDoubleOrNull() } ?: Double.NaN
        if (n == null) return op == "!=" // empty only matches !=
        return when (op) {
            "=" -> n == q
            "!=" -> n != q
            ">" -> n > q
            ">=" -> n >= q
            "<" -> n < q
            "<=" -> n <= q
            else -> true
        }
    }

    private fun isMissing(v: JsonElement?) = v == null || v is JsonNull || (v is JsonPrimitive && v.isString && v.content.isEmpty())

    private fun matchCondition(cond: JsonObject, row: QueryRow, byId: Map<String, PropertyDef>, properties: List<PropertyDef>, ctx: QueryContext): Boolean {
        val propId = cond.str("property") ?: return true
        val p = if (propId == "title") properties.firstOrNull { it.type == "title" } else byId[propId]
        if (p == null) return true // unknown (deleted) property: ignored
        val op = cond.str("op") ?: return true
        val value = cond["value"]
        // A condition still waiting for its value is ignored (the person is typing).
        if (op !in NO_VALUE_OPS && isMissing(value)) return true

        val raw = row.props[p.id]
        return when (p.type) {
            "title" -> matchText(row.title, op, value)
            "text", "url", "email", "phone" -> matchText(textOf(raw), op, value)
            "number" -> matchNumber(raw.asDouble(), op, value)
            "select", "status" -> {
                // A dangling id (deleted option) counts as empty.
                val id = raw.asString()?.takeIf { r -> p.options.any { it.id == r } }
                when (op) {
                    "is" -> id == value.asString()
                    "is_not" -> id != value.asString()
                    "is_empty" -> id == null
                    "is_not_empty" -> id != null
                    "in_group" -> id != null && p.config.obj("groups").arr(valueString(value)).any { it.asString() == id }
                    else -> true
                }
            }
            "multi_select", "relation" -> {
                var ids = idsOf(raw)
                if (p.type == "multi_select") ids = ids.filter { i -> p.options.any { it.id == i } }
                when (op) {
                    "contains" -> value.asString() in ids
                    "does_not_contain" -> value.asString() !in ids
                    "is_empty" -> ids.isEmpty()
                    "is_not_empty" -> ids.isNotEmpty()
                    else -> true
                }
            }
            "checkbox" -> when (op) {
                "is" -> ((raw as? JsonPrimitive)?.booleanOrNull == true) == ((value as? JsonPrimitive)?.booleanOrNull == true)
                "is_empty" -> false // a checkbox is never empty
                else -> true
            }
            "date" -> matchDay((raw as? JsonObject)?.str("start")?.take(10), op, value, ctx.today)
            "created_time", "last_edited_time" -> {
                val utc = if (p.type == "created_time") row.createdAt else row.updatedAt
                matchDay(localDateTime(utc, ctx.zone).take(10).ifEmpty { null }, op, value, ctx.today)
            }
            "formula", "rollup" -> matchFormulaValue(RowValues(properties, row, ctx).let { rv -> runCatching { rv.formulaValue(p) }.getOrNull() }, op, value, ctx)
            else -> true
        }
    }

    /** Formula columns filter by their result's type. */
    private fun matchFormulaValue(v: Any?, op: String, value: JsonElement?, ctx: QueryContext): Boolean {
        if (op in NUMBER_OPS) return matchNumber(v as? Double, op, value)
        if (v is DateValue || op in DATE_OPS) return matchDay((v as? DateValue)?.toString()?.take(10), op, value, ctx.today)
        val b = (value as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
        if (v is Boolean && op == "is" && b != null) return v == b
        return matchText(Formula.toText(v), op, value)
    }

    private fun matchNode(node: JsonElement, row: QueryRow, byId: Map<String, PropertyDef>, properties: List<PropertyDef>, ctx: QueryContext): Boolean {
        val o = node as? JsonObject ?: return true
        (o["and"] as? JsonArray)?.let { list -> return list.all { matchNode(it, row, byId, properties, ctx) } }
        (o["or"] as? JsonArray)?.let { list ->
            if (list.isEmpty()) return true // an empty group matches everything
            return list.any { matchNode(it, row, byId, properties, ctx) }
        }
        return matchCondition(o, row, byId, properties, ctx)
    }

    /** Does `row` pass `filter`? A null filter passes everything. */
    fun matches(filter: JsonElement?, row: QueryRow, properties: List<PropertyDef>, ctx: QueryContext): Boolean {
        if (filter == null || filter is JsonNull) return true
        return matchNode(filter, row, properties.associateBy { it.id }, properties, ctx)
    }

    // ---------------------------------------------------------------- sorting

    /** A sort key: null = empty (always last), else a Double or a String. `UNSORTABLE` = ignore this sort. */
    private object Unsortable

    private fun sortKey(row: QueryRow, property: String, properties: List<PropertyDef>, ctx: QueryContext): Any? {
        if (property == "created_time") return row.createdAt
        if (property == "last_edited_time") return row.updatedAt
        val p = (if (property == "title") properties.firstOrNull { it.type == "title" } else properties.firstOrNull { it.id == property })
            ?: return Unsortable
        val raw = row.props[p.id]
        return when (p.type) {
            "title" -> row.title.ifEmpty { null }?.lowercase()
            "text", "url", "email", "phone" -> textOf(raw).ifEmpty { null }?.lowercase()
            "number" -> raw.asDouble()
            "select", "status" -> p.options.indexOfFirst { it.id == raw.asString() }.takeIf { it >= 0 }?.toDouble()
            "date" -> (raw as? JsonObject)?.str("start")
            "checkbox" -> if ((raw as? JsonPrimitive)?.booleanOrNull == true) 1.0 else 0.0
            "created_time" -> row.createdAt
            "last_edited_time" -> row.updatedAt
            "formula" -> when (val v = runCatching { RowValues(properties, row, ctx).formulaValue(p) }.getOrNull()) {
                null, "" -> null
                is Double -> v
                is Boolean -> if (v) 1.0 else 0.0
                is DateValue -> v.toString()
                else -> v.toString().lowercase()
            }
            else -> Unsortable // multi_select, relation, rollup: sorting by these is ignored
        }
    }

    private fun compareKeys(a: Any, b: Any): Int =
        if (a is Double && b is Double) (if (a < b) -1 else if (a > b) 1 else 0)
        else Formula.compareText(a.toString(), b.toString())

    /** Filter, then sort; the matching rows in view order. */
    fun rows(rows: List<QueryRow>, properties: List<PropertyDef>, filter: JsonElement?, sorts: List<SortSpec>, ctx: QueryContext): List<QueryRow> {
        val kept = rows.filter { matches(filter, it, properties, ctx) }
        val active = sorts.filter { s -> kept.isEmpty() || sortKey(kept[0], s.property, properties, ctx) !== Unsortable }
        // Work out every key once, not once per comparison.
        val keyed = kept.map { row -> row to active.map { s -> sortKey(row, s.property, properties, ctx).takeIf { it !== Unsortable } } }
        return keyed.sortedWith { x, y ->
            for (i in active.indices) {
                val a = x.second[i]
                val b = y.second[i]
                if (a == null && b == null) continue
                if (a == null) return@sortedWith 1 // empty last, whatever the direction
                if (b == null) return@sortedWith -1
                val c = compareKeys(a, b)
                if (c != 0) return@sortedWith if (active[i].direction == "desc") -c else c
            }
            // Final tie-break, always ascending: created_at, then id.
            Formula.compareText(x.first.createdAt, y.first.createdAt).takeIf { it != 0 } ?: Formula.compareText(x.first.id, y.first.id)
        }.map { it.first }
    }

    fun sortsOf(config: JsonObject): List<SortSpec> = config.arr("sorts").mapNotNull { s ->
        (s as? JsonObject)?.let { SortSpec(it.str("property") ?: return@mapNotNull null, it.str("direction") ?: "asc") }
    }
}
