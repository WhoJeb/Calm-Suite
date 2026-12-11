package app.calm.calendar.sync

import app.calm.calendar.core.EntityKind
import app.calm.calendar.core.Event
import app.calm.calendar.core.Override
import app.calm.calendar.core.Store
import app.calm.calendar.core.Time
import app.calm.calendar.core.Writer
import app.calm.calendar.core.parseObject
import app.calm.calendar.core.rowFromWire
import java.io.IOException
import java.time.Instant

/** Keys in the store's key/value table. */
object Keys {
    const val SERVER_URL = "server_url"
    const val TOKEN = "token"
    const val DEVICE_ID = "device_id"
    const val CURSOR = "cursor"
    const val FIRST_PULL_DONE = "first_pull_done"
    const val LAST_SYNC = "last_sync"
    const val LAST_STATUS = "last_status"
    const val WEEK_START = "week_start"
    const val SEEDED = "seeded"
    const val DEFAULT_SERVER = "https://unraid-server.tailfc0f2a.ts.net:8787"
}

sealed interface SyncOutcome {
    data class Ok(val pushed: Int, val pulled: Int) : SyncOutcome
    data object NotPaired : SyncOutcome
    data class Offline(val message: String) : SyncOutcome
    data class Unauthorized(val message: String) : SyncOutcome
    data class Failed(val message: String) : SyncOutcome
}

/**
 * One sync round per docs/sync-protocol.md:
 * 1. push the outbox oldest first in batches of ≤200, dropping every mutation
 *    the server answered for; a network error stops and keeps the outbox;
 * 2. pull until has_more is false, storing the cursor with the applied rows;
 * 3. on the first successful pull apply the seed rule.
 */
class SyncEngine(
    private val store: Store,
    private val writer: Writer,
    private val api: SyncApi,
    private val clock: () -> Instant = Instant::now,
    private val log: (String) -> Unit = {},
) {
    companion object {
        const val BATCH = 200
        private val DONE = setOf("applied", "merged", "duplicate", "ignored_deleted", "rejected")
    }

    fun sync(): SyncOutcome {
        val token = store.getValue(Keys.TOKEN) ?: return SyncOutcome.NotPaired.also { record("Not paired") }
        return try {
            var pushed = push(token)
            val pulled = pull(token)
            if (store.outboxCount() > 0 && store.getValue(Keys.FIRST_PULL_DONE) == "1") {
                pushed += push(token) // seed rows promoted on the first pull
            }
            store.setValue(Keys.LAST_SYNC, Time.nowMeta(clock()))
            record("Synced")
            SyncOutcome.Ok(pushed, pulled)
        } catch (e: HttpError) {
            if (e.code == 401) {
                record("Not authorised: pair again"); SyncOutcome.Unauthorized(e.message ?: "")
            } else {
                record("Server said: ${e.kind}"); SyncOutcome.Failed(e.message ?: "")
            }
        } catch (e: IOException) {
            record("Server not reachable"); SyncOutcome.Offline(e.message ?: "offline")
        } catch (e: Exception) {
            log("sync failed: $e"); record("Sync failed"); SyncOutcome.Failed(e.toString())
        }
    }

    private fun record(status: String) = store.setValue(Keys.LAST_STATUS, status)

    /** Returns how many mutations were accepted. */
    fun push(token: String): Int {
        var total = 0
        while (true) {
            val batch = store.outbox().sortedBy { it.seq }.take(BATCH)
            if (batch.isEmpty()) return total
            val results = api.push(token, batch.map {
                WireMutation(it.mutationId, it.entity, it.rowId, it.op, it.baseVersion, if (it.op == "upsert") parseObject(it.fields) else null)
            })
            val byId = batch.associateBy { it.mutationId }
            store.transaction {
                val done = ArrayList<String>()
                for (r in results) {
                    val m = byId[r.mutationId] ?: continue
                    if (r.status !in DONE) continue
                    if (r.status == "rejected") log("mutation ${r.mutationId} rejected: ${r.error}")
                    done += r.mutationId
                    store.removeOutbox(listOf(r.mutationId))
                    val kind = EntityKind.fromWire(m.entity)
                    if (kind != null && r.row != null) writer.applyRemoteInTx(rowFromWire(kind, r.row))
                }
                total += done.size
                if (done.isEmpty()) throw IOException("server accepted none of ${batch.size} mutations")
            }
        }
    }

    /** Returns how many rows were applied. */
    fun pull(token: String): Int {
        var cursor = store.getValue(Keys.CURSOR) ?: "0"
        val firstPull = store.getValue(Keys.FIRST_PULL_DONE) != "1"
        var sawCalendars = false
        var total = 0
        while (true) {
            val page = api.pull(token, cursor)
            store.transaction {
                for (c in page.changes) {
                    val kind = EntityKind.fromWire(c.entity) ?: continue
                    val row = rowFromWire(kind, c.row)
                    if (kind == EntityKind.CALENDAR && row.isLive()) sawCalendars = true
                    writer.applyRemoteInTx(row)
                    total++
                }
                store.setValue(Keys.CURSOR, page.cursor)
            }
            cursor = page.cursor
            if (!page.hasMore) break
        }
        if (firstPull) applySeedRule(sawCalendars)
        return total
    }

    /**
     * First successful pull: if the server already has calendars, drop the
     * never-edited seed rows; otherwise make them real local creates so the first
     * device's starter calendars become shared.
     */
    fun applySeedRule(serverHasCalendars: Boolean) = store.transaction {
        val order = listOf(EntityKind.CALENDAR, EntityKind.LABEL, EntityKind.EVENT, EntityKind.OVERRIDE)
        if (serverHasCalendars) {
            // Keep seed calendars that a real (edited or new) event still uses.
            val used = store.all(EntityKind.EVENT).filter { it.isLive() && !it.meta.seeded }
                .map { (it as Event).calendarId }.toSet()
            val keepEvents = store.all(EntityKind.OVERRIDE).filter { it.isLive() && !it.meta.seeded }
                .map { (it as Override).eventId }.toSet()
            for (kind in order.reversed()) {
                for (r in store.all(kind).filter { it.meta.seeded }) {
                    when {
                        kind == EntityKind.CALENDAR && r.id in used -> writer.promoteSeed(kind, r.id)
                        kind == EntityKind.EVENT && r.id in keepEvents -> writer.promoteSeed(kind, r.id)
                        else -> store.hardDelete(kind, r.id)
                    }
                }
            }
        } else {
            for (kind in order) store.all(kind).filter { it.meta.seeded }.forEach { writer.promoteSeed(kind, it.id) }
        }
        store.setValue(Keys.FIRST_PULL_DONE, "1")
    }

    enum class Unpaired { REVOKED, ALREADY_REVOKED, NOT_REVOKED }

    /**
     * Revoke this device on the server, then forget the token whatever happened:
     * a network failure never blocks unpairing, it only leaves a quiet status line.
     */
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

    /** POST /v1/devices and store the token. */
    fun pair(name: String, pairingCode: String): SyncOutcome = try {
        val reg = api.register(name, "android", pairingCode.trim())
        store.transaction {
            store.setValue(Keys.TOKEN, reg.token)
            store.setValue(Keys.DEVICE_ID, reg.deviceId)
            store.setValue(Keys.CURSOR, null)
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
