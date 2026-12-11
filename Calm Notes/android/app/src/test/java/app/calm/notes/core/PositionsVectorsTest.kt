package app.calm.notes.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** Runs every case of Calm Notes/shared/test-vectors/positions.json (between, chains, sort). */
@RunWith(Parameterized::class)
class PositionsVectorsTest(private val name: String, private val kind: String, private val case: JsonObject) {

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{1}: {0}")
        fun data(): List<Array<Any>> {
            val v = Vectors.load("positions.json")
            return listOf("between", "chains", "sort").flatMap { k ->
                v[k]!!.jsonArray.map { arrayOf(it.jsonObject.str("name") ?: "?", k, it.jsonObject) }
            }
        }
    }

    private fun opt(key: String) = case.str(key)

    @Test
    fun run() {
        when (kind) {
            "between" -> {
                if (case.bool("error")) {
                    try {
                        Positions.between(opt("a"), opt("b")); fail("expected an error")
                    } catch (e: Positions.BadKey) { /* expected */ }
                } else {
                    assertEquals(opt("expected"), Positions.between(opt("a"), opt("b")))
                }
            }
            "chains" -> {
                val expected = case["expected"]!!.jsonArray.map { it.jsonPrimitive.content }
                val startA = opt("start_a"); val startB = opt("start_b")
                var a = startA; var b = startB
                val got = ArrayList<String>()
                repeat(expected.size) {
                    val k = Positions.between(a, b)
                    got += k
                    when (case.str("move")) {
                        "append" -> a = k
                        "prepend" -> b = k
                        "insert_after_a" -> b = k
                        "insert_before_b" -> a = k
                    }
                }
                assertEquals(expected, got)
            }
            "sort" -> {
                val items = case["items"]!!.jsonArray.map { it.jsonObject }
                val sorted = Positions.sorted(items, { it.str("position")!! }, { it.str("id")!! })
                assertEquals(case["expected"]!!.jsonArray.map { (it as JsonPrimitive).content }, sorted.map { it.str("id") })
            }
        }
    }
}
