package app.calm.calendar.core

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WriterTest {
    private val store = MemoryStore()
    private val writer = Writer(store)

    private val cal = Calendar("c1", "Work", glyph = "■")
    private val ev = Event("e1", "c1", "Standup", start = "2027-01-04T09:00:00", end = "2027-01-04T09:15:00", timezone = "Europe/London")

    @Test
    fun createGetsVersionOneAndAFullOutboxEntry() {
        writer.put(cal)
        val row = store.get(EntityKind.CALENDAR, "c1")!!
        assertEquals(1, row.meta.version)
        assertTrue(row.meta.createdAt.endsWith("Z"))
        val box = store.outbox().single()
        assertEquals("upsert", box.op)
        assertEquals(0, box.baseVersion)
        assertEquals(cal.fields(), parseObject(box.fields))
    }

    @Test
    fun updateBumpsVersionAndSendsOnlyChangedFields() {
        writer.put(cal); writer.put(ev)
        store.removeOutbox(store.outbox().map { it.mutationId })
        writer.put(ev.copy(title = "Daily sync", location = "Room 4"))
        val row = store.get(EntityKind.EVENT, "e1")!!
        assertEquals(2, row.meta.version)
        val box = store.outbox().single()
        assertEquals(1, box.baseVersion)
        assertEquals(buildJsonObject { put("title", JsonPrimitive("Daily sync")); put("location", JsonPrimitive("Room 4")) }, parseObject(box.fields))
    }

    @Test
    fun unchangedPutWritesNothing() {
        writer.put(ev)
        val n = writer.put(ev)
        assertEquals(0, n)
        assertEquals(1, store.outboxCount())
        assertEquals(1, store.get(EntityKind.EVENT, "e1")!!.meta.version)
    }

    @Test
    fun deletingACalendarCascadesAsSeparateMutations() {
        writer.put(cal); writer.put(ev)
        writer.put(Override("o1", "e1", "2027-01-11T09:00:00", title = "Special"))
        store.removeOutbox(store.outbox().map { it.mutationId })
        writer.delete(EntityKind.CALENDAR, "c1")
        val deletes = store.outbox()
        assertEquals(listOf("override" to "o1", "event" to "e1", "calendar" to "c1"), deletes.map { it.entity to it.rowId })
        assertTrue(deletes.all { it.op == "delete" && it.fields == "{}" })
        assertNotNull(store.get(EntityKind.EVENT, "e1")!!.meta.deletedAt)
        assertNotNull(store.get(EntityKind.OVERRIDE, "o1")!!.meta.deletedAt)
    }

    @Test
    fun opsApplyInOneTransaction() {
        val failing = object : Store by store {
            override fun put(row: SyncRow) { if (row.id == "boom") error("boom"); store.put(row) }
            override fun <T> transaction(block: () -> T): T = store.transaction(block)
        }
        val w = Writer(failing)
        w.put(cal)
        try {
            w.applyLocal(listOf(Writer.Op.Put(ev), Writer.Op.Put(ev.copy(id = "boom"))))
        } catch (e: IllegalStateException) { /* expected */ }
        assertNull(store.get(EntityKind.EVENT, "e1"))
        assertEquals(1, store.outboxCount())
    }

    @Test
    fun remoteRowsReplaceWithoutOutbox() {
        writer.applyRemote(ev.withMeta(Meta(version = 7, updatedAt = "2027-01-01T00:00:00.000000Z")))
        assertEquals(7, store.get(EntityKind.EVENT, "e1")!!.meta.version)
        assertEquals(0, store.outboxCount())
    }

    @Test
    fun remoteRowIsRebasedUnderPendingLocalFields() {
        writer.applyRemote(ev.withMeta(Meta(version = 1)))
        writer.put(ev.copy(title = "Mine"))
        // Another device moved it and renamed it; my pending title wins locally until pushed.
        writer.applyRemote(ev.copy(title = "Theirs", location = "Room 9").withMeta(Meta(version = 2)))
        val row = store.get(EntityKind.EVENT, "e1") as Event
        assertEquals("Mine", row.title)
        assertEquals("Room 9", row.location)
        assertEquals(2, row.meta.version)
        assertEquals(1, store.outboxCount())
    }

    @Test
    fun pendingDeleteSurvivesARemoteUpdate() {
        writer.applyRemote(ev.withMeta(Meta(version = 1)))
        writer.delete(EntityKind.EVENT, "e1")
        writer.applyRemote(ev.copy(title = "Theirs").withMeta(Meta(version = 2)))
        assertNotNull(store.get(EntityKind.EVENT, "e1")!!.meta.deletedAt)
    }

    @Test
    fun seededRowsStayOutOfTheOutboxUntilEdited() {
        store.put(cal.withMeta(Meta(version = 1, seeded = true)))
        store.put(ev.withMeta(Meta(version = 1, seeded = true)))
        assertEquals(0, store.outboxCount())
        writer.put(ev.copy(title = "Edited"))
        val box = store.outbox().single()
        assertEquals(0, box.baseVersion)
        assertEquals("c1", parseObject(box.fields)["calendar_id"].str()) // a full create
        assertTrue(!store.get(EntityKind.EVENT, "e1")!!.meta.seeded)
        // Deleting a seeded, never-synced calendar removes it locally without an outbox entry.
        writer.delete(EntityKind.CALENDAR, "c1")
        assertNull(store.get(EntityKind.CALENDAR, "c1"))
    }

    @Test
    fun hidingACalendarIsLocalOnly() {
        writer.put(cal)
        writer.setCalendarHidden("c1", true)
        assertEquals(1, store.outboxCount())
        assertTrue((store.get(EntityKind.CALENDAR, "c1") as Calendar).hidden)
        writer.applyRemote(cal.copy(name = "Job").withMeta(Meta(version = 2)))
        assertTrue((store.get(EntityKind.CALENDAR, "c1") as Calendar).hidden)
    }

    @Test
    fun overrideNullsMeanInherit() {
        val o = Override("o1", "e1", "2027-01-11T09:00:00", title = "Special")
        val f = o.fields()
        assertEquals(kotlinx.serialization.json.JsonNull, f["location"])
        val back = Override("o1").applyFields(f)
        assertEquals(o, back)
    }
    // ---- labels ----

    private val work = Label("l1", "Work", "#3F6C8C")
    private val home = Label("l2", "Home", "#4D7A55")

    @Test
    fun labelsAreCreatedRenamedAndRecolouredWithOnlyChangedFields() {
        writer.put(work)
        assertEquals(work.fields(), parseObject(store.outbox().single().fields))
        store.removeOutbox(store.outbox().map { it.mutationId })
        writer.put(work.copy(name = "Job"))
        writer.put(work.copy(name = "Job", colour = "#9A4F3F"))
        val box = store.outbox()
        assertEquals(listOf("""{"name":"Job"}""", """{"colour":"#9A4F3F"}"""), box.map { it.fields })
        assertEquals(listOf(1L, 2L), box.map { it.baseVersion })
        assertEquals(3, store.get(EntityKind.LABEL, "l1")!!.meta.version)
    }

    @Test
    fun deletingALabelTakesItOffEventsAndOverridesAsSeparateMutations() {
        writer.put(cal); writer.put(work); writer.put(home)
        writer.put(ev.copy(labelIds = listOf("l1", "l2")))
        writer.put(ev.copy(id = "e2", labelIds = listOf("l2"))) // untouched by the delete
        writer.put(Override("o1", "e1", "2027-01-11T09:00:00", labelIds = listOf("l1")))
        writer.put(Override("o2", "e1", "2027-01-18T09:00:00", title = "Inherits labels")) // label_ids null
        store.removeOutbox(store.outbox().map { it.mutationId })

        writer.deleteLabel("l1")

        val box = store.outbox()
        assertEquals(listOf("event" to "e1", "override" to "o1", "label" to "l1"), box.map { it.entity to it.rowId })
        assertEquals(listOf("upsert", "upsert", "delete"), box.map { it.op })
        assertEquals("""{"label_ids":["l2"]}""", box[0].fields)
        assertEquals("""{"label_ids":[]}""", box[1].fields)
        assertEquals(listOf("l2"), (store.get(EntityKind.EVENT, "e1") as Event).labelIds)
        assertEquals(emptyList<String>(), (store.get(EntityKind.OVERRIDE, "o1") as Override).labelIds)
        assertNull((store.get(EntityKind.OVERRIDE, "o2") as Override).labelIds)
        assertNotNull(store.get(EntityKind.LABEL, "l1")!!.meta.deletedAt)
        // Deleting again is a no-op.
        assertEquals(0, writer.deleteLabel("l1"))
        assertEquals(3, store.outboxCount())
    }

    @Test
    fun deletingALabelLeavesUntouchedSampleRowsLocal() {
        store.put(cal.withMeta(Meta(version = 1, seeded = true)))
        store.put(work.withMeta(Meta(version = 1, seeded = true)))
        store.put(ev.copy(labelIds = listOf("l1")).withMeta(Meta(version = 1, seeded = true)))
        writer.put(home)
        writer.put(ev.copy(id = "e2", labelIds = listOf("l1", "l2"))) // a real event
        store.removeOutbox(store.outbox().map { it.mutationId })

        writer.deleteLabel("l1")

        // Only the real event is uploaded; the sample event changes in place and stays a sample.
        assertEquals(listOf("event" to "e2"), store.outbox().map { it.entity to it.rowId })
        val sample = store.get(EntityKind.EVENT, "e1") as Event
        assertEquals(emptyList<String>(), sample.labelIds)
        assertTrue(sample.meta.seeded)
        assertEquals(1, sample.meta.version)
        assertNull(store.get(EntityKind.LABEL, "l1")) // a seeded label never reached the server
    }
}
