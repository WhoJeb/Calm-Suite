package app.calm.calendar.core

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Local data model. Every synced entity mirrors the wire entity in
 * docs/sync-protocol.md: the same field names (snake_case on the wire), plus
 * metadata ([Meta]) and a few local-only columns (calendar `hidden`, `seeded`).
 *
 * Each row knows how to turn its synced fields into a JSON object ([SyncRow.fields])
 * and how to take (partial) fields back ([SyncRow.applyFields]); the writer
 * diffs those objects to build outbox mutations holding only changed fields.
 */

val CalmJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}

enum class EntityKind(val wire: String) {
    CALENDAR("calendar"), LABEL("label"), EVENT("event"), OVERRIDE("override");

    companion object {
        fun fromWire(s: String): EntityKind? = entries.firstOrNull { it.wire == s }
    }
}

@Serializable
data class Reminder(
    @SerialName("minutes_before") val minutesBefore: Int? = null,
    @SerialName("days_before") val daysBefore: Int? = null,
    val at: String? = null,
) : Comparable<Reminder> {
    override fun compareTo(other: Reminder): Int =
        compareValuesBy(this, other, { it.minutesBefore ?: -1 }, { it.daysBefore ?: -1 }, { it.at ?: "" })

    fun label(): String = when {
        minutesBefore != null -> when {
            minutesBefore == 0 -> "At start"
            minutesBefore % 1440 == 0 -> "${minutesBefore / 1440} day${if (minutesBefore / 1440 == 1) "" else "s"} before"
            minutesBefore % 60 == 0 -> "${minutesBefore / 60} hour${if (minutesBefore / 60 == 1) "" else "s"} before"
            else -> "$minutesBefore min before"
        }
        daysBefore != null -> when (daysBefore) {
            0 -> "On the day at ${at ?: "09:00"}"
            1 -> "Day before at ${at ?: "09:00"}"
            else -> "$daysBefore days before at ${at ?: "09:00"}"
        }
        else -> "Reminder"
    }
}

@Serializable
data class Attendee(val name: String = "", val email: String = "")

/** Metadata on every synced row. `seeded` is local-only. */
data class Meta(
    val version: Long = 0,
    @ColumnInfo(name = "created_at") val createdAt: String = "",
    @ColumnInfo(name = "updated_at") val updatedAt: String = "",
    @ColumnInfo(name = "deleted_at") val deletedAt: String? = null,
    val seeded: Boolean = false,
)

sealed interface SyncRow {
    val id: String
    val meta: Meta
    fun kind(): EntityKind
    fun withMeta(m: Meta): SyncRow
    /** All synced fields (no metadata, no local-only columns). */
    fun fields(): JsonObject
    /** A copy with the given (possibly partial) synced fields applied. */
    fun applyFields(f: JsonObject): SyncRow
    fun isLive(): Boolean = meta.deletedAt == null
}

// ---------------------------------------------------------------------------
// JSON helpers
// ---------------------------------------------------------------------------

internal fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { this !is JsonNull }?.contentOrNull
internal fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull
internal fun JsonElement?.int(): Int? = (this as? JsonPrimitive)?.intOrNull
internal fun JsonElement?.long(): Long? = (this as? JsonPrimitive)?.longOrNull
internal fun JsonElement?.strList(): List<String>? =
    (this as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }

internal inline fun <reified T> JsonElement?.list(): List<T>? =
    (this as? JsonArray)?.let { CalmJson.decodeFromJsonElement<List<T>>(it) }

internal inline fun <reified T> enc(v: T): JsonElement = CalmJson.encodeToJsonElement(v)

private fun nullable(s: String?): JsonElement = if (s == null) JsonNull else JsonPrimitive(s)
private fun nullable(b: Boolean?): JsonElement = if (b == null) JsonNull else JsonPrimitive(b)

/** Field present in the object? (A present JsonNull means "set to null".) */
private inline fun <T> JsonObject.pick(key: String, current: T, read: (JsonElement) -> T): T =
    if (containsKey(key)) read(getValue(key)) else current

// ---------------------------------------------------------------------------
// Entities
// ---------------------------------------------------------------------------

