package app.calm.notes.core

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sign

/*
 * The formula language (spec §8), in Kotlin.
 *
 * A port of the editor package's `formula.ts` (which the Mac uses). The server
 * evaluates the same expressions in Python; all three must give the same answer
 * for every case in `shared/test-vectors/formula.json`, whose header is the full
 * rulebook (FormulaVectorsTest runs them). Why a port and not the JavaScript in
 * a hidden WebView: database lists and boards are native Compose screens, and a
 * synchronous Kotlin evaluator can be unit-tested on the JVM against the vectors.
 *
 * Three classic stages:
 *   1. tokenise: "1 + prop(\"A\")" → [num 1] [op +] [ident prop] [(] [str A] [)]
 *   2. parse:    tokens → a tree that encodes precedence (recursive descent)
 *   3. evaluate: walk the tree with the row's property values.
 * Any error (bad syntax, wrong types, division by zero, unknown property)
 * becomes `null`, which the UI renders as an em dash.
 *
 * Values while evaluating are plain Kotlin values: Double, String, Boolean,
 * [DateValue], or null for empty.
 */

/** A calendar date, optionally with a wall-clock time (no zone: local). */
data class DateValue(val year: Int, val month: Int, val day: Int, val hour: Int, val minute: Int, val hasTime: Boolean) {
    /** Minutes since 1970-01-01 00:00, treating the wall clock as if it were UTC (no DST). */
    fun toMinutes(): Long = LocalDateTime.of(year, month, day, hour, minute).toEpochSecond(ZoneOffset.UTC) / 60

    /** 0 = Monday … 6 = Sunday. */
    fun weekday(): Int = LocalDate.of(year, month, day).dayOfWeek.value - 1

    override fun toString(): String {
        val date = "%04d-%02d-%02d".format(year, month, day)
        return if (hasTime) date + "T%02d:%02d".format(hour, minute) else date
    }

    companion object {
        private val RE = Regex("^(\\d{4})-(\\d{2})-(\\d{2})(?:[T ](\\d{2}):(\\d{2})(?::\\d{2}(?:\\.\\d+)?)?)?$")

        /** Parse "YYYY-MM-DD" or "YYYY-MM-DDTHH:MM" (seconds ignored); null if not a valid date. */
        fun parse(s: String): DateValue? {
            val m = RE.find(s) ?: return null
            val hasTime = m.groupValues[4].isNotEmpty()
            val v = DateValue(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(),
                if (hasTime) m.groupValues[4].toInt() else 0, if (hasTime) m.groupValues[5].toInt() else 0, hasTime)
            return runCatching { v.toMinutes(); v }.getOrNull()
        }

        fun fromMinutes(total: Long, hasTime: Boolean): DateValue {
            val d = LocalDateTime.ofEpochSecond(total * 60, 0, ZoneOffset.UTC)
            return DateValue(d.year, d.monthValue, d.dayOfMonth, if (hasTime) d.hour else 0, if (hasTime) d.minute else 0, hasTime)
        }
    }
}

/** How prop("Name") finds values: names are case-sensitive. */
interface PropLookup {
    fun has(name: String): Boolean
    fun get(name: String): Any?
}

/** A plain map of names to formula values. */
class MapProps(private val map: Map<String, Any?>) : PropLookup {
    override fun has(name: String) = map.containsKey(name)
    override fun get(name: String) = map[name]
}

data class FormulaContext(val props: PropLookup, val now: String, val today: String)

/** Thrown for every evaluation error; caught at the top and turned into null. */
class FormulaError(message: String) : RuntimeException(message)

/** A formula refers to itself (directly or through another formula). */
class FormulaCycle : RuntimeException("a formula refers to itself")

private fun fail(message: String): Nothing = throw FormulaError(message)

object Formula {
    // ---------------------------------------------------------------- 1. tokens

    private sealed interface Token {
        data class Num(val value: Double) : Token
        data class Str(val value: String) : Token
        data class Ident(val value: String) : Token
        data class Op(val value: String) : Token
        data object End : Token
    }

