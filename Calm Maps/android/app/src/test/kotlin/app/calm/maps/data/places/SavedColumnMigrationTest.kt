package app.calm.maps.data.places

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

/**
 * Version 5 adds `place.kept` (ADR 0006 amendment 2026-12-20). The migration runs on a real SQLite holding a
 * version 4 database: no row may be lost, every place starts not kept (lists, labels and notes keep them as before),
 * and the table must end up as Room's `schemas/.../5.json` expects, or the app fails to open its database after the
 * update.
 */
class SavedColumnMigrationTest {
    private fun schema(version: Int) = Json.parseToJsonElement(
        File("schemas/app.calm.maps.data.places.CalmMapsDatabase/$version.json").readText(),
    ).jsonObject.getValue("database").jsonObject

    private fun createSql(version: Int): Map<String, String> = schema(version).getValue("entities").jsonArray.associate {
        val table = it.jsonObject.getValue("tableName").jsonPrimitive.content
        table to it.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table)
    }

    private fun database(version: Int): Connection = DriverManager.getConnection("jdbc:sqlite::memory:").also { c ->
        c.createStatement().use { s ->
            s.execute("PRAGMA foreign_keys = ON")
            createSql(version).values.forEach(s::execute)
        }
    }

    private fun Connection.exec(sql: String) = createStatement().use { it.execute(sql) }

    /** `PRAGMA table_info` as (name, type, notnull, default, pk) rows, in column order. */
    private fun Connection.columns(table: String): List<List<String?>> = createStatement().use { s ->
        s.executeQuery("PRAGMA table_info(`$table`)").use { rs ->
            buildList { while (rs.next()) add(listOf(rs.getString("name"), rs.getString("type"), rs.getString("notnull"), rs.getString("dflt_value"), rs.getString("pk"))) }
        }
    }

    private fun Connection.keptById(): Map<String, Int> = createStatement().use { s ->
        s.executeQuery("SELECT id, kept FROM place").use { rs -> buildMap { while (rs.next()) put(rs.getString(1), rs.getInt(2)) } }
    }

    private fun Connection.count(table: String): Int =
        createStatement().use { s -> s.executeQuery("SELECT COUNT(*) FROM `$table`").use { it.next(); it.getInt(1) } }

    private fun Connection.insertPlace(id: String, label: String? = null, note: String? = null) = exec(
        "INSERT INTO place (id, lat, lon, country, source, label, note, correctedByUser, useCount, attributes, addressKey, createdAt, updatedAt) " +
            "VALUES ('$id', -33.9, 151.2, 'AU', 'OSM', ${label?.let { "'$it'" } ?: "NULL"}, ${note?.let { "'$it'" } ?: "NULL"}, 0, 1, '{}', '|', 0, 0)",
    )

    @Test
    fun versionFiveOnlyChangesThePlaceTable() {
        assertEquals(5, SavedPlacesSchema.VERSION)
        val before = createSql(4)
        val after = createSql(5)
        assertEquals(before.keys, after.keys)
        assertEquals(before - "place", after - "place")
    }

    @Test
    fun theMigratedPlaceTableIsTheOneRoomExpects() {
        val migrated = database(4)
        SavedPlacesSchema.STATEMENTS.forEach { migrated.exec(it) }
        val fresh = database(5)
        assertEquals(fresh.columns("place"), migrated.columns("place"))
    }

    @Test
    fun everyRowSurvivesAndNoPlaceStartsKept() {
        val db = database(4)
        db.insertPlace("in-list")
        db.insertPlace("labelled", label = "Mum")
        db.insertPlace("noted", note = "Side gate")
        db.insertPlace("recent")
        db.insertPlace("home", label = "Home")
        db.exec("INSERT INTO saved_list (id, name, colour, icon, hiddenOnMap, position, createdAt) VALUES ('favs', 'Favourites', 'ROSE', 'HEART', 0, 0, 0)")
        db.exec("INSERT INTO place_list (placeId, listId, position) VALUES ('in-list', 'favs', 0)")
        db.exec("INSERT INTO place_role (role, placeId) VALUES ('HOME', 'home')")

        SavedPlacesSchema.STATEMENTS.forEach { db.exec(it) }

        assertEquals(mapOf("in-list" to 0, "labelled" to 0, "noted" to 0, "recent" to 0, "home" to 0), db.keptById())
        assertEquals(1, db.count("place_list"))
        assertEquals(1, db.count("place_role"))
        assertEquals(1, db.count("saved_list"))
        assertEquals(5, db.count("place"))
    }
}