@Entity(tableName = "calendars")
data class Calendar(
    @PrimaryKey override val id: String,
    val name: String = "",
    val colour: String = "#5E584D",
    val glyph: String = "●",
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    @ColumnInfo(name = "default_reminders") val defaultReminders: List<Reminder> = emptyList(),
    @Embedded override val meta: Meta = Meta(),
    /** Local view state, never synced. */
    val hidden: Boolean = false,
) : SyncRow {
    override fun kind() = EntityKind.CALENDAR
    override fun withMeta(m: Meta) = copy(meta = m)
    override fun fields() = buildJsonObject {
        put("name", JsonPrimitive(name)); put("colour", JsonPrimitive(colour)); put("glyph", JsonPrimitive(glyph))
        put("sort_order", JsonPrimitive(sortOrder)); put("default_reminders", enc(defaultReminders))
    }
    override fun applyFields(f: JsonObject) = copy(
        name = f.pick("name", name) { it.str() ?: "" },
        colour = f.pick("colour", colour) { it.str() ?: "#5E584D" },
        glyph = f.pick("glyph", glyph) { it.str() ?: "●" },
        sortOrder = f.pick("sort_order", sortOrder) { it.int() ?: 0 },
        defaultReminders = f.pick("default_reminders", defaultReminders) { it.list<Reminder>() ?: emptyList() },
    )
}

@Entity(tableName = "labels")
data class Label(
    @PrimaryKey override val id: String,
    val name: String = "",
    val colour: String = "#5E584D",
    @Embedded override val meta: Meta = Meta(),
) : SyncRow {
    override fun kind() = EntityKind.LABEL
    override fun withMeta(m: Meta) = copy(meta = m)
    override fun fields() = buildJsonObject { put("name", JsonPrimitive(name)); put("colour", JsonPrimitive(colour)) }
    override fun applyFields(f: JsonObject) = copy(
        name = f.pick("name", name) { it.str() ?: "" },
        colour = f.pick("colour", colour) { it.str() ?: "#5E584D" },
    )
}

@Entity(tableName = "events")
data class Event(
    @PrimaryKey override val id: String,
    @ColumnInfo(name = "calendar_id") val calendarId: String = "",
    val title: String = "",
    val description: String = "",
    val location: String = "",
    @ColumnInfo(name = "all_day") val allDay: Boolean = false,
    val start: String = "",
    val end: String = "",
    val timezone: String? = null,
    val rrule: String? = null,
    val exdates: List<String> = emptyList(),
    @ColumnInfo(name = "label_ids") val labelIds: List<String> = emptyList(),
    val attendees: List<Attendee> = emptyList(),
    val reminders: List<Reminder> = emptyList(),
    @Embedded override val meta: Meta = Meta(),
) : SyncRow {
    override fun kind() = EntityKind.EVENT
    override fun withMeta(m: Meta) = copy(meta = m)
    override fun fields() = buildJsonObject {
        put("calendar_id", JsonPrimitive(calendarId)); put("title", JsonPrimitive(title))
        put("description", JsonPrimitive(description)); put("location", JsonPrimitive(location))
        put("all_day", JsonPrimitive(allDay)); put("start", JsonPrimitive(start)); put("end", JsonPrimitive(end))
        put("timezone", nullable(timezone)); put("rrule", nullable(rrule)); put("exdates", enc(exdates))
        put("label_ids", enc(labelIds)); put("attendees", enc(attendees)); put("reminders", enc(reminders))
    }
    override fun applyFields(f: JsonObject) = copy(
        calendarId = f.pick("calendar_id", calendarId) { it.str() ?: "" },
        title = f.pick("title", title) { it.str() ?: "" },
        description = f.pick("description", description) { it.str() ?: "" },
        location = f.pick("location", location) { it.str() ?: "" },
        allDay = f.pick("all_day", allDay) { it.bool() ?: false },
        start = f.pick("start", start) { it.str() ?: "" },
        end = f.pick("end", end) { it.str() ?: "" },
        timezone = f.pick("timezone", timezone) { it.str() },
        rrule = f.pick("rrule", rrule) { it.str()?.takeIf { r -> r.isNotBlank() } },
        exdates = f.pick("exdates", exdates) { it.strList() ?: emptyList() },
        labelIds = f.pick("label_ids", labelIds) { it.strList() ?: emptyList() },
        attendees = f.pick("attendees", attendees) { it.list<Attendee>() ?: emptyList() },
        reminders = f.pick("reminders", reminders) { it.list<Reminder>() ?: emptyList() },
    )
}