    // Longest operators first, so ">=" is not read as ">" then "=".
    private val OPERATORS = listOf("==", "!=", ">=", "<=", ">", "<", "+", "-", "*", "/", "%", "(", ")", ",")
    private val NUMBER = Regex("^[0-9]+(\\.[0-9]+)?")
    private val IDENT = Regex("^[A-Za-z_][A-Za-z0-9_]*")

    private fun tokenise(src: String): List<Token> {
        val tokens = ArrayList<Token>()
        var i = 0
        while (i < src.length) {
            val ch = src[i]
            if (ch.isWhitespace()) { i++; continue }
            if (ch in '0'..'9') {
                val m = NUMBER.find(src.substring(i))!!
                tokens += Token.Num(m.value.toDouble()); i += m.value.length; continue
            }
            if (ch == '"') {
                val sb = StringBuilder()
                i++
                while (true) {
                    if (i >= src.length) fail("unterminated string")
                    val c = src[i]
                    if (c == '"') { i++; break }
                    if (c == '\\') {
                        val next = src.getOrNull(i + 1)
                        if (next != '"' && next != '\\') fail("bad escape")
                        sb.append(next); i += 2; continue
                    }
                    sb.append(c); i++
                }
                tokens += Token.Str(sb.toString()); continue
            }
            if (ch.isLetter() && ch.code < 128 || ch == '_') {
                val m = IDENT.find(src.substring(i))!!
                tokens += Token.Ident(m.value); i += m.value.length; continue
            }
            val op = OPERATORS.firstOrNull { src.startsWith(it, i) } ?: fail("unexpected character $ch")
            tokens += Token.Op(op); i += op.length
        }
        tokens += Token.End
        return tokens
    }

    // ---------------------------------------------------------------- 2. parser

    sealed interface Node {
        data class Lit(val value: Any?) : Node
        data class Call(val name: String, val args: List<Node>) : Node
        data class Unary(val op: String, val arg: Node) : Node
        data class Binary(val op: String, val left: Node, val right: Node) : Node
    }

    private class Parser(val tokens: List<Token>) {
        var pos = 0
        fun peek() = tokens[pos]
        fun isOp(v: String) = (peek() as? Token.Op)?.value == v
        fun isWord(v: String) = (peek() as? Token.Ident)?.value == v
        fun expectOp(v: String) { if (!isOp(v)) fail("expected $v"); pos++ }

        fun all(): Node {
            val n = or()
            if (peek() != Token.End) fail("unexpected input after expression")
            return n
        }

        // Loosest first: or < and < not < comparison < + - < * / % < unary minus < call/parens.
        fun or(): Node { var l = and(); while (isWord("or")) { pos++; l = Node.Binary("or", l, and()) }; return l }
        fun and(): Node { var l = not(); while (isWord("and")) { pos++; l = Node.Binary("and", l, not()) }; return l }
        fun not(): Node = if (isWord("not")) { pos++; Node.Unary("not", not()) } else comparison()
        fun comparison(): Node {
            var l = additive()
            while (true) {
                val t = peek() as? Token.Op
                if (t != null && t.value in listOf("==", "!=", ">", ">=", "<", "<=")) { pos++; l = Node.Binary(t.value, l, additive()) } else return l
            }
        }
        fun additive(): Node {
            var l = multiplicative()
            while (isOp("+") || isOp("-")) { val op = (tokens[pos++] as Token.Op).value; l = Node.Binary(op, l, multiplicative()) }
            return l
        }
        fun multiplicative(): Node {
            var l = unary()
            while (isOp("*") || isOp("/") || isOp("%")) { val op = (tokens[pos++] as Token.Op).value; l = Node.Binary(op, l, unary()) }
            return l
        }
        fun unary(): Node = if (isOp("-")) { pos++; Node.Unary("-", unary()) } else primary()
        fun primary(): Node {
            return when (val t = peek()) {
                is Token.Num -> { pos++; Node.Lit(t.value) }
                is Token.Str -> { pos++; Node.Lit(t.value) }
                is Token.Op -> {
                    if (t.value != "(") fail("unexpected \"${t.value}\"")
                    pos++
                    val inner = or()
                    expectOp(")")
                    inner
                }
                is Token.Ident -> {
                    pos++
                    if (t.value == "true") return Node.Lit(true)
                    if (t.value == "false") return Node.Lit(false)
                    // Anything else must be a function call: name(args…)
                    expectOp("(")
                    val args = ArrayList<Node>()
                    if (!isOp(")")) {
                        args += or()
                        while (isOp(",")) { pos++; args += or() }
                    }
                    expectOp(")")
                    Node.Call(t.value, args)
                }
                Token.End -> fail("the formula ends too soon")
            }
        }
    }

