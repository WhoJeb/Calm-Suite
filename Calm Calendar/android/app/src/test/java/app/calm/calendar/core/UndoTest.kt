package app.calm.calendar.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UndoTest {
    private val store = MemoryStore()
    private val writer = Writer(store)
    private var n = 0
    private val ids = { "new${++n}" }

    private val cal = Calendar("c1", "Work")
    private val ev = Event(
        "e1", "c1", "Standup", start = "2027-01-04T09:00:00", end = "2027-01-04T09:15:00",
        timezone = "Europe/London", rrule = "FREQ=DAILY;COUNT=5",
    )

    /** Do [ops], then undo them; returns the live rows before and after the round trip. */
    private fun roundTrip(ops: () -> Unit): Pair<Map<Undo.Key, SyncRow>, Map<Undo.Key, SyncRow>> {
        val before = Undo.capture(store)
        ops()
        val after = Undo.capture(store)
        writer.applyLocal(Undo.inverse(before, after, ids))
        return before to Undo.capture(store)
    }

    /** Live rows as comparable values: fields, with ids of re-created rows mapped back. */
    private fun contents(rows: Map<Undo.Key, SyncRow>) = rows.values.map { it.kind() to it.fields().toString() }.toSet()

    @Test fun undoCreateDeletesIt() {
        writer.put(cal)
        val (before, now) = roundTrip { writer.put(ev) }
        assertEquals(before.keys, now.keys)
        assertTrue(store.get(EntityKind.EVENT, "e1")!!.meta.deletedAt != null)
    }

    @Test fun undoEditPutsTheOldFieldsBack() {
        writer.put(cal); writer.put(ev)
        val (before, now) = roundTrip { writer.put(ev.copy(title = "Daily sync", location = "Room 4")) }
        assertEquals(before.keys, now.keys)
        assertEquals("Standup", (now.getValue(Undo.Key(EntityKind.EVENT, "e1")) as Event).title)
        assertEquals("", (now.getValue(Undo.Key(EntityKind.EVENT, "e1")) as Event).location)
    }

    @Test fun undoDeleteRecreatesTheSeriesAndItsOverrideUnderNewIds() {
        writer.put(cal); writer.put(ev)
        writer.put(Override("o1", "e1", "2027-01-05T09:00:00", title = "Moved standup"))
        val (_, now) = roundTrip { writer.delete(EntityKind.EVENT, "e1") }
        val events = now.values.filterIsInstance<Event>()
        val ovs = now.values.filterIsInstance<Override>()
        assertEquals(1, events.size)
        assertEquals("Standup", events[0].title)
        assertTrue(events[0].id != "e1")
        assertEquals(events[0].id, ovs.single().eventId)
        assertEquals("Moved standup", ovs.single().title)
    }

    @Test fun undoThisAndFollowingEditRestoresTheSeries() {
        writer.put(cal); writer.put(ev)
        writer.put(Override("o1", "e1", "2027-01-07T09:00:00", location = "Room 1"))
        val before = Undo.capture(store)
        val plan = SeriesEdit.planEdit(
            ev, store.all(EntityKind.OVERRIDE).map { it as Override }, "2027-01-06T09:00:00", Scope.FOLLOWING,
            EventChanges(title = "Planning"),
        )
        writer.applyLocal(plan.ops)
        assertEquals(2, Undo.capture(store).values.count { it is Event })
        writer.applyLocal(Undo.inverse(before, Undo.capture(store), ids))
        val after = Undo.capture(store)
        assertEquals(contents(before), contents(after))
        assertEquals("e1", (after.getValue(Undo.Key(EntityKind.OVERRIDE, "o1")) as Override).eventId)
    }

    @Test fun undoDeleteOneOccurrenceTakesTheExdateOff() {
        writer.put(cal); writer.put(ev)
        val (before, now) = roundTrip {
            writer.applyLocal(SeriesEdit.planDelete(ev, emptyList(), "2027-01-05T09:00:00", Scope.THIS).ops)
        }
        assertEquals(contents(before), contents(now))
        assertEquals(emptyList<String>(), (store.get(EntityKind.EVENT, "e1") as Event).exdates)
    }

    @Test fun undoCalendarDeleteBringsItsEventsBackInTheNewCalendar() {
        writer.put(cal); writer.put(ev)
        val (_, now) = roundTrip { writer.delete(EntityKind.CALENDAR, "c1") }
        val c = now.values.filterIsInstance<Calendar>().single()
        assertEquals("Work", c.name)
        assertEquals(c.id, now.values.filterIsInstance<Event>().single().calendarId)
    }

    @Test fun nothingChangedMeansNoOps() {
        writer.put(cal)
        val s = Undo.capture(store)
        assertEquals(emptyList<Writer.Op>(), Undo.inverse(s, s))
        assertNull(s[Undo.Key(EntityKind.EVENT, "e1")])
    }
}
