package app.calm.notes.core

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** Runs every case of Calm Notes/shared/test-vectors/formula.json against the Kotlin port. */
@RunWith(Parameterized::class)
class FormulaVectorsTest(private val name: String, private val case: JsonObject) {

    companion object {
        private val v = Vectors.load("formula.json")

        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun data(): List<Array<Any>> = v["cases"]!!.jsonArray.map { arrayOf(it.jsonObject.str("name") ?: "?", it.jsonObject) }

        /** The vectors' props: name → {type, value} (value null = empty). */
        private val props: Map<String, Any?> = v["props"]!!.jsonObject.mapValues { (_, tv) ->
            val o = tv.jsonObject
            val value = o["value"]
            if (value == null || value is JsonNull) null else when (o.str("type")) {
                "number" -> (value as JsonPrimitive).doubleOrNull
                "bool" -> (value as JsonPrimitive).booleanOrNull
                "date" -> DateValue.parse((value as JsonPrimitive).content)
                else -> (value as JsonPrimitive).content
            }
        }

        /** A result in the vectors' {type, value} shape, as a comparable string. */
        fun shape(v: Any?): String = when (v) {
            null -> "null"
            is Double -> "number:" + (if (v == 0.0) 0.0 else v)
            is String -> "string:$v"
            is Boolean -> "bool:$v"
            is DateValue -> "date:$v"
            else -> "?:$v"
        }

        fun expected(r: kotlinx.serialization.json.JsonElement?): String {
            val o = r as? JsonObject ?: return "null"
            val value = o["value"] as JsonPrimitive
            return when (o.str("type")) {
                "number" -> "number:" + value.doubleOrNull!!.let { if (it == 0.0) 0.0 else it }
                "bool" -> "bool:" + value.booleanOrNull
                else -> o.str("type") + ":" + value.content
            }
        }
    }

    @Test
    fun run() {
        val ctx = FormulaContext(MapProps(props), v.str("now")!!, v.str("today")!!)
        assertEquals(case.str("expression"), expected(case["result"]), shape(Formula.evaluate(case.str("expression")!!, ctx)))
    }
}