    fun parse(src: String): Node = Parser(tokenise(src)).all()

    // ---------------------------------------------------------------- 3. evaluator

    /** Text conversion used by `+` with a string and by concat(). */
    fun toText(v: Any?): String = when (v) {
        null -> ""
        is Boolean -> if (v) "true" else "false"
        is DateValue -> v.toString()
        is Double -> numberText(v)
        is String -> v
        else -> v.toString()
    }

    /** A number as JavaScript's String(n) writes it: 3 (not 3.0), 2.5, 1e+21. */
    fun numberText(n: Double): String {
        if (n == floor(n) && abs(n) < 1e15) return if (n == 0.0) "0" else n.toLong().toString()
        if (n.isNaN()) return "NaN"
        if (n.isInfinite()) return if (n > 0) "Infinity" else "-Infinity"
        val a = abs(n)
        if (a >= 1e-7 && a < 1e21) return BigDecimal(n.toString()).stripTrailingZeros().toPlainString()
        // Exponent form, JS style: "1.5e+21", "1e-7".
        val s = n.toString() // e.g. "1.5E21"
        val (mant, exp) = s.split("E").let { it[0] to it[1].toInt() }
        val m = mant.removeSuffix(".0")
        return m + "e" + (if (exp >= 0) "+" else "-") + abs(exp)
    }

    private fun num(v: Any?): Double = v as? Double ?: fail("expected a number")
    private fun bool(v: Any?): Boolean = v as? Boolean ?: fail("expected true or false")
    private fun str(v: Any?): String = v as? String ?: fail("expected text")
    private fun date(v: Any?): DateValue = v as? DateValue ?: fail("expected a date")
    private fun whole(v: Any?): Long { val n = num(v); if (n != floor(n)) fail("expected a whole number"); return n.toLong() }

    /** Compare strings by Unicode code point (UTF-16 order differs above U+FFFF). */
    fun compareText(a: String, b: String): Int {
        var i = 0; var j = 0
        while (i < a.length && j < b.length) {
            val x = a.codePointAt(i); val y = b.codePointAt(j)
            if (x != y) return if (x < y) -1 else 1
            i += Character.charCount(x); j += Character.charCount(y)
        }
        return when { i < a.length -> 1; j < b.length -> -1; else -> 0 }
    }

    /** == semantics: never errors; same type and same value; null == null. */
    fun equalValues(a: Any?, b: Any?): Boolean {
        if (a == null || b == null) return a == b
        if (a is DateValue || b is DateValue) return a is DateValue && b is DateValue && a.toMinutes() == b.toMinutes()
        if (a is Double && b is Double) return a == b // IEEE: -0.0 == 0.0, as JS ===
        return a::class == b::class && a == b
    }

    private fun order(a: Any?, b: Any?): Int = when {
        a is Double && b is Double -> if (a < b) -1 else if (a > b) 1 else 0
        a is String && b is String -> compareText(a, b)
        a is DateValue && b is DateValue -> a.toMinutes().compareTo(b.toMinutes())
        else -> fail("cannot order these values")
    }

    private val UNIT_MINUTES = mapOf("hours" to 60L, "days" to 1440L, "weeks" to 10080L)