/** An edited single occurrence. Null fields inherit from the series. */
@Entity(tableName = "overrides")
data class Override(
    @PrimaryKey override val id: String,
    @ColumnInfo(name = "event_id") val eventId: String = "",
    @ColumnInfo(name = "recurrence_id") val recurrenceId: String = "",
    val cancelled: Boolean = false,
    val title: String? = null,
    val description: String? = null,
    val location: String? = null,
    @ColumnInfo(name = "all_day") val allDay: Boolean? = null,
    val start: String? = null,
    val end: String? = null,
    val timezone: String? = null,
    @ColumnInfo(name = "calendar_id") val calendarId: String? = null,
    @ColumnInfo(name = "label_ids") val labelIds: List<String>? = null,
    val attendees: List<Attendee>? = null,
    val reminders: List<Reminder>? = null,
    @Embedded override val meta: Meta = Meta(),
) : SyncRow {
    override fun kind() = EntityKind.OVERRIDE
    override fun withMeta(m: Meta) = copy(meta = m)
    override fun fields() = buildJsonObject {
        put("event_id", JsonPrimitive(eventId)); put("recurrence_id", JsonPrimitive(recurrenceId))
        put("cancelled", JsonPrimitive(cancelled)); put("title", nullable(title))
        put("description", nullable(description)); put("location", nullable(location))
        put("all_day", nullable(allDay)); put("start", nullable(start)); put("end", nullable(end))
        put("timezone", nullable(timezone)); put("calendar_id", nullable(calendarId))
        put("label_ids", labelIds?.let { enc(it) } ?: JsonNull)
        put("attendees", attendees?.let { enc(it) } ?: JsonNull)
        put("reminders", reminders?.let { enc(it) } ?: JsonNull)
    }
    override fun applyFields(f: JsonObject) = copy(
        eventId = f.pick("event_id", eventId) { it.str() ?: "" },
        recurrenceId = f.pick("recurrence_id", recurrenceId) { it.str() ?: "" },
        cancelled = f.pick("cancelled", cancelled) { it.bool() ?: false },
        title = f.pick("title", title) { it.str() },
        description = f.pick("description", description) { it.str() },
        location = f.pick("location", location) { it.str() },
        allDay = f.pick("all_day", allDay) { it.bool() },
        start = f.pick("start", start) { it.str() },
        end = f.pick("end", end) { it.str() },
        timezone = f.pick("timezone", timezone) { it.str() },
        calendarId = f.pick("calendar_id", calendarId) { it.str() },
        labelIds = f.pick("label_ids", labelIds) { it.strList() },
        attendees = f.pick("attendees", attendees) { it.list<Attendee>() },
        reminders = f.pick("reminders", reminders) { it.list<Reminder>() },
    )

    /** True when the override changes nothing (and does not cancel). */
    fun isEmpty(): Boolean = !cancelled && title == null && description == null && location == null &&
        allDay == null && start == null && end == null && timezone == null && calendarId == null &&
        labelIds == null && attendees == null && reminders == null
}

/** One pending local change, pushed in `seq` order. */
@Entity(tableName = "outbox")
data class OutboxEntry(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    @ColumnInfo(name = "mutation_id") val mutationId: String,
    val entity: String,
    @ColumnInfo(name = "row_id") val rowId: String,
    val op: String,
    @ColumnInfo(name = "base_version") val baseVersion: Long,
    /** JSON object of the changed fields (upserts), "{}" for deletes. */
    val fields: String,
    @ColumnInfo(name = "created_at") val createdAt: String,
)

/** Small key/value table for settings and sync state. */
@Entity(tableName = "kv")
data class KeyValue(@PrimaryKey val key: String, val value: String)

/** Build a row of [kind] from a full server row (fields + metadata). */
fun rowFromWire(kind: EntityKind, o: JsonObject): SyncRow {
    val id = o["id"].str() ?: error("row without id")
    val meta = Meta(
        version = o["version"].long() ?: 1,
        createdAt = o["created_at"].str() ?: "",
        updatedAt = o["updated_at"].str() ?: "",
        deletedAt = o["deleted_at"].str(),
    )
    val blank: SyncRow = when (kind) {
        EntityKind.CALENDAR -> Calendar(id)
        EntityKind.LABEL -> Label(id)
        EntityKind.EVENT -> Event(id)
        EntityKind.OVERRIDE -> Override(id)
    }
    return blank.applyFields(o).withMeta(meta)
}

fun JsonObject.asText(): String = CalmJson.encodeToString(JsonObject.serializer(), this)
fun parseObject(s: String): JsonObject = CalmJson.parseToJsonElement(s) as JsonObject
