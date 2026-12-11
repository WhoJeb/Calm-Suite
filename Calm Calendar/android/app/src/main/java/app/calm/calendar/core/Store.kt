package app.calm.calendar.core

/**
 * Storage seen by the writer and the sync engine. Implemented by Room on the
 * device ([app.calm.calendar.data.RoomStore]) and by an in-memory map in tests.
 * All methods are blocking; call them off the main thread.
 */
interface Store {
    fun <T> transaction(block: () -> T): T

    fun get(kind: EntityKind, id: String): SyncRow?
    fun put(row: SyncRow)
    fun hardDelete(kind: EntityKind, id: String)
    fun all(kind: EntityKind): List<SyncRow>

    fun outbox(): List<OutboxEntry>
    fun addOutbox(entry: OutboxEntry)
    fun removeOutbox(mutationIds: Collection<String>)
    fun outboxFor(kind: EntityKind, id: String): List<OutboxEntry> =
        outbox().filter { it.entity == kind.wire && it.rowId == id }
    fun outboxCount(): Int = outbox().size

    fun getValue(key: String): String?
    fun setValue(key: String, value: String?)
}

/** A simple in-memory [Store] (tests, previews). */
class MemoryStore : Store {
    private val rows = HashMap<EntityKind, LinkedHashMap<String, SyncRow>>()
    private val box = ArrayList<OutboxEntry>()
    private val kv = HashMap<String, String>()
    private var seq = 0L

    @Synchronized
    override fun <T> transaction(block: () -> T): T {
        val snapshotRows = rows.mapValues { LinkedHashMap(it.value) }
        val snapshotBox = ArrayList(box)
        val snapshotKv = HashMap(kv)
        try {
            return block()
        } catch (t: Throwable) {
            rows.clear(); rows.putAll(snapshotRows.mapValues { LinkedHashMap(it.value) })
            box.clear(); box.addAll(snapshotBox)
            kv.clear(); kv.putAll(snapshotKv)
            throw t
        }
    }

    private fun table(kind: EntityKind) = rows.getOrPut(kind) { LinkedHashMap() }
    override fun get(kind: EntityKind, id: String) = table(kind)[id]
    override fun put(row: SyncRow) { table(row.kind())[row.id] = row }
    override fun hardDelete(kind: EntityKind, id: String) { table(kind).remove(id) }
    override fun all(kind: EntityKind) = table(kind).values.toList()
    override fun outbox() = box.toList()
    override fun addOutbox(entry: OutboxEntry) { box.add(entry.copy(seq = ++seq)) }
    override fun removeOutbox(mutationIds: Collection<String>) { box.removeAll { it.mutationId in mutationIds } }
    override fun getValue(key: String) = kv[key]
    override fun setValue(key: String, value: String?) { if (value == null) kv.remove(key) else kv[key] = value }
}