    private fun daysInMonth(year: Int, month: Int) = LocalDate.of(year, month, 1).lengthOfMonth()

    private fun dateAdd(d: DateValue, n: Long, unit: String): DateValue = when (unit) {
        "days", "weeks" -> DateValue.fromMinutes(d.toMinutes() + n * UNIT_MINUTES[unit]!!, d.hasTime)
        // Adding hours to a date-only value turns it into a date-time from 00:00.
        "hours" -> DateValue.fromMinutes(d.toMinutes() + n * 60, true)
        "months", "years" -> {
            val months = if (unit == "months") n else n * 12
            val index = d.year * 12L + (d.month - 1) + months
            val year = Math.floorDiv(index, 12L).toInt()
            val month = Math.floorMod(index, 12L).toInt() + 1
            // Keep the day of month, clamped: Jan 31 + 1 month = Feb 28.
            d.copy(year = year, month = month, day = minOf(d.day, daysInMonth(year, month)))
        }
        else -> fail("unknown unit")
    }

    private fun dateBetween(a: DateValue, b: DateValue, unit: String): Double {
        UNIT_MINUTES[unit]?.let { per -> return ((a.toMinutes() - b.toMinutes()) / per).toDouble() } // Long division truncates toward zero
        if (unit == "months" || unit == "years") {
            var m = (a.year * 12 + a.month) - (b.year * 12 + b.month)
            // A month only counts once the day (and time) of month is reached.
            val cmp = compareValuesBy(a, b, { it.day }, { it.hour }, { it.minute })
            if (m > 0 && cmp < 0) m -= 1
            if (m < 0 && cmp > 0) m += 1
            return (if (unit == "months") m else m / 12).toDouble()
        }
        fail("unknown unit")
    }

    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    private val WEEKDAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

    private fun formatDate(d: DateValue, pattern: String): String {
        val tokens: List<Pair<String, () -> String>> = listOf(
            "YYYY" to { "%04d".format(d.year) },
            "MMM" to { MONTHS[d.month - 1] },
            "ddd" to { WEEKDAYS[d.weekday()] },
            "MM" to { "%02d".format(d.month) },
            "DD" to { "%02d".format(d.day) },
            "HH" to { "%02d".format(d.hour) },
            "mm" to { "%02d".format(d.minute) },
        )
        val out = StringBuilder()
        var i = 0
        outer@ while (i < pattern.length) {
            for ((token, render) in tokens) {
                if (pattern.startsWith(token, i)) { out.append(render()); i += token.length; continue@outer }
            }
            out.append(pattern[i++])
        }
        return out.toString()
    }

    private fun roundTo(n: Double, places: Long): Double {
        val s = sign(n)
        val a = abs(n)
        return if (places >= 0) s * floor(a * 10.0.pow(places.toInt()) + 0.5) / 10.0.pow(places.toInt())
        else s * floor(a / 10.0.pow((-places).toInt()) + 0.5) * 10.0.pow((-places).toInt())
    }

    /** {type, value} input (as in the vectors) → a formula value. */
    fun fromTyped(v: Any?): Any? {
        if (v !is Map<*, *>) return v
        val value = v["value"] ?: return null
        return when (v["type"]) {
            "date" -> DateValue.parse(value.toString()) ?: fail("bad date")
            "number" -> (value as Number).toDouble()
            else -> value
        }
    }

    private class Evaluator(val ctx: FormulaContext) {
        fun eval(node: Node): Any? = when (node) {
            is Node.Lit -> node.value
            is Node.Unary -> { val v = eval(node.arg); if (node.op == "-") -num(v) else !bool(v) }
            is Node.Binary -> binary(node.op, node.left, node.right)
            is Node.Call -> call(node.name, node.args)
        }

