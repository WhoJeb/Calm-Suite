package app.calm.notes.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.time.ZoneId

/** Runs every case of Calm Notes/shared/test-vectors/query.json against the Kotlin port. */
@RunWith(Parameterized::class)
class QueryVectorsTest(private val name: String, private val case: JsonObject) {

    companion object {
        private val v = Vectors.load("query.json")

        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun data(): List<Array<Any>> = v["cases"]!!.jsonArray.map { arrayOf(it.jsonObject.str("name") ?: "?", it.jsonObject) }
    }

    @Test
    fun run() {
        val db = v["database"]!!.jsonObject
        val properties = db["properties"]!!.jsonArray.map { PropertyDef.from(it.jsonObject) }
        val rows = db["rows"]!!.jsonArray.map { QueryRow.from(it.jsonObject) }
        val ctx = QueryContext(today = v.str("today")!!, zone = ZoneId.of("UTC"))
        val got = Query.rows(rows, properties, case["filter"], Query.sortsOf(case), ctx).map { it.id }
        assertEquals(case["expected"]!!.jsonArray.map { it.jsonPrimitive.content }, got)
    }
}
