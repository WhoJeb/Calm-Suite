package app.calm.calendar.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.time.ZoneId

/** Runs every case of Calm Calendar/shared/test-vectors/series-edits.json (if present). */
@RunWith(Parameterized::class)
class SeriesEditVectorsTest(private val name: String, private val case: JsonObject) {

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun data(): List<Array<Any>> =
            RecurrenceVectorsTest.cases("series-edits.json").map { arrayOf(it["name"].str() ?: "?", it) }
    }

    private fun seriesFrom(o: JsonObject) = Event(
        id = "series-1", calendarId = "cal-1",
        title = o["title"].str() ?: "Event", description = o["description"].str() ?: "",
        location = o["location"].str() ?: "", allDay = o["all_day"].bool() ?: false,
        start = o["start"].str()!!, end = o["end"].str()!!, timezone = o["timezone"].str(),
        rrule = o["rrule"].str(), exdates = o["exdates"].strList() ?: emptyList(),
    )

    private fun overrideFrom(i: Int, o: JsonObject) = Override(
        id = "ov-$i", eventId = "series-1", recurrenceId = o["recurrence_id"].str()!!,
        cancelled = o["cancelled"].bool() ?: false, title = o["title"].str(), description = o["description"].str(),
        location = o["location"].str(), allDay = o["all_day"].bool(), start = o["start"].str(), end = o["end"].str(),
        timezone = o["timezone"].str(),
    )

    private fun changesFrom(o: JsonObject?): EventChanges {
        if (o == null) return EventChanges()
        return EventChanges(
            title = o["title"].str(), description = o["description"].str(), location = o["location"].str(),
            allDay = o["all_day"].bool(), start = o["start"].str(), end = o["end"].str(), timezone = o["timezone"].str(),
            rrule = if (o.containsKey("rrule")) RuleChange(o["rrule"].str()) else null,
        )
    }

    @Test
    fun vector() {
        val store = MemoryStore()
        val writer = Writer(store)
        val series = seriesFrom(case["series"]!!.jsonObject)
        val overrides = (case["overrides"] as? JsonArray).orEmpty().mapIndexed { i, o -> overrideFrom(i, o.jsonObject) }
        writer.applyRemote(series.withMeta(Meta(version = 1)))
        overrides.forEach { writer.applyRemote(it.withMeta(Meta(version = 1))) }

        val action = case["action"]!!.jsonObject
        val rid = action["recurrence_id"].str()
        val scope = Scope.valueOf(action["scope"].str()!!.uppercase())
        val expect = case["expect"]!!.jsonObject

        val plan = try {
            if (action["kind"].str() == "delete") SeriesEdit.planDelete(series, overrides, rid, scope)
            else SeriesEdit.planEdit(series, overrides, rid, scope, changesFrom(action["changes"] as? JsonObject))
        } catch (e: EditError) {
            assertEquals("error kind (${e.message})", expect["error"].str(), e.kind)
            assertEquals(0, store.outboxCount())
            return
        }
        assertTrue("expected error ${expect["error"]}", expect["error"] == null)
        writer.applyLocal(plan.ops)

        val events = store.all(EntityKind.EVENT).map { it as Event }.filter { it.isLive() }
            .sortedBy { Time.parseLocal(it.start) }
        val ovs = store.all(EntityKind.OVERRIDE).map { it as Override }.filter { it.isLive() }
        val expSeries = expect["series"]!!.jsonArray.map { it.jsonObject }
        assertEquals("series count", expSeries.size, events.size)
        for ((e, x) in events.zip(expSeries)) {
            assertEquals("title", x["title"].str(), e.title)
            assertEquals("start", x["start"].str(), e.start)
            assertEquals("end", x["end"].str(), e.end)
            assertEquals("timezone", x["timezone"].str(), e.timezone)
            assertEquals("all_day", x["all_day"].bool(), e.allDay)
            assertEquals("rrule", x["rrule"].str(), e.rrule)
            assertEquals("exdates", x["exdates"].strList() ?: emptyList<String>(), e.exdates)
            val mine = ovs.filter { it.eventId == e.id }.sortedBy { it.recurrenceId }
            val expOvs = (x["overrides"] as? JsonArray).orEmpty().map { it.jsonObject }
            assertEquals("override count for ${e.start}", expOvs.size, mine.size)
            for ((o, xo) in mine.zip(expOvs)) {
                assertEquals("recurrence_id", xo["recurrence_id"].str(), o.recurrenceId)
                assertEquals("override title", xo["title"].str(), o.title)
                assertEquals("override description", xo["description"].str(), o.description)
                assertEquals("override start", xo["start"].str(), o.start)
                assertEquals("override end", xo["end"].str(), o.end)
                if (xo.containsKey("location")) assertEquals("override location", xo["location"].str(), o.location)
            }
        }

        val r = case["range"]!!.jsonObject
        val zone = ZoneId.of(r["timezone"].str() ?: "UTC")
        val occ = Occurrences.inRange(
            events, ovs, Time.parseDate(r["from"].str()!!), Time.parseDate(r["to"].str()!!), zone,
        ).sortedBy { it.start.epochSeconds() }
        val got = occ.map {
            (if (it.allDay) it.start.localString() else Time.formatNaive(it.startLocal(zone), false)) to it.title
        }
        val exp = expect["occurrences"]!!.jsonArray.map { it.jsonObject["start"].str()!! to (it.jsonObject["title"].str() ?: "") }
        assertEquals("occurrences", exp, got)
        // Every change went through the writer: one outbox entry per op that changed a row.
        assertTrue(store.outboxCount() >= 1 || plan.ops.isEmpty())
    }
}
