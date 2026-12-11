package app.calm.notes.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The outbox rules of spec §9 (one entry per row, coalesced) and applying server rows. */
open class WriterTest {
    /** The store under test: in memory here; RoomStoreTests runs the same tests on Room's SQLite. */
    protected open fun newStore(): NotesStore = MemoryStore()

    private val store = newStore()
    private val writer = Writer(store)

    private val P = "11111111-1111-4111-8111-111111111111"
    private val B = "22222222-2222-4222-8222-222222222222"

    private fun block(text: String) = RowPatch.upsert(Table.BLOCKS, B, "page_id" to P, "position" to "a0", "type" to "paragraph", "text" to richText(text))
    private fun outbox() = store.pendingOutbox(100)

    @Test
    fun aNewRowIsOneUpsertWithEveryField() {
        writer.apply(RowPatch.upsert(Table.PAGES, P, "title" to "Garden"))
        val ob = outbox().single()
        assertEquals("upsert" to 0L, ob.op to ob.baseVersion)
        assertEquals("Garden", ob.fields.str("title"))
        assertEquals("android", ob.fields.str("source")) // defaults are sent too
        assertEquals(50L, ob.fields.long("cover_position"))
    }

    @Test
    fun editsCoalesceIntoOneEntryKeepingTheFirstBaseVersion() {
        writer.apply(block("a"))
        // Pretend it was pushed: the server now has version 3.
        store.removeOutbox(outbox().single().mutationId)
        store.put(Table.BLOCKS, store.get(Table.BLOCKS, B)!!.merged(mapOf("version" to JsonPrimitive(3))))

        writer.apply(RowPatch.upsert(Table.BLOCKS, B, "text" to richText("ab")))
        val firstId = outbox().single().mutationId
        store.put(Table.BLOCKS, store.get(Table.BLOCKS, B)!!.merged(mapOf("version" to JsonPrimitive(4)))) // a pull meanwhile
        writer.apply(RowPatch.upsert(Table.BLOCKS, B, "text" to richText("abc"), "type" to "quote"))

        val ob = outbox()
        assertEquals("one entry per row", 1, ob.size)
        assertEquals("the first unsent change's base", 3L, ob[0].baseVersion)
        assertEquals(jsonOf("text" to richText("abc"), "type" to "quote"), ob[0].fields)
        assertNotEquals("a coalesced entry gets a fresh mutation id", firstId, ob[0].mutationId)
        // The old mutation id's answer must not remove the newer change.
        assertFalse(store.removeOutbox(firstId))
        assertEquals(1, store.outboxCount())
    }

    @Test
    fun unchangedFieldsAreNotQueued() {
        writer.apply(block("a"))
        store.removeOutbox(outbox().single().mutationId)
        val r = writer.apply(RowPatch.upsert(Table.BLOCKS, B, "text" to richText("a")))
        assertFalse(r.single().changed)
        assertEquals(0, store.outboxCount())
    }

    @Test
    fun propertyValuesTravelAsPropFieldsAndLiveInProps() {
        writer.apply(RowPatch.upsert(Table.PAGES, P, "title" to "Row", "prop:due" to jsonOf("start" to "2026-12-14", "end" to null, "tz" to null)))
        val page = store.get(Table.PAGES, P)!!
        assertEquals("2026-12-14", page.obj("props").obj("due").str("start"))
        assertEquals("2026-12-14", outbox().single().fields.obj("prop:due").str("start"))
        // null removes the value
        store.removeOutbox(outbox().single().mutationId)
        writer.apply(RowPatch(Table.PAGES.wire, P, "upsert", JsonObject(mapOf("prop:due" to kotlinx.serialization.json.JsonNull))))
        assertNull(store.get(Table.PAGES, P)!!.obj("props")["due"])
    }

