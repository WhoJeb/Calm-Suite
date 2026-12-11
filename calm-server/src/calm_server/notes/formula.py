"""The formula language of database properties (spec §8).

A formula property computes a value per row from the row's other properties,
e.g. `if(prop("Done"), "✓", dateBetween(prop("Due"), today(), "days") + " days")`.

It's a tiny, deterministic language, implemented in two steps:

1. **Parse** the expression text into a tree of nodes (a recursive-descent
   parser: one function per precedence level, loosest first: or, and, not,
   comparisons, + -, * / %, unary minus, then numbers/strings/calls/brackets).
   The tree is cached per expression, so 5,000 rows parse it once.
2. **Evaluate** the tree for one row. `and`, `or` and `if` only evaluate the
   side they need (short-circuit), so `false and (1/0 > 1)` is fine.

Any error (bad syntax, wrong types, unknown name, division by zero) makes the
whole result `None`, which the apps show as an em dash. The exact behaviour is
pinned by `shared/test-vectors/formula.json`; the TypeScript editor package
implements the same rules, so the Mac, Android and the server always agree.

Values inside the evaluator are plain Python:
number = float, string = str, bool = bool, date = `FDate`, empty = None.
"""

from __future__ import annotations

import calendar
import math
import re
from dataclasses import dataclass
from datetime import date, datetime, timedelta
from functools import lru_cache
from typing import Any, Callable


class FormulaError(ValueError):
    """Anything that makes a formula fail. It never escapes `evaluate` (that returns None)."""


@dataclass(frozen=True)
class FDate:
    """A date, or a date-time to the minute (local wall clock, no zone)."""

    at: datetime
    has_time: bool

    @classmethod
    def parse(cls, text: str) -> "FDate":
        if len(text) == 10:
            return cls(datetime.strptime(text, "%Y-%m-%d"), False)
        return cls(datetime.strptime(text[:16], "%Y-%m-%dT%H:%M"), True)

    def text(self) -> str:
        return self.at.strftime("%Y-%m-%dT%H:%M") if self.has_time else self.at.strftime("%Y-%m-%d")


Value = float | str | bool | FDate | None


def kind(v: Value) -> str:
    if v is None:
        return "null"
    if isinstance(v, bool):  # check bool before number: in Python True is also an int
        return "bool"
    if isinstance(v, (int, float)):
        return "number"
    if isinstance(v, str):
        return "string"
    return "date"


def to_text(v: Value) -> str:
    """How a value reads when joined into text (`+` with a string, `concat`)."""
    if v is None:
        return ""
    if isinstance(v, bool):
        return "true" if v else "false"
    if isinstance(v, (int, float)):
        if float(v).is_integer() and abs(v) < 1e15:
            return str(int(v))
        return repr(float(v))
    if isinstance(v, FDate):
        return v.text()
    return v


def to_json(v: Value) -> dict[str, Any] | None:
    """`{"type", "value"}` as in formula.json (whole numbers come out as ints)."""
    if v is None:
        return None
    k = kind(v)
    if k == "number":
        return {"type": "number", "value": int(v) if float(v).is_integer() else float(v)}
    if k == "date":
        return {"type": "date", "value": v.text()}
    return {"type": k, "value": v}


def from_json(item: dict[str, Any] | None) -> Value:
    """The reverse of `to_json` (used for the vectors' props)."""
    if item is None or item.get("value") is None:
        return None
    t, v = item["type"], item["value"]
    if t == "number":
        return float(v)
    if t == "date":
        return FDate.parse(v)
    return v


# --------------------------------------------------------------------------
# Tokens and parsing
# --------------------------------------------------------------------------

TOKEN_RE = re.compile(
    r"""\s*(?:
        (?P<number>\d+(?:\.\d+)?)
      | (?P<string>")
      | (?P<name>[A-Za-z_][A-Za-z0-9_]*)
      | (?P<op>==|!=|>=|<=|[-+*/%()<>,])
    )""",
    re.VERBOSE,
)
KEYWORDS = {"true", "false", "and", "or", "not"}


