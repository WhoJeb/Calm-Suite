package app.calm.notes.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Board columns and calendar/timeline items, matching the Mac's views.ts. */
class ViewsTest {
    private val status = PropertyDef("st", "Status", "status", jsonOf(
        "options" to listOf(mapOf("id" to "t", "name" to "To do", "glyph" to "○"), mapOf("id" to "d", "name" to "Doing", "glyph" to "◆")),
        "groups" to mapOf("todo" to listOf("t"), "doing" to listOf("d"), "done" to emptyList<String>()),
    ))
    private val date = PropertyDef("dt", "When", "date", JsonObject(emptyMap()))
    private val end = PropertyDef("en", "Until", "date", JsonObject(emptyMap()))
    private val props = listOf(PropertyDef("ti", "Name", "title", JsonObject(emptyMap())), status, date, end)

    private fun row(id: String, vararg values: Pair<String, Any?>) = jsonOf("id" to id, "title" to id.uppercase(), "props" to jsonOf(*values))

    @Test
    fun boardColumnsFollowOptionOrderWithNoValueLastAndOnlyWhenUsed() {
        val g = Views.groupRows(listOf(row("a", "st" to "d"), row("b", "st" to "gone"), row("c", "st" to "t")), status)
        assertEquals(listOf("t", "d", ""), g.map { it.key })
        assertEquals(listOf("No Status"), g.filter { it.option == null }.map { it.label })
        assertEquals(listOf("b"), g.last().rows.map { it.id }) // a deleted option counts as empty
        assertEquals(listOf("t", "d"), Views.groupRows(listOf(row("a", "st" to "d")), status).map { it.key })
    }

    @Test
    fun boardPropertyPrefersTheViewsChoiceThenStatus() {
        assertEquals("st", Views.boardProperty(props, JsonObject(emptyMap()))?.id)
        assertNull(Views.boardProperty(listOf(date), JsonObject(emptyMap())))
        assertEquals(JsonPrimitive("d"), Views.valueForGroup(status, "d"))
        assertNull(Views.valueForGroup(status, ""))
    }

    @Test
    fun calendarItemsSpanDaysAndShowTheStartTime() {
        val items = Views.calendarItems(listOf(
            row("a", "dt" to mapOf("start" to "2026-12-14T09:30", "end" to "2026-12-16T10:00"), "st" to "d"),
            row("b", "dt" to mapOf("start" to "2026-12-15")),
            row("c"),
        ), props, JsonObject(emptyMap()))
        assertEquals(listOf("a", "b"), items.map { it.id })
        assertEquals(CalendarItem("a", "A", "2026-12-14", "2026-12-16", "09:30", "◆", false), items[0])
        assertNull(items[1].end)
    }

    @Test
    fun timelineUsesTheEndPropertyWhenSet() {
        val config = jsonOf("end_property" to "en")
        val items = Views.timelineItems(listOf(
            row("a", "dt" to mapOf("start" to "2026-12-14"), "en" to mapOf("start" to "2026-12-20")),
            row("b", "dt" to mapOf("start" to "2026-12-14"), "en" to mapOf("start" to "2026-12-01")),
            row("c"),
        ), props, config)
        assertEquals(listOf("2026-12-20", "2026-12-14", null), items.map { it.end })
        assertNull(items[2].start)
    }

    @Test
    fun movingADateKeepsItsTimesAndZone() {
        val r = row("a", "dt" to mapOf("start" to "2026-12-14T09:30", "end" to "2026-12-14T10:00", "tz" to "Australia/Adelaide"))
        val v = Views.dateValues(r, props, JsonObject(emptyMap()), "2026-12-18", "2026-12-19")
        assertEquals(jsonOf("start" to "2026-12-18T09:30", "end" to "2026-12-19T10:00", "tz" to "Australia/Adelaide"), v["dt"])
        // A single day stays a single day.
        assertEquals(jsonOf("start" to "2026-12-20", "end" to null, "tz" to null),
            Views.dateValues(row("b", "dt" to mapOf("start" to "2026-12-14")), props, JsonObject(emptyMap()), "2026-12-20", null)["dt"])
        // With an end property the end goes there and the start becomes one day.
        val w = Views.dateValues(r, props, jsonOf("end_property" to "en"), "2026-12-18", "2026-12-22")
        assertEquals("2026-12-18T09:30", w["dt"]!!.let { (it as JsonObject).str("start") })
        assertNull((w["dt"] as JsonObject).str("end"))
        assertEquals("2026-12-22", (w["en"] as JsonObject).str("start"))
    }
}
