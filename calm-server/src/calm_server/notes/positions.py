"""Fractional position keys (spec §3): how siblings stay in order without renumbering.

A list of blocks (or placements, properties, views, favourites) is ordered by a
short string key per row: "a0", "a1", "a0V", … To put a row between two others
we make a NEW key that sorts between their keys, and only that one row changes.
That matters for sync: moving a block is one small change to one row, so two
devices reordering different things never touch the same rows.

This is a straight port of `generateKeyBetween` from the npm package
`fractional-indexing` 4.0.0 (rocicorp), so the server, the TypeScript editor,
the Rust Mac core and Kotlin all make exactly the same keys. The shared vectors
in `Calm Notes/shared/test-vectors/positions.json` pin it down.

How a key is built: an *integer part* then an optional *fraction*.
- The first character says how long the integer part is: "a" = 2 characters
  ("a0".."az"), "b" = 3 ("b00".."bzz"), … and "Z" = 2 going downwards ("Zz" is
  just below "a0"), "Y" = 3, … So appending at the end mostly makes short keys.
- The fraction is extra base-62 digits used when we must squeeze between two
  neighbouring integers ("a0" < "a0V" < "a1"). It never ends in "0", or there
  would be no room left below it.

Keys compare by code point (plain Python string comparison): "Z" < "a" and
"9" < "A". Postgres must use COLLATE "C" for these columns (see models.py).
"""

from __future__ import annotations

DIGITS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
ZERO = DIGITS[0]
SMALLEST_INTEGER = "A" + ZERO * 26  # the integer part we can never go below


class PositionError(ValueError):
    """A malformed key, or two equal keys (there is nothing between them)."""


def _midpoint(a: str, b: str | None) -> str:
    """A fraction string strictly between fractions `a` and `b` (b None = no upper bound).

    `a` may be "" (meaning 0). Both are digit strings without trailing zeros.
    """
    if b is not None and a >= b:
        raise PositionError(f"{a} >= {b}")
    if a[-1:] == ZERO or (b and b[-1:] == ZERO):
        raise PositionError("trailing zero")
    if b:
        # Skip the digits both share; the answer keeps that common prefix.
        n = 0
        while (a[n] if n < len(a) else ZERO) == b[n]:
            n += 1
        if n > 0:
            return b[:n] + _midpoint(a[n:], b[n:])
    digit_a = DIGITS.index(a[0]) if a else 0
    digit_b = DIGITS.index(b[0]) if b is not None else len(DIGITS)
    if digit_b - digit_a > 1:
        # Room for a digit strictly between: take the middle one (JS Math.round: halves go up).
        return DIGITS[(digit_a + digit_b + 1) // 2]
    # Consecutive digits: keep a's digit and look for room after it.
    if b and len(b) > 1:
        return b[:1]
    return DIGITS[digit_a] + _midpoint(a[1:], None)


def _integer_length(head: str) -> int:
    if "a" <= head <= "z":
        return ord(head) - ord("a") + 2
    if "A" <= head <= "Z":
        return ord("Z") - ord(head) + 2
    raise PositionError(f"invalid order key head: {head!r}")


def _validate_integer(integer: str) -> None:
    if len(integer) != _integer_length(integer[0]):
        raise PositionError(f"invalid integer part of order key: {integer}")


def _integer_part(key: str) -> str:
    length = _integer_length(key[0])
    if length > len(key):
        raise PositionError(f"invalid order key: {key}")
    return key[:length]


def validate_key(key: str) -> None:
    """Raise PositionError unless `key` is a well-formed position key."""
    if not isinstance(key, str) or not key:
        raise PositionError("a position must be a non-empty string")
    if any(ch not in DIGITS for ch in key):
        raise PositionError(f"invalid character in order key: {key}")
    if key == SMALLEST_INTEGER:
        raise PositionError(f"invalid order key: {key}")
    integer = _integer_part(key)
    if key[len(integer):][-1:] == ZERO:
        raise PositionError(f"invalid order key: {key}")


def _increment_integer(x: str) -> str | None:
    _validate_integer(x)
    head, digs = x[0], list(x[1:])
    carry = True
    i = len(digs) - 1
    while carry and i >= 0:
        d = DIGITS.index(digs[i]) + 1
        if d == len(DIGITS):
            digs[i] = ZERO
        else:
            digs[i] = DIGITS[d]
            carry = False
        i -= 1
    if not carry:
        return head + "".join(digs)
    # Every digit rolled over: move to the next head letter (a longer or shorter integer).
    if head == "Z":
        return "a" + ZERO
    if head == "z":
        return None
    h = chr(ord(head) + 1)
    if h > "a":
        digs.append(ZERO)
    else:
        digs.pop()
    return h + "".join(digs)


def _decrement_integer(x: str) -> str | None:
    _validate_integer(x)
    head, digs = x[0], list(x[1:])
    borrow = True
    i = len(digs) - 1
    while borrow and i >= 0:
        d = DIGITS.index(digs[i]) - 1
        if d == -1:
            digs[i] = DIGITS[-1]
        else:
            digs[i] = DIGITS[d]
            borrow = False
        i -= 1
    if not borrow:
        return head + "".join(digs)
    if head == "a":
        return "Z" + DIGITS[-1]
    if head == "A":
        return None
    h = chr(ord(head) - 1)
    if h < "Z":
        digs.append(DIGITS[-1])
    else:
        digs.pop()
    return h + "".join(digs)


def key_between(a: str | None, b: str | None) -> str:
    """A new key that sorts after `a` and before `b` (None = no neighbour on that side).

    Like fractional-indexing 4.x, if a > b the two are swapped; equal keys are an error.
    """
    if a is not None:
        validate_key(a)
    if b is not None:
        validate_key(b)
    if a is not None and b is not None:
        if a == b:
            raise PositionError(f"{a} == {b}: no key fits between equal keys")
        if a > b:
            a, b = b, a

    if a is None:
        if b is None:
            return "a" + ZERO
        ib = _integer_part(b)
        fb = b[len(ib):]
        if ib == SMALLEST_INTEGER:
            return ib + _midpoint("", fb)
        if ib < b:
            return ib
        res = _decrement_integer(ib)
        if res is None:
            raise PositionError("cannot decrement any more")
        return res

    if b is None:
        ia = _integer_part(a)
        fa = a[len(ia):]
        i = _increment_integer(ia)
        return ia + _midpoint(fa, None) if i is None else i

    ia = _integer_part(a)
    fa = a[len(ia):]
    ib = _integer_part(b)
    fb = b[len(ib):]
    if ia == ib:
        return ia + _midpoint(fa, fb)
    i = _increment_integer(ia)
    if i is None:
        raise PositionError("cannot increment any more")
    if i < b:
        return i
    return ia + _midpoint(fa, None)


def sort_key(row: dict) -> tuple[str, str]:
    """Sibling order everywhere: (position, id), compared by code point."""
    return (row.get("position") or "", row.get("id") or "")
