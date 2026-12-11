package app.calm.notes.core

/**
 * Fractional position keys (spec §3): how siblings stay in order without renumbering.
 *
 * Blocks under one parent, placements under one page, properties, views and
 * favourites are ordered by a short string per row: "a0", "a1", "a0V" … To put a
 * row between two others we make a NEW key that sorts between theirs, and only
 * that one row changes. That matters for sync: moving a card is one small change
 * to one row, so two devices reordering different things never touch the same rows.
 *
 * A straight port of `generateKeyBetween` from the npm package
 * `fractional-indexing` 4.0.0 — the same algorithm the server (Python), the
 * editor (TypeScript) and the Mac (Rust) use; `shared/test-vectors/positions.json`
 * pins it down (PositionsTest).
 *
 * How a key is built: an *integer part* then an optional *fraction*.
 * - The first character says how long the integer part is: "a" = 2 characters
 *   ("a0".."az"), "b" = 3, … and "Z" = 2 going downwards ("Zz" is just below "a0").
 * - The fraction is extra base-62 digits used to squeeze between neighbouring
 *   integers ("a0" < "a0V" < "a1"). It never ends in "0".
 *
 * Keys compare by code point — Kotlin's String.compareTo does exactly that for
 * these ASCII keys ("Z" < "a", "9" < "A"). Ties sort by row id.
 */
object Positions {
    private const val DIGITS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    private const val ZERO = '0'
    private val SMALLEST_INTEGER = "A" + "0".repeat(26)

    class BadKey(message: String) : IllegalArgumentException(message)

    private fun digitIndex(c: Char): Int = DIGITS.indexOf(c).also { if (it < 0) throw BadKey("invalid character in position key: $c") }

    /** A fraction strictly between fractions `a` and `b` (null = no upper bound). */
    private fun midpoint(a: String, b: String?): String {
        if (b != null && a >= b) throw BadKey("$a >= $b")
        if (a.endsWith(ZERO) || (b != null && b.endsWith(ZERO))) throw BadKey("trailing zero")
        if (b != null && b.isNotEmpty()) {
            // Skip the digits both share; the answer keeps that common prefix.
            var n = 0
            while ((a.getOrNull(n) ?: ZERO) == b[n]) n++
            if (n > 0) return b.substring(0, n) + midpoint(a.drop(n), b.substring(n))
        }
        val digitA = if (a.isNotEmpty()) digitIndex(a[0]) else 0
        val digitB = if (b != null && b.isNotEmpty()) digitIndex(b[0]) else DIGITS.length
        if (digitB - digitA > 1) {
            // Room for a digit strictly between: the middle one (halves round up, as JS Math.round).
            return DIGITS[(digitA + digitB + 1) / 2].toString()
        }
        // Consecutive digits: keep a's digit and look for room after it.
        if (b != null && b.length > 1) return b.substring(0, 1)
        return DIGITS[digitA] + midpoint(a.drop(1), null)
    }

    private fun integerLength(head: Char): Int = when (head) {
        in 'a'..'z' -> head - 'a' + 2
        in 'A'..'Z' -> 'Z' - head + 2
        else -> throw BadKey("invalid position key head: $head")
    }

    private fun integerPart(key: String): String {
        if (key.isEmpty()) throw BadKey("empty position key")
        val len = integerLength(key[0])
        if (len > key.length) throw BadKey("invalid position key: $key")
        return key.substring(0, len)
    }

    /** Throws unless `key` is a well-formed position key. */
    fun validate(key: String) {
        if (key.isEmpty()) throw BadKey("a position must be a non-empty string")
        if (key.any { it !in DIGITS }) throw BadKey("invalid character in position key: $key")
        if (key == SMALLEST_INTEGER) throw BadKey("invalid position key: $key")
        val int = integerPart(key)
        if (key.substring(int.length).endsWith(ZERO)) throw BadKey("invalid position key: $key")
    }

    private fun incrementInteger(x: String): String? {
        val head = x[0]
        val digs = x.drop(1).toCharArray()
        var carry = true
        var i = digs.size
        while (carry && i > 0) {
            i--
            val d = digitIndex(digs[i]) + 1
            if (d == DIGITS.length) digs[i] = ZERO else { digs[i] = DIGITS[d]; carry = false }
        }
        if (!carry) return head + String(digs)
        // Every digit rolled over: the next head letter (a longer or shorter integer).
        if (head == 'Z') return "a0"
        if (head == 'z') return null
        val h = head + 1
        val rest = if (h > 'a') String(digs) + ZERO else String(digs).dropLast(1)
        return h + rest
    }

    private fun decrementInteger(x: String): String? {
        val head = x[0]
        val digs = x.drop(1).toCharArray()
        var borrow = true
        var i = digs.size
        while (borrow && i > 0) {
            i--
            val d = digitIndex(digs[i])
            if (d == 0) digs[i] = DIGITS.last() else { digs[i] = DIGITS[d - 1]; borrow = false }
        }
        if (!borrow) return head + String(digs)
        if (head == 'a') return "Zz"
        if (head == 'A') return null
        val h = head - 1
        val rest = if (h < 'Z') String(digs) + 'z' else String(digs).dropLast(1)
        return h + rest
    }

    /**
     * A new key after `a` and before `b` (null = no neighbour on that side).
     * As in fractional-indexing 4.x, `a > b` swaps them; equal keys are an error.
     */
    fun between(a0: String?, b0: String?): String {
        a0?.let(::validate)
        b0?.let(::validate)
        if (a0 != null && b0 != null && a0 == b0) throw BadKey("$a0 == $b0: no key fits between equal keys")
        val (a, b) = if (a0 != null && b0 != null && a0 > b0) b0 to a0 else a0 to b0
        if (a == null && b == null) return "a0"
        if (a == null) {
            val ib = integerPart(b!!)
            val fb = b.substring(ib.length)
            if (ib == SMALLEST_INTEGER) return ib + midpoint("", fb)
            if (ib < b) return ib
            return decrementInteger(ib) ?: throw BadKey("cannot decrement any more")
        }
        if (b == null) {
            val ia = integerPart(a)
            val fa = a.substring(ia.length)
            return incrementInteger(ia) ?: (ia + midpoint(fa, null))
        }
        val ia = integerPart(a)
        val fa = a.substring(ia.length)
        val ib = integerPart(b)
        val fb = b.substring(ib.length)
        if (ia == ib) return ia + midpoint(fa, fb)
        val i = incrementInteger(ia) ?: throw BadKey("cannot increment any more")
        if (i < b) return i
        return ia + midpoint(fa, null)
    }

    /** A key after every key in `existing` ("append at the end"). */
    fun after(existing: Collection<String>): String = between(existing.maxOrNull(), null)

    /** A key before every key in `existing`. */
    fun before(existing: Collection<String>): String = between(null, existing.minOrNull())

    /** Sort siblings by (position, id); the id breaks ties so every device agrees. */
    fun <T> sorted(items: List<T>, position: (T) -> String, id: (T) -> String): List<T> =
        items.sortedWith(compareBy<T>({ position(it) }, { id(it) }))
}
