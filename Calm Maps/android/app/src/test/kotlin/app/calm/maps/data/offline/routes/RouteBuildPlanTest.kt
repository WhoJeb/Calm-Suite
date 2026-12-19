package app.calm.maps.data.offline.routes

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteBuildPlanTest {
    @Test
    fun `nine steps, Valhalla's stages in order and each named once`() {
        assertEquals(9, RouteBuildPlan.ALL.size)
        assertEquals(RouteBuildPlan.ALL.size, RouteBuildPlan.ALL.map { it.key }.toSet().size)
        val stages = listOf(
            "initialize", "parseways", "parserelations", "parseareaways", "parsenodes", "buildareas", "constructedges", "build",
            "enhance", "filter", "transit", "bss", "hierarchy", "shortcuts", "restrictions", "elevation", "validate", "cleanup",
        )
        // The groups cover every stage from initialize to cleanup without a gap.
        var next = 0
        for (step in RouteBuildPlan.TILE_STEPS) {
            assertEquals(stages[next], step.from)
            next = stages.indexOf(step.to) + 1
        }
        assertEquals(stages.size, next)
        assertEquals(3, RouteBuildPlan.number(RouteBuildPlan.TILE_STEPS[1]))
    }

    @Test
    fun `the speed profiles are a week of five-minute factors from Sunday midnight`() {
        val root = Json.parseToJsonElement(RouteBuildPlan.speedProfiles()).jsonObject
        val profiles = root["profiles"]!!.jsonObject
        assertEquals(setOf("motorway", "arterial", "local", "cbd"), profiles.keys)
        for (p in profiles.values) assertEquals(2016, p.jsonArray.size)
        fun at(profile: String, day: Int, hour: Int, minute: Int) =
            profiles[profile]!!.jsonArray[day * 288 + hour * 12 + minute / 5].jsonPrimitive.double
        // Monday 08:00 (day 1): the peak. Sunday 08:00 and Monday 22:00: free flow.
        assertEquals(0.6, at("cbd", 1, 8, 0), 1e-9)
        assertEquals(0.7, at("arterial", 1, 8, 0), 1e-9)
        assertEquals(0.85, at("motorway", 1, 17, 0), 1e-9)
        assertEquals(1.0, at("local", 1, 8, 0), 1e-9)
        assertEquals(1.0, at("cbd", 0, 8, 0), 1e-9)
        assertEquals(1.0, at("arterial", 1, 22, 0), 1e-9)
        // Melbourne's CBD box holds Flinders St at Queen St.
        val cbd = root["cbd"]!!.jsonArray.single().jsonArray.map { it.jsonPrimitive.double }
        assertTrue(144.9620 in cbd[0]..cbd[2] && -37.8190 in cbd[1]..cbd[3])
    }
}
