package app.calm.calendar.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import java.time.Instant
import java.util.UUID

/**
 * The ONE module that changes synced rows. Every local or remote change goes
 * through here, inside one store transaction.
 *
 * Origin local: version + 1, updated_at = now, exactly one outbox entry holding
 * only the changed fields (base_version = the version we changed from); deletes
 * cascade (an event's overrides, a calendar's events) as their own mutations.
 * Seeded sample rows were never on the server: editing one turns it into a
 * normal row whose first outbox entry creates it in full; deleting one removes
 * it locally without an outbox entry.
 *
 * Origin remote: the server row replaces ours with no outbox entry; if we have
 * pending mutations for it, their changed fields are re-applied on top (rebase).
 */
class Writer(
    private val store: Store,
    private val clock: () -> Instant = Instant::now,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    sealed interface Op {
        /** Create or update to this full state (fields are diffed). */
        data class Put(val row: SyncRow) : Op
        data class Delete(val kind: EntityKind, val id: String) : Op
    }

    /** Apply local ops in one transaction. Returns how many rows changed. */
    fun applyLocal(ops: List<Op>): Int = store.transaction {
        var n = 0
        for (op in ops) {
            n += when (op) {
                is Op.Put -> putLocal(op.row)
                is Op.Delete -> deleteLocal(op.kind, op.id)
            }
        }
        n
    }

    fun put(row: SyncRow) = applyLocal(listOf(Op.Put(row)))
    fun delete(kind: EntityKind, id: String) = applyLocal(listOf(Op.Delete(kind, id)))

    /**
     * Delete a label and take it off every live event and override that lists it,
     * all in one transaction. Each changed row is its own upsert (only
     * `label_ids`), followed by the label's delete, so other devices converge.
     * Rows that are still untouched sample data are changed in place without
     * being adopted (no upload just for this), like the Mac.
     */
    fun deleteLabel(id: String): Int = store.transaction {
        val label = store.get(EntityKind.LABEL, id) ?: return@transaction 0
        if (!label.isLive()) return@transaction 0
        var n = 0
        store.all(EntityKind.EVENT).map { it as Event }
            .filter { it.isLive() && id in it.labelIds }
            .forEach { n += putKeepingSeed(it.copy(labelIds = it.labelIds - id)) }
        store.all(EntityKind.OVERRIDE).map { it as Override }
            .filter { it.isLive() && it.labelIds?.contains(id) == true }
            .forEach { n += putKeepingSeed(it.copy(labelIds = it.labelIds!! - id)) }
        n + deleteLocal(EntityKind.LABEL, id)
    }

    private fun putKeepingSeed(row: SyncRow): Int {
        val old = store.get(row.kind(), row.id) ?: return putLocal(row)
        if (old.meta.seeded && store.outboxFor(row.kind(), row.id).isEmpty()) {
            store.put(keepLocalOnly(row.withMeta(old.meta), old))
            return 1
        }
        return putLocal(row)
    }

    /** Local-only view state: show/hide a calendar. No outbox. */
    fun setCalendarHidden(id: String, hidden: Boolean) = store.transaction {
        val c = store.get(EntityKind.CALENDAR, id) as? Calendar ?: return@transaction
        store.put(c.copy(hidden = hidden))
    }

    private fun now() = Time.nowMeta(clock())

    private fun enqueue(kind: EntityKind, id: String, op: String, base: Long, fields: JsonObject) {
        store.addOutbox(
            OutboxEntry(
                mutationId = newId(), entity = kind.wire, rowId = id, op = op,
                baseVersion = base, fields = fields.asText(), createdAt = now(),
            ),
        )
    }

    private fun keepLocalOnly(new: SyncRow, old: SyncRow?): SyncRow =
        if (new is Calendar && old is Calendar) new.copy(hidden = old.hidden) else new

    private fun putLocal(row: SyncRow): Int {
        val kind = row.kind()
        val old = store.get(kind, row.id)
        val now = now()
        if (old == null) {
            val created = row.withMeta(Meta(version = 1, createdAt = now, updatedAt = now))
            store.put(created)
            enqueue(kind, row.id, "upsert", 0, row.fields())
            return 1
        }
        if (old.meta.deletedAt != null) return 0 // delete wins
        val changed = diff(old.fields(), row.fields())
        if (changed.isEmpty()) {
            if (row is Calendar && old is Calendar && row.hidden != old.hidden) store.put(old.copy(hidden = row.hidden))
            return 0
        }
        if (old.meta.seeded) {
            // Never on the server: from now on a normal row, created in full.
            val promoted = row.withMeta(old.meta.copy(version = old.meta.version + 1, updatedAt = now, seeded = false))
            store.put(keepLocalOnly(promoted, old))
            enqueue(kind, row.id, "upsert", 0, promoted.fields())
            return 1
        }
        val next = row.withMeta(old.meta.copy(version = old.meta.version + 1, updatedAt = now))
        store.put(keepLocalOnly(next, old))
        enqueue(kind, row.id, "upsert", old.meta.version, changed)
        return 1
    }

    private fun deleteLocal(kind: EntityKind, id: String): Int {
        val old = store.get(kind, id) ?: return 0
        if (old.meta.deletedAt != null) return 0
        var n = 0
        // Cascades first, each as its own mutation.
        when (kind) {
            EntityKind.EVENT -> store.all(EntityKind.OVERRIDE)
                .filter { it.isLive() && (it as Override).eventId == id }
                .forEach { n += deleteLocal(EntityKind.OVERRIDE, it.id) }
            EntityKind.CALENDAR -> store.all(EntityKind.EVENT)
                .filter { it.isLive() && (it as Event).calendarId == id }
                .forEach { n += deleteLocal(EntityKind.EVENT, it.id) }
            else -> {}
        }
        if (old.meta.seeded && store.outboxFor(kind, id).isEmpty()) {
            store.hardDelete(kind, id)
            return n + 1
        }
        val now = now()
        store.put(old.withMeta(old.meta.copy(version = old.meta.version + 1, updatedAt = now, deletedAt = now)))
        enqueue(kind, id, "delete", old.meta.version, JsonObject(emptyMap()))
        return n + 1
    }

    /** Apply a row from the server (pull or push result). No outbox entry. */
    fun applyRemote(row: SyncRow) = store.transaction { applyRemoteInTx(row) }

    fun applyRemoteInTx(row: SyncRow) {
        val kind = row.kind()
        val old = store.get(kind, row.id)
        val pending = store.outboxFor(kind, row.id)
        var r = row.withMeta(row.meta.copy(seeded = false))
        for (p in pending) {
            r = if (p.op == "delete") {
                r.withMeta(r.meta.copy(deletedAt = r.meta.deletedAt ?: now()))
            } else {
                r.applyFields(parseObject(p.fields))
            }
        }
        store.put(keepLocalOnly(r, old))
    }

    /**
     * Turn a seeded row into a normal local create (first sync against an empty
     * server). No-op for rows that are not seeded.
     */
    fun promoteSeed(kind: EntityKind, id: String) = store.transaction {
        val old = store.get(kind, id) ?: return@transaction
        if (!old.meta.seeded) return@transaction
        store.put(old.withMeta(old.meta.copy(seeded = false)))
        enqueue(kind, id, "upsert", 0, old.fields())
    }

    companion object {
        /** Fields of [new] whose value differs from [old]. */
        fun diff(old: JsonObject, new: JsonObject): JsonObject = buildJsonObject {
            for ((k, v) in new) if (old[k] != v) put(k, v)
        }
    }
}
