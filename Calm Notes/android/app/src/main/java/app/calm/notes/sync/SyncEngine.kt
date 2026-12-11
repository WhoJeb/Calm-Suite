package app.calm.notes.sync

import app.calm.notes.core.AssetCache
import app.calm.notes.core.NotesStore
import app.calm.notes.core.OutboxEntry
import app.calm.notes.core.Table
import app.calm.notes.core.Writer
import app.calm.notes.core.jsonOf
import app.calm.notes.core.nowIso
import app.calm.notes.core.str
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.time.Instant

/** Keys in the store's key/value table. */
object Keys {
    const val SERVER_URL = "server_url"
    const val TOKEN = "token"
    const val DEVICE_ID = "device_id"
    /** The server URL the current token belongs to (pairing elsewhere re-sends everything). */
    const val PAIRED_URL = "paired_url"
    const val CURSOR = "cursor"
    const val LAST_SYNC = "last_sync"
    const val LAST_STATUS = "last_status"
    const val THEME = "theme"
    /**
     * calm-server on Tower, reached over Tailscale. `tailscale serve` gives it a
     * real HTTPS certificate, so no cleartext exception is needed for it.
     */
    const val DEFAULT_SERVER = "https://unraid-server.tailfc0f2a.ts.net:8787"
}

sealed interface SyncOutcome {
    data class Ok(val pushed: Int, val pulled: Int, val changedPages: Set<String> = emptySet()) : SyncOutcome
    data object NotPaired : SyncOutcome
    data class Offline(val message: String) : SyncOutcome
    data class Unauthorized(val message: String) : SyncOutcome
    data class Failed(val message: String) : SyncOutcome
}

/**
 * One sync round (spec §9 "Client sync round"), the same steps as the Mac's
 * `sync/round.rs`:
 *
 * 1. **Push** the outbox, oldest first, in batches of up to 200. Before each
 *    batch, upload every asset file a waiting change refers to (an image block,
 *    a cover, an `assets` row) that the server isn't known to have, so the
 *    server never holds a block whose picture it lacks. Every ANSWERED mutation
 *    leaves the outbox, whatever its status — `applied`, `merged`, `duplicate`,
 *    `restored`, `ignored_deleted`, or `rejected` (it would be refused forever).
 *    The row the server sends back and any `extra_rows` (cascades, restores,
 *    conflict copies, home-placement fixes) are stored like pulled rows.
 *    A network error stops the round and keeps the outbox for next time.
 * 2. **Pull** until `has_more` is false. Each page of changes is applied in one
 *    transaction together with its cursor, so a crash never skips changes.
 *
 * Applying a server row never loses a waiting local edit: [Writer.applyRemote]
 * lays it back on top. The block under the caret is never replaced under the
 * person either: the editor holds that row back itself (spec decision "host
 * interface"), so this layer can simply store what arrives.
 */
