package app.calm.calendar.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.File
import java.time.ZoneId

/** Runs every case of Calm Calendar/shared/test-vectors/recurrence.json. */
@RunWith(Parameterized::class)
class RecurrenceVectorsTest(private val name: String, private val case: JsonObject) {

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun data(): List<Array<Any>> {
            val all = cases("recurrence.json")
            check(all.isNotEmpty()) { "recurrence.json not found or empty at ${vectorFile("recurrence.json").absolutePath}" }
            return all.map { arrayOf(it["name"].str() ?: "?", it) }
        }

        fun vectorFile(name: String): File {
            val dir = System.getProperty("calm.vectors") ?: "../../shared/test-vectors"
            return File(dir, name)
        }

        fun cases(name: String): List<JsonObject> {
            val f = vectorFile(name)
            if (!f.exists()) return emptyList()
            val root = CalmJson.parseToJsonElement(f.readText()).jsonObject
            return root["cases"]!!.jsonArray.map { it.jsonObject }
        }

        fun strList(o: JsonObject, key: String): List<String?>? =
            (o[key] as? JsonArray)?.map { if (it is JsonNull) null else it.jsonPrimitive.content }

        fun range(c: JsonObject, eventTz: String?, allDay: Boolean): Recurrence.Range {
            val r = c["range"]!!.jsonObject
            val zone = r["timezone"].str() ?: if (allDay) "UTC" else (eventTz ?: "UTC")
            return Recurrence.Range(
                Time.parseLocal(r["from"].str()!!), Time.parseLocal(r["to"].str()!!), ZoneId.of(zone),
            )
        }
    }

    @Test
    fun vector() {
        val c = case
        val e = c["event"]!!.jsonObject
        val allDay = e["all_day"].bool() ?: false
        val series = Recurrence.SeriesInput(
            start = e["start"].str()!!, end = e["end"].str()!!, timezone = e["timezone"].str(),
            allDay = allDay, rrule = e["rrule"].str(), exdates = e["exdates"].strList() ?: emptyList(),
        )
        val overrides = (c["overrides"] as? JsonArray)?.map { it.jsonObject }.orEmpty()
        val inputs = overrides.map {
            Recurrence.OverrideInput(
                recurrenceId = it["recurrence_id"].str()!!, start = it["start"].str(), end = it["end"].str(),
                allDay = it["all_day"].bool(), timezone = it["timezone"].str(),
                cancelled = it["cancelled"].bool() ?: false, detached = it["detached"].bool() ?: false,
            )
        }
        val got = Recurrence.expand(series, inputs, range(c, series.timezone, allDay))
        assertEquals("starts", strList(c, "expected"), got.map { it.start.vectorString() })
        strList(c, "expected_ends")?.let { assertEquals("ends", it, got.map { g -> g.end.vectorString() }) }
        strList(c, "expected_ids")?.let { assertEquals("ids", it, got.map { g -> g.recurrenceId }) }
        strList(c, "expected_titles")?.let { exp ->
            val base = e["title"].str() ?: "Event"
            val titles = got.map { g ->
                overrides.firstOrNull { o -> g.overridden && Time.canonical(o["recurrence_id"].str()!!, allDay) == g.recurrenceId }
                    ?.get("title").str() ?: base
            }
            assertEquals("titles", exp, titles)
        }
    }
}
