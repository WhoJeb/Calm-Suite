package app.calm.maps.data.parking

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * The migration to version 4 must create exactly the table Room expects, or the app fails to open its database after
 * the update. Room writes what it expects into `schemas/` at build time; this holds the migration to it.
 */
class ParkedCarSchemaTest {
    private fun schema(version: Int) = Json.parseToJsonElement(
        File("schemas/app.calm.maps.data.places.CalmMapsDatabase/$version.json").readText(),
    ).jsonObject.getValue("database").jsonObject

    private fun createSql(version: Int): Map<String, String> = schema(version).getValue("entities").jsonArray.associate {
        val table = it.jsonObject.getValue("tableName").jsonPrimitive.content
        table to it.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table)
    }

    @Test
    fun theMigrationCreatesTheTableRoomExpects() {
        assertEquals(4, ParkedCarSchema.VERSION)
        assertEquals(listOf(createSql(4).getValue("parked_car")), ParkedCarSchema.CREATE_STATEMENTS)
    }

    @Test
    fun versionFourOnlyAddsTheParkedCarTable() {
        val before = createSql(3)
        val after = createSql(4)
        assertEquals(setOf("parked_car"), after.keys - before.keys)
        assertEquals(before, after.filterKeys { it in before.keys })
    }
}
