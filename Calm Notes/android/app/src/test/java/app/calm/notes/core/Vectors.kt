package app.calm.notes.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File

/**
 * Loads the shared test vectors (`Calm Notes/shared/test-vectors`), so the phone
 * runs exactly the cases the server, the editor and the Mac run. The folder is
 * passed in by Gradle as the system property `calm.vectors`.
 */
object Vectors {
    fun load(name: String): JsonObject {
        val dir = System.getProperty("calm.vectors") ?: error("calm.vectors is not set (run through Gradle)")
        return NotesJson.parseToJsonElement(File(dir, name).readText()).jsonObject
    }
}