        fun binary(op: String, l: Node, r: Node): Any? {
            // and / or short-circuit: the right side is only evaluated when needed.
            if (op == "and") return if (bool(eval(l))) bool(eval(r)) else false
            if (op == "or") return if (bool(eval(l))) true else bool(eval(r))
            val a = eval(l)
            val b = eval(r)
            return when (op) {
                "+" -> if (a is String || b is String) toText(a) + toText(b) else num(a) + num(b)
                "-" -> num(a) - num(b)
                "*" -> num(a) * num(b)
                "/" -> { if (num(b) == 0.0) fail("division by zero"); num(a) / num(b) }
                "%" -> { if (num(b) == 0.0) fail("division by zero"); num(a) % num(b) } // sign of the left side, like JS
                "==" -> equalValues(a, b)
                "!=" -> !equalValues(a, b)
                ">" -> order(a, b) > 0
                ">=" -> order(a, b) >= 0
                "<" -> order(a, b) < 0
                "<=" -> order(a, b) <= 0
                else -> fail("unknown operator $op")
            }
        }

        fun call(name: String, argNodes: List<Node>): Any? {
            // if() is special: only the chosen branch is evaluated.
            if (name == "if") {
                if (argNodes.size != 3) fail("if needs 3 arguments")
                return if (bool(eval(argNodes[0]))) eval(argNodes[1]) else eval(argNodes[2])
            }
            val args = argNodes.map { eval(it) }
            fun arity(n: Int) { if (args.size != n) fail("$name needs $n arguments") }
            return when (name) {
                "prop" -> {
                    arity(1)
                    val key = str(args[0])
                    if (!ctx.props.has(key)) fail("unknown property \"$key\"")
                    fromTyped(ctx.props.get(key))
                }
                "concat" -> args.joinToString("") { toText(it) }
                "length" -> { arity(1); val s = str(args[0]); s.codePointCount(0, s.length).toDouble() }
                "round" -> {
                    if (args.size != 1 && args.size != 2) fail("round needs 1 or 2 arguments")
                    roundTo(num(args[0]), if (args.size == 2) whole(args[1]) else 0)
                }
                "floor" -> { arity(1); floor(num(args[0])) }
                "ceil" -> { arity(1); ceil(num(args[0])) }
                "abs" -> { arity(1); abs(num(args[0])) }
                "min", "max" -> {
                    if (args.isEmpty()) fail("$name needs at least one number")
                    val nums = args.map { num(it) }
                    if (name == "min") nums.reduce { x, y -> minOf(x, y) } else nums.reduce { x, y -> maxOf(x, y) }
                }
                "now" -> { arity(0); DateValue.parse(ctx.now) ?: fail("bad now") }
                "today" -> { arity(0); DateValue.parse(ctx.today) ?: fail("bad today") }
                "empty" -> { arity(1); args[0] == null || args[0] == "" }
                "dateAdd" -> { arity(3); dateAdd(date(args[0]), whole(args[1]), str(args[2])) }
                "dateBetween" -> { arity(3); dateBetween(date(args[0]), date(args[1]), str(args[2])) }
                "formatDate" -> { arity(2); formatDate(date(args[0]), str(args[1])) }
                else -> fail("unknown function $name")
            }
        }
    }

    /** Evaluate to a raw value; null on any error. */
    fun evaluate(expression: String, ctx: FormulaContext): Any? = try {
        val v = Evaluator(ctx).eval(parse(expression))
        if (v is Double && !v.isFinite()) null else v // NaN / ±Infinity
    } catch (e: FormulaError) {
        null
    } catch (e: FormulaCycle) {
        null
    }

    /** Like [evaluate] but says why it failed (for a formula editor's preview). */
    fun check(expression: String, ctx: FormulaContext): Pair<Any?, String?> = try {
        val v = Evaluator(ctx).eval(parse(expression))
        if (v is Double && !v.isFinite()) null to "the result is not a finite number (division by zero?)" else v to null
    } catch (e: FormulaError) {
        null to e.message
    } catch (e: FormulaCycle) {
        null to "a formula refers to itself"
    }

    /** How the UI shows a value: errors and empty as an em dash. */
    fun display(v: Any?): String = when (v) {
        null -> "—"
        is Double -> numberText(v)
        else -> toText(v)
    }
}
