package app.calm.calendar.core

import java.util.UUID

/**
 * One-step undo by applying the inverse change. The repository captures the live rows
 * before and after a local change (in the same transaction) and asks for the writer ops
 * that take the data back:
 * - rows the change created are deleted;
 * - rows it changed are put back as they were (the writer sends only the differing fields);
 * - rows it deleted are created again. A deleted row can't come back under its old id
 *   (on the server a delete wins), so it gets a new id, and rows that pointed at it
 *   (an event's overrides, a calendar's events, label lists) are pointed at the new one.
 * Undo itself is an ordinary local change: it goes through the writer and the outbox.
 */
object Undo {
    data class Key(val kind: EntityKind, val id: String)

    private val ORDER = listOf(EntityKind.CALENDAR, EntityKind.LABEL, EntityKind.EVENT, EntityKind.OVERRIDE)

    /** Every live row, by kind and id. */
    fun capture(store: Store): Map<Key, SyncRow> =
        ORDER.flatMap { k -> store.all(k).filter { it.isLive() } }.associateBy { Key(it.kind(), it.id) }

    fun inverse(
        before: Map<Key, SyncRow>,
        after: Map<Key, SyncRow>,
        newId: () -> String = { UUID.randomUUID().toString() },
    ): List<Writer.Op> {
        val created = after.keys - before.keys
        val removed = before.keys - after.keys
        val changed = before.keys.intersect(after.keys).filter { before.getValue(it).fields() != after.getValue(it).fields() }

        val remap = removed.associate { it to newId() }
        fun mapped(kind: EntityKind, id: String) = remap[Key(kind, id)] ?: id
        fun relink(row: SyncRow): SyncRow = when (row) {
            is Event -> row.copy(
                calendarId = mapped(EntityKind.CALENDAR, row.calendarId),
                labelIds = row.labelIds.map { mapped(EntityKind.LABEL, it) },
            )
            is Override -> row.copy(
                eventId = mapped(EntityKind.EVENT, row.eventId),
                calendarId = row.calendarId?.let { mapped(EntityKind.CALENDAR, it) },
                labelIds = row.labelIds?.map { mapped(EntityKind.LABEL, it) },
            )
            else -> row
        }
        fun withId(row: SyncRow, id: String): SyncRow = when (row) {
            is Calendar -> row.copy(id = id, meta = Meta())
            is Label -> row.copy(id = id, meta = Meta())
            is Event -> row.copy(id = id, meta = Meta())
            is Override -> row.copy(id = id, meta = Meta())
        }

        val puts = changed.map { relink(before.getValue(it)) } +
            removed.map { relink(withId(before.getValue(it), remap.getValue(it))) }
        val deletes = created.map { Writer.Op.Delete(it.kind, it.id) }
        return puts.sortedBy { ORDER.indexOf(it.kind()) }.map { Writer.Op.Put(it) } +
            deletes.sortedBy { -ORDER.indexOf(it.kind) }
    }
}