def tokenise(src: str) -> list[tuple[str, Any]]:
    tokens: list[tuple[str, Any]] = []
    pos = 0
    while pos < len(src):
        if src[pos:].strip() == "":
            break
        m = TOKEN_RE.match(src, pos)
        if not m:
            raise FormulaError(f"unexpected character at {pos}")
        if m.group("number"):
            tokens.append(("num", float(m.group("number"))))
            pos = m.end()
        elif m.group("string"):
            # Strings allow only two escapes: \" and \\.
            i, chars = m.end(), []
            while True:
                if i >= len(src):
                    raise FormulaError("unterminated string")
                ch = src[i]
                if ch == '"':
                    i += 1
                    break
                if ch == "\\":
                    nxt = src[i + 1] if i + 1 < len(src) else ""
                    if nxt not in ('"', "\\"):
                        raise FormulaError("unknown escape in string")
                    chars.append(nxt)
                    i += 2
                    continue
                chars.append(ch)
                i += 1
            tokens.append(("str", "".join(chars)))
            pos = i
        elif m.group("name"):
            name = m.group("name")
            tokens.append(("kw" if name in KEYWORDS else "name", name))
            pos = m.end()
        else:
            tokens.append(("op", m.group("op")))
            pos = m.end()
    tokens.append(("end", None))
    return tokens


# Tree nodes are tuples: ("lit", value) | ("call", name, [args]) | ("neg", x) | ("not", x)
# | ("bin", op, left, right). Tuples keep the evaluator a simple `match`-free if-chain.


class _Parser:
    def __init__(self, src: str):
        self.tokens = tokenise(src)
        self.i = 0

    def peek(self) -> tuple[str, Any]:
        return self.tokens[self.i]

    def take(self) -> tuple[str, Any]:
        tok = self.tokens[self.i]
        self.i += 1
        return tok

    def accept(self, kind_: str, value: Any) -> bool:
        if self.peek() == (kind_, value):
            self.i += 1
            return True
        return False

    def expect(self, kind_: str, value: Any) -> None:
        if not self.accept(kind_, value):
            raise FormulaError(f"expected {value!r}")

    def parse(self) -> tuple:
        node = self.or_expr()
        if self.peek()[0] != "end":
            raise FormulaError("unexpected text after the expression")
        return node

    def or_expr(self) -> tuple:
        node = self.and_expr()
        while self.accept("kw", "or"):
            node = ("bin", "or", node, self.and_expr())
        return node

    def and_expr(self) -> tuple:
        node = self.not_expr()
        while self.accept("kw", "and"):
            node = ("bin", "and", node, self.not_expr())
        return node

    def not_expr(self) -> tuple:
        if self.accept("kw", "not"):
            return ("not", self.not_expr())
        return self.comparison()

    def comparison(self) -> tuple:
        node = self.additive()
        while self.peek()[0] == "op" and self.peek()[1] in ("==", "!=", ">", ">=", "<", "<="):
            op = self.take()[1]
            node = ("bin", op, node, self.additive())
        return node

    def additive(self) -> tuple:
        node = self.multiplicative()
        while self.peek()[0] == "op" and self.peek()[1] in ("+", "-"):
            op = self.take()[1]
            node = ("bin", op, node, self.multiplicative())
        return node

    def multiplicative(self) -> tuple:
        node = self.unary()
        while self.peek()[0] == "op" and self.peek()[1] in ("*", "/", "%"):
            op = self.take()[1]
            node = ("bin", op, node, self.unary())
        return node

    def unary(self) -> tuple:
        if self.accept("op", "-"):
            return ("neg", self.unary())
        return self.primary()

    def primary(self) -> tuple:
        kind_, value = self.take()
        if kind_ == "num" or kind_ == "str":
            return ("lit", value)
        if kind_ == "kw" and value in ("true", "false"):
            return ("lit", value == "true")
        if kind_ == "op" and value == "(":
            node = self.or_expr()
            self.expect("op", ")")
            return node
        if kind_ == "name":
            if value not in FUNCTIONS:
                raise FormulaError(f"unknown function {value}")
            self.expect("op", "(")
            args: list[tuple] = []
            if not self.accept("op", ")"):
                args.append(self.or_expr())
                while self.accept("op", ","):
                    args.append(self.or_expr())
                self.expect("op", ")")
            return ("call", value, args)
        raise FormulaError("unexpected token")


@lru_cache(maxsize=512)
def parse(expression: str) -> tuple:
    """Parse once; the same expression for 5,000 rows reuses the tree."""
    return _Parser(expression).parse()


# --------------------------------------------------------------------------
# Evaluation
# --------------------------------------------------------------------------


@dataclass
class Context:
    props: Callable[[str], Value]  # name -> value; raises FormulaError for an unknown name
    now: datetime                  # local wall clock (minute precision)
    today: date