class SyncEngine(
    private val store: NotesStore,
    private val writer: Writer,
    private val api: NotesApi,
    private val assets: AssetCache,
    private val clock: () -> Instant = Instant::now,
    private val log: (String) -> Unit = {},
) {
    companion object {
        const val BATCH = 200
        const val PULL_LIMIT = 500
        private val DONE = setOf("applied", "merged", "duplicate", "restored", "ignored_deleted", "rejected")

        /** An outbox entry as a wire mutation (spec §9); a delete carries no fields. */
        fun toWire(e: OutboxEntry): JsonObject =
            if (e.op == "delete") jsonOf("mutation_id" to e.mutationId, "table" to e.table, "row_id" to e.rowId, "op" to "delete", "base_version" to e.baseVersion)
            else jsonOf("mutation_id" to e.mutationId, "table" to e.table, "row_id" to e.rowId, "op" to "upsert", "base_version" to e.baseVersion, "fields" to e.fields)

        /** The asset hash a waiting change refers to, if any. */
        fun referencedAsset(e: OutboxEntry): String? {
            if (e.op != "upsert") return null
            val sha = when (e.table) {
                "blocks" -> (e.fields["attrs"] as? JsonObject)?.str("asset")
                "pages" -> e.fields.str("cover")
                "assets" -> e.fields.str("sha256")
                else -> null
            }
            return sha?.takeIf { AssetCache.isSha256(it) }
        }
    }

    private var changedPages = LinkedHashSet<String>()

    fun sync(): SyncOutcome {
        val token = store.getValue(Keys.TOKEN) ?: return SyncOutcome.NotPaired.also { record("Not paired") }
        changedPages = LinkedHashSet()
        return try {
            val pushed = push(token)
            val pulled = pull(token)
            store.setValue(Keys.LAST_SYNC, nowIso(clock))
            record("Synced")
            SyncOutcome.Ok(pushed, pulled, changedPages)
        } catch (e: HttpError) {
            if (e.code == 401) {
                // The server no longer knows this phone: forget the token (notes stay).
                store.transaction { store.setValue(Keys.TOKEN, null); store.setValue(Keys.DEVICE_ID, null) }
                record("Not authorised: pair again"); SyncOutcome.Unauthorized(e.message ?: "")
            } else {
                log("sync failed: $e"); record("Server said: ${e.kind}"); SyncOutcome.Failed(e.message ?: "")
            }
        } catch (e: IOException) {
            log("sync offline: $e"); record("Server not reachable"); SyncOutcome.Offline(e.message ?: "offline")
        } catch (e: Exception) {
            log("sync failed: $e"); record("Sync failed"); SyncOutcome.Failed(e.toString())
        }
    }

    private fun record(status: String) = store.setValue(Keys.LAST_STATUS, status)

    /** Upload the files of `entries` the server isn't known to have. A file we don't have came from the server: nothing to do. */
    private fun uploadAssets(token: String, entries: List<OutboxEntry>) {
        val wanted = entries.mapNotNull(::referencedAsset).toSet().filter { !store.assetUploaded(it) }
        for (sha in wanted) {
            val bytes = assets.read(sha)
            if (bytes != null) {
                val mime = store.all(Table.ASSETS).firstOrNull { it.str("sha256") == sha }?.str("mime") ?: "application/octet-stream"
                api.putAsset(token, sha, mime, bytes)
                log("uploaded asset $sha")
            }
            store.markAssetUploaded(sha)
        }
    }

    /** Returns how many mutations were answered. */
    fun push(token: String): Int {
        var total = 0
        // Bounded: if the person keeps editing during the round, the rest waits for the next one.
        repeat(50) {
            val batch = store.pendingOutbox(BATCH)
            if (batch.isEmpty()) return total
            uploadAssets(token, batch)
            val results = api.push(token, batch.map(::toWire))
            val byId = batch.associateBy { it.mutationId }
            val answered = store.transaction {
                var n = 0
                val rows = ArrayList<Pair<Table, JsonObject>>()
                for (r in results) {
                    val sent = byId[r.mutationId] ?: continue
                    if (r.status !in DONE) { log("unknown push status '${r.status}' for ${r.mutationId}; keeping it"); continue }
                    n++
                    if (r.status == "rejected") log("server rejected ${sent.op} ${sent.table} ${sent.rowId}: ${r.error}")
                    // Removed only if unchanged since it was sent: a newer edit has a new mutation id.
                    store.removeOutbox(r.mutationId)
                    val table = Table.fromWire(sent.table)
                    if (table != null && r.row != null) rows += table to r.row
                    for (x in r.extraRows) Table.fromWire(x.table)?.let { rows += it to x.row }
                }
                note(writer.applyRemoteRows(rows), rows)
                n
            }
            total += answered
            if (answered < batch.size) throw IOException("server answered $answered of ${batch.size} mutations")
        }
        return total
    }

    /** Returns how many rows were applied. */
    fun pull(token: String): Int {
        var total = 0
        while (true) {
            val since = store.getValue(Keys.CURSOR) ?: "0"
            val page = api.pull(token, since, PULL_LIMIT)
            store.transaction {
                val rows = page.changes.mapNotNull { c ->
                    val table = Table.fromWire(c.table)
                    if (table == null) log("skipping a row of unknown table ${c.table}")
                    table?.let { it to c.row }
                }
                note(writer.applyRemoteRows(rows), rows)
                store.setValue(Keys.CURSOR, page.cursor)
                total += rows.size
            }
            if (!page.hasMore) return total
            if (page.cursor == since) throw IOException("pull said has_more but the cursor did not move")
        }
    }

    /** Remember which pages changed, so open screens can refresh. */
    private fun note(changed: Set<String>, rows: List<Pair<Table, JsonObject>>) {
        for ((t, r) in rows) {
            if ("${t.wire}:${r.str("id")}" !in changed) continue
            when (t) {
                Table.PAGES -> { r.str("id")?.let { changedPages += it }; r.str("database_id")?.let { changedPages += it } }
                Table.BLOCKS -> r.str("page_id")?.let { changedPages += it }
                Table.PROPERTIES, Table.VIEWS -> r.str("database_id")?.let { changedPages += it }
                else -> changedPages += "*tree"
            }
        }
    }

    /** Fetch an asset this phone doesn't have yet (a picture another device added) into the cache. */
    fun fetchAsset(sha: String): ByteArray? {
        assets.read(sha)?.let { return it }
        val token = store.getValue(Keys.TOKEN) ?: return null
        val bytes = api.getAsset(token, sha)
        assets.writeChecked(sha, bytes)
        store.markAssetUploaded(sha) // the server has it, obviously
        return bytes
    }

    // ---------------------------------------------------------------- pairing

    /**
     * POST /v1/devices with the server's pairing code and store the token.
     * Pairing with a DIFFERENT server than before re-queues every live row as new
     * (that server has never seen them), as the Mac does.
     */
    fun pair(name: String, pairingCode: String): SyncOutcome {
        val url = store.getValue(Keys.SERVER_URL) ?: Keys.DEFAULT_SERVER
        return try {
            val reg = api.register(name, "android", pairingCode.trim())
            store.transaction {
                val before = store.getValue(Keys.PAIRED_URL)
                store.setValue(Keys.TOKEN, reg.token)
                store.setValue(Keys.DEVICE_ID, reg.deviceId)
                if (before != url) {
                    store.setValue(Keys.CURSOR, null)
                    store.forgetAssetUploads()
                    if (before != null) requeueEverything()
                }
                store.setValue(Keys.PAIRED_URL, url)
            }
            record("Paired")
            SyncOutcome.Ok(0, 0)
        } catch (e: HttpError) {
            val msg = if (e.code == 403) "That pairing code was not accepted" else "Server said: ${e.kind}"
            record(msg); SyncOutcome.Failed(msg)
        } catch (e: IOException) {
            record("Server not reachable"); SyncOutcome.Offline(e.message ?: "")
        }
    }

    /** Every live row becomes a new upsert (version 0), for a server that has never seen them. */
    private fun requeueEverything() {
        for (t in Table.entries) {
            for (r in store.all(t)) {
                if (r.str("deleted_at") != null) continue
                val fresh = JsonObject(r.toMutableMap().apply { put("version", kotlinx.serialization.json.JsonPrimitive(0)) })
                store.put(t, fresh)
                store.putOutbox(OutboxEntry(0, app.calm.notes.core.newId(), t.wire, r.str("id")!!, "upsert", Writer.wireFields(t, fresh), 0, nowIso(clock)))
            }
        }
    }

    enum class Unpaired { REVOKED, ALREADY_REVOKED, NOT_REVOKED }

    /** Revoke this phone on the server, then forget the token whatever happened (notes stay). */
    fun unpair(): Unpaired {
        val token = store.getValue(Keys.TOKEN)
        val deviceId = store.getValue(Keys.DEVICE_ID)
        val result = when {
            token == null -> Unpaired.ALREADY_REVOKED
            deviceId == null -> Unpaired.NOT_REVOKED
            else -> try {
                api.revoke(token, deviceId); Unpaired.REVOKED
            } catch (e: HttpError) {
                if (e.code == 401) Unpaired.ALREADY_REVOKED else Unpaired.NOT_REVOKED.also { log("revoke failed: $e") }
            } catch (e: Exception) {
                log("revoke failed: $e"); Unpaired.NOT_REVOKED
            }
        }
        store.transaction {
            store.setValue(Keys.TOKEN, null)
            store.setValue(Keys.DEVICE_ID, null)
            record(if (result == Unpaired.NOT_REVOKED) "Unpaired. The server couldn't be told; revoke this phone there later." else "Not paired")
        }
        return result
    }
}