    @Test
    fun deleteReplacesAWaitingUpsertAndEditBringsItBack() {
        writer.apply(block("a"))
        store.removeOutbox(outbox().single().mutationId)
        store.put(Table.BLOCKS, store.get(Table.BLOCKS, B)!!.merged(mapOf("version" to JsonPrimitive(2))))
        writer.apply(RowPatch.upsert(Table.BLOCKS, B, "text" to richText("b")))
        writer.apply(RowPatch.delete(Table.BLOCKS, B))
        assertEquals("delete", outbox().single().op)
        assertFalse(store.get(Table.BLOCKS, B)!!.isLive)
        writer.apply(RowPatch.upsert(Table.BLOCKS, B, "text" to richText("c")))
        assertTrue(store.get(Table.BLOCKS, B)!!.isLive)
        assertEquals("upsert", outbox().single().op)
        assertEquals(2L, outbox().single().baseVersion)
    }

    @Test
    fun remoteRowsKeepPendingLocalFields() {
        writer.apply(block("mine"))
        store.removeOutbox(outbox().single().mutationId)
        store.put(Table.BLOCKS, store.get(Table.BLOCKS, B)!!.merged(mapOf("version" to JsonPrimitive(4)))) // the server has it
        writer.apply(RowPatch.upsert(Table.BLOCKS, B, "text" to richText("mine, edited")))
        // The server sends a version where another device changed the type.
        val touched = HashSet<String>()
        store.transaction {
            writer.applyRemote(Table.BLOCKS, jsonOf("id" to B, "version" to 5, "page_id" to P, "position" to "a0", "type" to "quote",
                "text" to richText("theirs"), "attrs" to emptyMap<String, Any>(), "deleted_at" to null), touched)
        }
        val row = store.get(Table.BLOCKS, B)!!
        assertEquals("quote", row.str("type"))
        assertEquals("mine, edited", plainText(row["text"]))
        assertEquals(5L, row.long("version"))
        assertEquals(setOf(P), touched)
    }

    @Test
    fun remotePagesFlattenPropFieldsIntoProps() {
        store.transaction {
            writer.applyRemote(Table.PAGES, jsonOf("id" to P, "version" to 1, "title" to "T", "prop:abc" to 3, "prop:gone" to null, "change_seq" to 9), HashSet())
        }
        val p = store.get(Table.PAGES, P)!!
        assertEquals(JsonPrimitive(3), p.obj("props")["abc"])
        assertFalse(p.obj("props").containsKey("gone"))
        assertFalse(p.containsKey("change_seq"))
    }

    @Test
    fun badIdsAndFieldsAreRefusedWholesale() {
        try { writer.apply(RowPatch.upsert(Table.PAGES, "NOT-A-UUID", "title" to "x")); error("should fail") } catch (e: InvalidChange) {}
        try {
            writer.apply(RowPatch.upsert(Table.PAGES, P, "title" to "ok"), RowPatch.upsert(Table.BLOCKS, B, "nope" to 1))
            error("should fail")
        } catch (e: InvalidChange) {}
        assertNull("all or nothing", store.get(Table.PAGES, P))
        assertEquals(0, store.outboxCount())
    }

    @Test
    fun searchIndexFollowsEdits() {
        writer.apply(RowPatch.upsert(Table.PAGES, P, "title" to "Garden plan"), block("roses and tulips"))
        assertEquals(listOf(P), store.searchIndex(listOf("gard"), 10).map { it.pageId })
        assertEquals(listOf(P), store.searchIndex(listOf("tul"), 10).map { it.pageId })
        writer.apply(RowPatch.delete(Table.PAGES, P))
        assertTrue(store.searchIndex(listOf("gard"), 10).isEmpty())
    }

    @Test
    fun restoringAPageBringsBackItsGroup() {
        writer.apply(RowPatch.upsert(Table.PAGES, P, "title" to "T"), block("x"))
        // The server cascaded a delete with one stamp.
        val stamp = "2026-12-12T00:00:00.000Z"
        store.put(Table.PAGES, store.get(Table.PAGES, P)!!.merged(mapOf("deleted_at" to JsonPrimitive(stamp))))
        store.put(Table.BLOCKS, store.get(Table.BLOCKS, B)!!.merged(mapOf("deleted_at" to JsonPrimitive(stamp))))
        writer.apply(RowPatch.upsert(Table.PAGES, P, "title" to "T again"))
        assertTrue(store.get(Table.BLOCKS, B)!!.isLive)
        assertTrue(store.get(Table.PAGES, P)!!.isLive)
        assertEquals("T again", store.get(Table.PAGES, P)!!["title"]!!.jsonPrimitive.content)
    }
}