def _num(v: Value) -> float:
    if kind(v) != "number":
        raise FormulaError("expected a number")
    return float(v)


def _date(v: Value) -> FDate:
    if not isinstance(v, FDate):
        raise FormulaError("expected a date")
    return v


def _whole(v: Value) -> int:
    n = _num(v)
    if not n.is_integer():
        raise FormulaError("expected a whole number")
    return int(n)


def _equal(a: Value, b: Value) -> bool:
    if kind(a) != kind(b):
        return False
    if isinstance(a, FDate):
        return a.at == b.at  # same moment (date-only = midnight)
    return a == b


def _order(op: str, a: Value, b: Value) -> bool:
    ka, kb = kind(a), kind(b)
    if ka != kb or ka not in ("number", "string", "date"):
        raise FormulaError(f"can't compare {ka} with {kb}")
    if ka == "date":
        a, b = a.at, b.at
    return {">": a > b, ">=": a >= b, "<": a < b, "<=": a <= b}[op]


def _round(n: float, places: int) -> float:
    s = -1.0 if n < 0 else 1.0
    if places >= 0:
        return s * math.floor(abs(n) * 10 ** places + 0.5) / 10 ** places
    return s * math.floor(abs(n) / 10 ** -places + 0.5) * 10 ** -places


def _add_months(at: datetime, months: int) -> datetime:
    total = at.year * 12 + (at.month - 1) + months
    year, month = divmod(total, 12)
    month += 1
    day = min(at.day, calendar.monthrange(year, month)[1])
    return at.replace(year=year, month=month, day=day)


def date_add(d: FDate, n: int, unit: str) -> FDate:
    if unit == "days":
        return FDate(d.at + timedelta(days=n), d.has_time)
    if unit == "weeks":
        return FDate(d.at + timedelta(weeks=n), d.has_time)
    if unit == "hours":
        return FDate(d.at + timedelta(hours=n), True)
    if unit == "months":
        return FDate(_add_months(d.at, n), d.has_time)
    if unit == "years":
        return FDate(_add_months(d.at, 12 * n), d.has_time)
    raise FormulaError(f"unknown unit {unit}")


def _trunc_div(a: int, b: int) -> int:
    q = abs(a) // abs(b)
    return q if (a >= 0) == (b > 0) else -q


