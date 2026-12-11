package app.calm.calendar.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Upsert
import app.calm.calendar.core.Attendee
import app.calm.calendar.core.Calendar
import app.calm.calendar.core.CalmJson
import app.calm.calendar.core.EntityKind
import app.calm.calendar.core.Event
import app.calm.calendar.core.KeyValue
import app.calm.calendar.core.Label
import app.calm.calendar.core.OutboxEntry
import app.calm.calendar.core.Override
import app.calm.calendar.core.Reminder
import app.calm.calendar.core.Store
import app.calm.calendar.core.SyncRow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

class Converters {
    @TypeConverter fun fromStrings(v: List<String>?): String? = v?.let { CalmJson.encodeToString(it) }
    @TypeConverter fun toStrings(v: String?): List<String>? = v?.let { CalmJson.decodeFromString<List<String>>(it) }
    @TypeConverter fun fromReminders(v: List<Reminder>?): String? = v?.let { CalmJson.encodeToString(it) }
    @TypeConverter fun toReminders(v: String?): List<Reminder>? = v?.let { CalmJson.decodeFromString<List<Reminder>>(it) }
    @TypeConverter fun fromAttendees(v: List<Attendee>?): String? = v?.let { CalmJson.encodeToString(it) }
    @TypeConverter fun toAttendees(v: String?): List<Attendee>? = v?.let { CalmJson.decodeFromString<List<Attendee>>(it) }
}

@Dao
interface RowsDao {
    @Upsert fun putCalendar(c: Calendar)
    @Upsert fun putLabel(l: Label)
    @Upsert fun putEvent(e: Event)
    @Upsert fun putOverride(o: Override)

    @Query("SELECT * FROM calendars WHERE id = :id") fun calendar(id: String): Calendar?
    @Query("SELECT * FROM labels WHERE id = :id") fun label(id: String): Label?
    @Query("SELECT * FROM events WHERE id = :id") fun event(id: String): Event?
    @Query("SELECT * FROM overrides WHERE id = :id") fun override(id: String): Override?

    @Query("SELECT * FROM calendars ORDER BY sort_order, name") fun calendars(): List<Calendar>
    @Query("SELECT * FROM labels ORDER BY name") fun labels(): List<Label>
    @Query("SELECT * FROM events") fun events(): List<Event>
    @Query("SELECT * FROM overrides") fun overrides(): List<Override>

    @Query("DELETE FROM calendars WHERE id = :id") fun deleteCalendar(id: String)
    @Query("DELETE FROM labels WHERE id = :id") fun deleteLabel(id: String)
    @Query("DELETE FROM events WHERE id = :id") fun deleteEvent(id: String)
    @Query("DELETE FROM overrides WHERE id = :id") fun deleteOverride(id: String)

    @Query("SELECT * FROM outbox ORDER BY seq") fun outbox(): List<OutboxEntry>
    @Query("SELECT * FROM outbox WHERE entity = :entity AND row_id = :id ORDER BY seq") fun outboxFor(entity: String, id: String): List<OutboxEntry>
    @Query("SELECT COUNT(*) FROM outbox") fun outboxCount(): Int
    @androidx.room.Insert fun addOutbox(e: OutboxEntry)
    @Query("DELETE FROM outbox WHERE mutation_id IN (:ids)") fun removeOutbox(ids: List<String>)

    @Query("SELECT value FROM kv WHERE `key` = :key") fun value(key: String): String?
    @Upsert fun putValue(kv: KeyValue)
    @Query("DELETE FROM kv WHERE `key` = :key") fun deleteValue(key: String)
}

@Database(
    entities = [Calendar::class, Label::class, Event::class, Override::class, OutboxEntry::class, KeyValue::class],
    version = 1,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class CalmDatabase : RoomDatabase() {
    abstract fun rows(): RowsDao

    companion object {
        fun open(context: Context): CalmDatabase =
            Room.databaseBuilder(context, CalmDatabase::class.java, "calm-calendar.db").build()
    }
}

/** The device [Store]: Room tables, one SQLite transaction per writer call. */
class RoomStore(private val db: CalmDatabase) : Store {
    private val dao = db.rows()

    override fun <T> transaction(block: () -> T): T = db.runInTransaction<T> { block() }

    override fun get(kind: EntityKind, id: String): SyncRow? = when (kind) {
        EntityKind.CALENDAR -> dao.calendar(id)
        EntityKind.LABEL -> dao.label(id)
        EntityKind.EVENT -> dao.event(id)
        EntityKind.OVERRIDE -> dao.override(id)
    }

    override fun put(row: SyncRow) = when (row) {
        is Calendar -> dao.putCalendar(row)
        is Label -> dao.putLabel(row)
        is Event -> dao.putEvent(row)
        is Override -> dao.putOverride(row)
    }

    override fun hardDelete(kind: EntityKind, id: String) = when (kind) {
        EntityKind.CALENDAR -> dao.deleteCalendar(id)
        EntityKind.LABEL -> dao.deleteLabel(id)
        EntityKind.EVENT -> dao.deleteEvent(id)
        EntityKind.OVERRIDE -> dao.deleteOverride(id)
    }

    override fun all(kind: EntityKind): List<SyncRow> = when (kind) {
        EntityKind.CALENDAR -> dao.calendars()
        EntityKind.LABEL -> dao.labels()
        EntityKind.EVENT -> dao.events()
        EntityKind.OVERRIDE -> dao.overrides()
    }

    override fun outbox() = dao.outbox()
    override fun addOutbox(entry: OutboxEntry) = dao.addOutbox(entry.copy(seq = 0))
    override fun removeOutbox(mutationIds: Collection<String>) { if (mutationIds.isNotEmpty()) dao.removeOutbox(mutationIds.toList()) }
    override fun outboxFor(kind: EntityKind, id: String) = dao.outboxFor(kind.wire, id)
    override fun outboxCount() = dao.outboxCount()
    override fun getValue(key: String) = dao.value(key)
    override fun setValue(key: String, value: String?) {
        if (value == null) dao.deleteValue(key) else dao.putValue(KeyValue(key, value))
    }
}
