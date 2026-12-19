package app.calm.maps.data.offline

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * The migration to version 3 must create exactly the tables Room expects, or the app fails to open its database
 * after the update. Room writes what it expects into `schemas/` at build time; this holds the migration to it.
 */
class CityDownloadsSchemaTest {
    private fun schema(version: Int) = Json.parseToJsonElement(
        File("schemas/app.calm.maps.data.places.CalmMapsDatabase/$version.json").readText(),
    ).jsonObject.getValue("database").jsonObject

    private fun createSql(version: Int): Map<String, String> = schema(version).getValue("entities").jsonArray.associate {
        val table = it.jsonObject.getValue("tableName").jsonPrimitive.content
        table to it.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table)
    }

    @Test
    fun theMigrationCreatesTheTablesRoomExpects() {
        val expected = createSql(CityDownloadsSchema.VERSION)
        assertEquals(listOf(expected.getValue("city_download"), expected.getValue("city_part")), CityDownloadsSchema.CREATE_STATEMENTS)
    }

    @Test
    fun versionThreeOnlyAddsTheRegistryTables() {
        val before = createSql(CityDownloadsSchema.VERSION - 1)
        val added = createSql(CityDownloadsSchema.VERSION).keys - before.keys
        assertEquals(setOf("city_download", "city_part"), added)
        assertEquals(before, createSql(CityDownloadsSchema.VERSION).filterKeys { it in before.keys })
    }
}