def date_between(a: FDate, b: FDate, unit: str) -> int:
    """a - b in whole units, truncated toward zero."""
    per = {"hours": 60, "days": 1440, "weeks": 10080}
    if unit in per:
        minutes = int((a.at - b.at).total_seconds() // 60)
        return _trunc_div(minutes, per[unit])
    if unit in ("months", "years"):
        m = (a.at.year * 12 + a.at.month) - (b.at.year * 12 + b.at.month)
        rest_a = (a.at.day, a.at.hour, a.at.minute)
        rest_b = (b.at.day, b.at.hour, b.at.minute)
        if m > 0 and rest_a < rest_b:
            m -= 1
        elif m < 0 and rest_a > rest_b:
            m += 1
        return m if unit == "months" else _trunc_div(m, 12)
    raise FormulaError(f"unknown unit {unit}")


def format_date(d: FDate, pattern: str) -> str:
    at = d.at
    tokens = (
        ("YYYY", lambda: f"{at.year:04d}"),
        ("MMM", lambda: calendar.month_abbr[at.month]),
        ("ddd", lambda: calendar.day_abbr[at.weekday()]),
        ("MM", lambda: f"{at.month:02d}"),
        ("DD", lambda: f"{at.day:02d}"),
        ("HH", lambda: f"{at.hour:02d}"),
        ("mm", lambda: f"{at.minute:02d}"),
    )
    out, i = [], 0
    while i < len(pattern):
        for token, render in tokens:
            if pattern.startswith(token, i):
                out.append(render())
                i += len(token)
                break
        else:
            out.append(pattern[i])
            i += 1
    return "".join(out)


def _call(name: str, args: list[tuple], ctx: Context) -> Value:
    ev = lambda node: _eval(node, ctx)  # noqa: E731  (short helper)

    def values(min_n: int, max_n: int | None) -> list[Value]:
        if len(args) < min_n or (max_n is not None and len(args) > max_n):
            raise FormulaError(f"{name}: wrong number of arguments")
        return [ev(a) for a in args]

    if name == "if":
        if len(args) != 3:
            raise FormulaError("if needs 3 arguments")
        cond = ev(args[0])
        if not isinstance(cond, bool):
            raise FormulaError("if: the condition must be true or false")
        return ev(args[1] if cond else args[2])
    if name == "prop":
        (key,) = values(1, 1)
        if not isinstance(key, str):
            raise FormulaError("prop needs a property name")
        return ctx.props(key)
    if name == "concat":
        return "".join(to_text(v) for v in values(0, None))
    if name == "length":
        (s,) = values(1, 1)
        if not isinstance(s, str):
            raise FormulaError("length needs text")
        return float(len(s))  # Python counts code points, as the spec wants
    if name == "round":
        vs = values(1, 2)
        places = _whole(vs[1]) if len(vs) == 2 else 0
        return _round(_num(vs[0]), places)
    if name in ("floor", "ceil", "abs"):
        (n,) = values(1, 1)
        fn = {"floor": math.floor, "ceil": math.ceil, "abs": abs}[name]
        return float(fn(_num(n)))
    if name in ("min", "max"):
        nums = [_num(v) for v in values(1, None)]
        return min(nums) if name == "min" else max(nums)
    if name == "now":
        values(0, 0)
        return FDate(ctx.now.replace(second=0, microsecond=0), True)
    if name == "today":
        values(0, 0)
        return FDate(datetime(ctx.today.year, ctx.today.month, ctx.today.day), False)
    if name == "empty":
        (v,) = values(1, 1)
        return v is None or v == ""
    if name == "dateAdd":
        d, n, unit = values(3, 3)
        if not isinstance(unit, str):
            raise FormulaError("unit must be text")
        return date_add(_date(d), _whole(n), unit)
    if name == "dateBetween":
        a, b, unit = values(3, 3)
        if not isinstance(unit, str):
            raise FormulaError("unit must be text")
        return float(date_between(_date(a), _date(b), unit))
    if name == "formatDate":
        d, pattern = values(2, 2)
        if not isinstance(pattern, str):
            raise FormulaError("pattern must be text")
        return format_date(_date(d), pattern)
    raise FormulaError(f"unknown function {name}")  # pragma: no cover - the parser checks names


FUNCTIONS = {"if", "prop", "concat", "length", "round", "floor", "ceil", "abs", "min", "max",
             "now", "today", "empty", "dateAdd", "dateBetween", "formatDate"}


def _eval(node: tuple, ctx: Context) -> Value:
    tag = node[0]
    if tag == "lit":
        return node[1]
    if tag == "call":
        return _call(node[1], node[2], ctx)
    if tag == "neg":
        return -_num(_eval(node[1], ctx))
    if tag == "not":
        v = _eval(node[1], ctx)
        if not isinstance(v, bool):
            raise FormulaError("not needs true or false")
        return not v
    _, op, left_node, right_node = node
    if op in ("and", "or"):
        left = _eval(left_node, ctx)
        if not isinstance(left, bool):
            raise FormulaError(f"{op} needs true or false")
        if (op == "and" and not left) or (op == "or" and left):
            return left  # short-circuit: the right side is never evaluated
        right = _eval(right_node, ctx)
        if not isinstance(right, bool):
            raise FormulaError(f"{op} needs true or false")
        return right
    left, right = _eval(left_node, ctx), _eval(right_node, ctx)
    if op == "==":
        return _equal(left, right)
    if op == "!=":
        return not _equal(left, right)
    if op in (">", ">=", "<", "<="):
        return _order(op, left, right)
    if op == "+" and (isinstance(left, str) or isinstance(right, str)):
        return to_text(left) + to_text(right)
    a, b = _num(left), _num(right)
    if op == "+":
        return a + b
    if op == "-":
        return a - b
    if op == "*":
        return a * b
    if b == 0:
        raise FormulaError("division by zero")
    return a / b if op == "/" else math.fmod(a, b)  # fmod: the sign of the left side, like JS %


def evaluate(expression: str, props: dict[str, Value] | Callable[[str], Value], now: datetime,
             today: date) -> Value:
    """The formula's value for one row, or None if anything goes wrong."""
    if callable(props):
        lookup = props
    else:
        def lookup(name: str) -> Value:
            if name not in props:
                raise FormulaError(f"unknown property {name}")
            return props[name]
    try:
        result = _eval(parse(expression), Context(lookup, now, today))
    except (FormulaError, ValueError, OverflowError, RecursionError):
        return None
    if isinstance(result, float) and (math.isnan(result) or math.isinf(result)):
        return None
    return result
