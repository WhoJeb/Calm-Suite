package app.calm.maps.data.trips

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** The migration makes exactly the tables Room expects (Room checks them when the upgraded database opens). */
class TripTablesMigrationTest {
    @Test
    fun theMigrationCreatesTheTablesAsRoomExportedThem() {
        val schema = File("schemas/app.calm.maps.data.places.CalmMapsDatabase/2.json")
        val entities = Json.parseToJsonElement(schema.readText()).jsonObject["database"]!!.jsonObject["entities"]!!.jsonArray
        val expected = entities.map { it.jsonObject }
            .filter { it["tableName"]!!.jsonPrimitive.content in setOf("saved_trip", "active_trip") }
            .map { it["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", it["tableName"]!!.jsonPrimitive.content) }
        assertEquals(expected.sorted(), TripTablesMigration.CREATE.sorted())
    }
}
