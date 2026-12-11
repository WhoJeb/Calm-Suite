package app.calm.notes.core

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/*
 * What a database view shows, worked out without any UI: the board's columns,
 * and the items the calendar / timeline components draw. A port of the Mac's
 * src/lib/views.ts and the editor's dates.ts (daySpan, rescheduleDate), so a
 * board or a calendar looks the same on both clients.
 */

/** One board column: option id ("true"/"false" for a checkbox; "" = no value), its option, its rows. */
data class Group(val key: String, val label: String, val option: SelectOption?, val rows: List<JsonObject>)

/** An item for `window.calmViews.createCalendarView` (editor src/calendar.ts). */
data class CalendarItem(val id: String, val title: String, val start: String, val end: String?, val time: String?, val glyph: String?, val ada: Boolean) {
    fun toJson() = jsonOf("id" to id, "title" to title, "start" to start, "end" to end, "time" to time, "glyph" to glyph, "ada" to ada)
}

/** An item for `createTimelineView` (dateless rows have start = end = null). */
data class TimelineItem(val id: String, val title: String, val start: String?, val end: String?, val glyph: String?, val ada: Boolean) {
    fun toJson() = jsonOf("id" to id, "title" to title, "start" to start, "end" to end, "glyph" to glyph, "ada" to ada)
}

object Views {
    private fun pick(props: List<PropertyDef>, id: String?) = id?.let { i -> props.firstOrNull { it.id == i } }

    /** Which property splits a board: the view's choice, else the first status, else the first select. */
    fun boardProperty(props: List<PropertyDef>, config: JsonObject): PropertyDef? =
        pick(props, config.str("board_property")) ?: pick(props, config.str("group_by"))
            ?: props.firstOrNull { it.type == "status" } ?: props.firstOrNull { it.type == "select" }

    /**
     * Rows split by a property's value, groups in option order, "No <name>" last.
     * Every option gets a column even when empty (something to move a card into);
     * the "No …" column only when it has rows. A deleted option counts as empty.
     */
    fun groupRows(rows: List<JsonObject>, prop: PropertyDef): List<Group> {
        if (prop.type == "checkbox") {
            val (on, off) = rows.partition { (it.obj("props")[prop.id] as? JsonPrimitive)?.booleanOrNull == true }
            return listOf(Group("true", "Checked", null, on), Group("false", "Unchecked", null, off))
        }
        val buckets = LinkedHashMap<String, MutableList<JsonObject>>()
        prop.options.forEach { buckets[it.id] = ArrayList() }
        val none = ArrayList<JsonObject>()
        for (r in rows) {
            val v = r.obj("props")[prop.id].asString()
            (if (v != null) buckets[v] else null)?.add(r) ?: none.add(r)
        }
        val out = prop.options.map { o -> Group(o.id, o.name, o, buckets[o.id]!!) }
        return if (none.isEmpty()) out else out + Group("", "No ${prop.name}", null, none)
    }

    /** The value that puts a row into a column (null clears it). */
    fun valueForGroup(prop: PropertyDef, key: String): JsonElement? = when {
        prop.type == "checkbox" -> JsonPrimitive(key == "true")
        key.isEmpty() -> null
        else -> JsonPrimitive(key)
    }

    fun dateProperty(props: List<PropertyDef>, config: JsonObject): PropertyDef? =
        props.firstOrNull { it.id == config.str("date_property") && it.type == "date" } ?: props.firstOrNull { it.type == "date" }

    fun endProperty(props: List<PropertyDef>, config: JsonObject): PropertyDef? =
        config.str("end_property")?.let { id -> props.firstOrNull { it.id == id && it.type == "date" } }

    private fun isDay(s: String?) = s != null && s.length >= 10 && Regex("""\d{4}-\d{2}-\d{2}""").matches(s.take(10))

    /** A date value's first and last day (end defaults to start), or null when empty. */
    fun daySpan(value: JsonElement?): Pair<String, String>? {
        val v = value as? JsonObject ?: return null
        val start = v.str("start")?.takeIf(::isDay)?.take(10) ?: return null
        val end = v.str("end")?.takeIf(::isDay)?.take(10) ?: start
        return if (end < start) start to start else start to end
    }

    private fun timePart(s: String?) = if (s != null && s.length > 10) s.substring(10) else ""

    /** A date value moved to new days, keeping its times of day and its zone. */
    fun rescheduleDate(old: JsonElement?, startDay: String, endDay: String?): JsonObject {
        val v = old as? JsonObject ?: JsonObject(emptyMap())
        val startTime = timePart(v.str("start"))
        val endTime = timePart(v.str("end")).ifEmpty { if (v.str("end") != null) "" else startTime }
        val hadEnd = isDay(v.str("end"))
        val end = if (endDay != null && (hadEnd || endDay != startDay)) endDay + endTime else null
        return jsonOf("start" to startDay + startTime, "end" to end, "tz" to v.str("tz"))
    }

    /** A row's mark on a calendar or a timeline: its status (else select) option's glyph. */
    private fun glyphOf(row: JsonObject, props: List<PropertyDef>): String? {
        val p = props.firstOrNull { it.type == "status" } ?: props.firstOrNull { it.type == "select" } ?: return null
        val v = row.obj("props")[p.id].asString()
        return p.options.firstOrNull { it.id == v }?.glyph
    }

    /** Rows with a date as calendar chips (a calendar uses the date's own span; the end property is ignored). */
    fun calendarItems(rows: List<JsonObject>, props: List<PropertyDef>, config: JsonObject): List<CalendarItem> {
        val dp = dateProperty(props, config) ?: return emptyList()
        return rows.mapNotNull { r ->
            val v = r.obj("props")[dp.id]
            val (start, end) = daySpan(v) ?: return@mapNotNull null
            val s = (v as JsonObject).str("start") ?: ""
            CalendarItem(r.id, r.str("title") ?: "", start, if (end > start) end else null,
                if (s.length > 10) s.substring(11, minOf(16, s.length)) else null, glyphOf(r, props), r.bool("ada_unreviewed"))
        }
    }

    /** Every row as a timeline bar (dateless rows get an empty track). */
    fun timelineItems(rows: List<JsonObject>, props: List<PropertyDef>, config: JsonObject): List<TimelineItem> {
        val dp = dateProperty(props, config)
        val ep = endProperty(props, config)
        return rows.map { r ->
            val span = dp?.let { daySpan(r.obj("props")[it.id]) }
            var end = span?.second
            if (span != null && ep != null) {
                val e = daySpan(r.obj("props")[ep.id])
                end = if (e != null && e.first >= span.first) e.first else span.first
            }
            TimelineItem(r.id, r.str("title") ?: "", span?.first, end, glyphOf(r, props), r.bool("ada_unreviewed"))
        }
    }

    /**
     * The new property values for "this row now runs from start to end" (property id → value).
     * With an end property the end goes there and the start becomes a single day.
     */
    fun dateValues(row: JsonObject, props: List<PropertyDef>, config: JsonObject, start: String, end: String?): Map<String, JsonElement> {
        val dp = dateProperty(props, config) ?: return emptyMap()
        val ep = endProperty(props, config)
        val values = row.obj("props")
        if (ep != null) {
            val out = linkedMapOf<String, JsonElement>(dp.id to rescheduleDate(values[dp.id], start, null))
            if (end != null) out[ep.id] = rescheduleDate(values[ep.id], end, null)
            return out
        }
        return mapOf(dp.id to rescheduleDate(values[dp.id], start, end))
    }
}
