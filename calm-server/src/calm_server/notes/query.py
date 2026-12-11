"""Database views: filters, sorts and grouping over a database's rows (spec §7, §4).

A view's config says which rows to show and in what order:

    {"filter": {"and": [{"property": "<id>", "op": "is", "value": "opt-doing"}, …]},
     "sorts": [{"property": "<id>", "direction": "asc"}]}

This module runs such a config over rows that are already in memory (plain
dicts, loaded once by `service.py`). Why in Python rather than SQL? Row values
live in one JSON column, formulas and rollups are computed, and the same rules
must give exactly the same answer as the TypeScript `query.ts` that the Mac and
Android views use. Both run `shared/test-vectors/query.json`. A 5,000-row
database filters and sorts in well under the 300 ms budget (see the perf test).

The rules in short (full list: the header of query.json):
- Every property's value is first turned into a *cell*: (kind, value) where kind
  is text, number, select, multi, date or checkbox. Formulas and rollups become
  whatever kind their result is; an empty formula becomes kind "null".
- EMPTY means missing, null, "" or []. A select id that is no longer one of the
  property's options (the option was deleted) counts as empty.
- Text ops ignore case. `is_not`, `does_not_contain` and `!=` also match empty
  values. A condition without a value yet, or on a deleted property, is ignored.
- Empty values sort last in both directions; the final tie-break is created_at,
  then id, always ascending.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from datetime import date, datetime, timedelta
from typing import Any
from zoneinfo import ZoneInfo

from calm_server.notes import formula as fx
from calm_server.notes.richtext import plain_text

TEXT_TYPES = ("title", "text", "url", "email", "phone")
VALUE_OPS_NOT_NEEDED = ("is_empty", "is_not_empty")
SORT_IGNORED = ("multi_select", "relation", "rollup")


@dataclass
class Context:
    """Everything a query needs besides the rows themselves."""

    properties: list[dict[str, Any]]           # this database's properties (+ computed reverse relations)
    today: date                                # local date for relative date filters and today()
    now: datetime                              # local wall clock for now()
    zone: ZoneInfo = field(default_factory=lambda: ZoneInfo("UTC"))
    pages: dict[str, dict[str, Any]] = field(default_factory=dict)   # related pages by id (relations, rollups)
    properties_by_db: dict[str, list[dict[str, Any]]] = field(default_factory=dict)
    reverse: dict[str, dict[str, list[str]]] = field(default_factory=dict)  # reverse prop id -> page id -> row ids

    def __post_init__(self) -> None:
        self.by_id = {p["id"]: p for p in self.properties}
        self.title_prop = next((p for p in self.properties if p["type"] == "title"), None)

    def prop(self, prop_id: str) -> dict[str, Any] | None:
        if prop_id == "title":
            return self.title_prop or {"id": "title", "name": "Name", "type": "title", "config": {}}
        if prop_id in ("created_time", "last_edited_time"):
            return {"id": prop_id, "name": prop_id, "type": prop_id, "config": {}}
        return self.by_id.get(prop_id)


def is_empty(value: Any) -> bool:
    return value is None or value == "" or value == []


def _option_ids(prop: dict[str, Any]) -> list[str]:
    return [o.get("id") for o in (prop.get("config") or {}).get("options") or []]


# --------------------------------------------------------------------------
# Raw values -> cells
# --------------------------------------------------------------------------


def raw_value(row: dict[str, Any], prop: dict[str, Any], ctx: Context) -> Any:
    """The stored value of a property, cleaned (dangling options removed), not computed."""
    t = prop["type"]
    if t == "title":
        return row.get("title") or ""
    if t == "created_time":
        return row.get("created_at")
    if t == "last_edited_time":
        return row.get("updated_at")
    if prop["id"] in ctx.reverse:
        return list(ctx.reverse[prop["id"]].get(row["id"], []))
    value = (row.get("props") or {}).get(prop["id"])
    if t in ("select", "status"):
        return value if value in _option_ids(prop) else None
    if t == "multi_select":
        options = _option_ids(prop)
        return [v for v in value or [] if v in options]
    if t == "relation":
        return list(value or [])
    if t == "checkbox":
        return bool(value)
    if t == "text":
        return plain_text(value) if isinstance(value, list) else (value or "")
    return value


def _local(ts: str | None, zone: ZoneInfo) -> datetime | None:
    """A stored UTC timestamp (…Z) as local wall-clock time."""
    if not ts:
        return None
    at = datetime.fromisoformat(ts.replace("Z", "+00:00"))
    return at.astimezone(zone).replace(tzinfo=None)


def formula_input(row: dict[str, Any], prop: dict[str, Any], ctx: Context, depth: int = 0) -> fx.Value:
    """What `prop("Name")` gives inside a formula (spec §8 'Property -> formula value')."""
    t = prop["type"]
    value = raw_value(row, prop, ctx) if t not in ("formula", "rollup") else None
    if t == "number":
        return None if value is None else float(value)
    if t in TEXT_TYPES:
        return value or None
    if t in ("select", "status", "multi_select"):
        names = {o.get("id"): o.get("name", "") for o in (prop.get("config") or {}).get("options") or []}
        if t == "multi_select":
            return ", ".join(names[v] for v in value) if value else None
        return names.get(value) if value else None
    if t == "relation":
        titles = [(ctx.pages.get(pid) or {}).get("title") or "Untitled" for pid in value]
        return ", ".join(titles) if titles else None
    if t == "checkbox":
        return bool(value)
    if t == "date":
        start = value.get("start") if isinstance(value, dict) else None
        return fx.FDate.parse(start) if start else None
    if t in ("created_time", "last_edited_time"):
        local = _local(value, ctx.zone)
        return fx.FDate(local.replace(second=0, microsecond=0), True) if local else None
    if t == "formula":
        return formula_value(row, prop, ctx, depth + 1)
    if t == "rollup":
        kind_, v = rollup_cell(row, prop, ctx)
        if kind_ == "date":
            return fx.FDate.parse(v) if v else None
        return v
    return None


def formula_value(row: dict[str, Any], prop: dict[str, Any], ctx: Context, depth: int = 0) -> fx.Value:
    if depth > 8:  # formulas that refer to each other in a loop: give up (an error -> empty)
        return None
    by_name = {p["name"]: p for p in ctx.properties}

    def lookup(name: str) -> fx.Value:
        target = by_name.get(name)
        if target is None:
            raise fx.FormulaError(f"unknown property {name}")
        if target["id"] == prop["id"]:
            raise fx.FormulaError("a formula can't use itself")
        return formula_input(row, target, ctx, depth)

    expression = (prop.get("config") or {}).get("expression") or ""
    return fx.evaluate(expression, lookup, ctx.now, ctx.today)


def rollup_cell(row: dict[str, Any], prop: dict[str, Any], ctx: Context) -> tuple[str, Any]:
    """A rollup: look through a relation and summarise one property of the related rows."""
    config = prop.get("config") or {}
    relation = ctx.prop(config.get("relation_property_id") or "")
    function = config.get("function") or "count"
    if relation is None or relation["type"] != "relation":
        return ("null", None)
    related = [ctx.pages[pid] for pid in raw_value(row, relation, ctx) if pid in ctx.pages]
    if function == "count":
        return ("number", float(len(related)))
    target_db = (relation.get("config") or {}).get("database_id")
    target = next((p for p in ctx.properties_by_db.get(target_db, [])
                   if p["id"] == config.get("target_property_id")), None)
    if target is None:
        return ("null", None)
    target_ctx = Context(ctx.properties_by_db.get(target_db, []), ctx.today, ctx.now, ctx.zone, ctx.pages,
                         ctx.properties_by_db, ctx.reverse)
    cells = [cell(r, target, target_ctx) for r in related]
    values = [v for _, v in cells if not is_empty(v)]
    if function == "count_values":
        return ("number", float(len(values)))
    if function in ("sum", "average", "min", "max"):
        nums = [float(v) for k, v in cells if k == "number" and v is not None]
        if not nums:
            return ("null", None)
        result = {"sum": sum(nums), "average": sum(nums) / len(nums), "min": min(nums), "max": max(nums)}
        return ("number", result[function])
    if function in ("earliest", "latest"):
        days = [v for k, v in cells if k == "date" and v]
        if not days:
            return ("null", None)
        return ("date", min(days) if function == "earliest" else max(days))
    if function == "percent_checked":
        if not cells:
            return ("null", None)
        return ("number", 100.0 * sum(1 for _, v in cells if v is True) / len(cells))
    # show_original: the related values as text
    texts = [fx.to_text(v) if not isinstance(v, list) else ", ".join(map(str, v)) for v in values]
    return ("text", ", ".join(texts))


def cell(row: dict[str, Any], prop: dict[str, Any], ctx: Context) -> tuple[str, Any]:
    """(kind, value) used by filters and sorts."""
    t = prop["type"]
    if t in TEXT_TYPES:
        return ("text", raw_value(row, prop, ctx) or "")
    if t == "number":
        v = raw_value(row, prop, ctx)
        return ("number", None if v is None or isinstance(v, bool) else float(v))
    if t in ("select", "status"):
        return ("select", raw_value(row, prop, ctx))
    if t in ("multi_select", "relation"):
        return ("multi", raw_value(row, prop, ctx))
    if t == "checkbox":
        return ("checkbox", raw_value(row, prop, ctx))
    if t == "date":
        v = raw_value(row, prop, ctx)
        return ("date", v.get("start") if isinstance(v, dict) else None)
    if t in ("created_time", "last_edited_time"):
        local = _local(raw_value(row, prop, ctx), ctx.zone)
        return ("date", local.strftime("%Y-%m-%dT%H:%M") if local else None)
    if t == "formula":
        v = formula_value(row, prop, ctx)
        k = fx.kind(v)
        if k == "null":
            return ("null", None)
        if k == "number":
            return ("number", float(v))
        if k == "string":
            return ("text", v)
        if k == "bool":
            return ("checkbox", v)
        return ("date", v.text())
    if t == "rollup":
        return rollup_cell(row, prop, ctx)
    return ("null", None)


# --------------------------------------------------------------------------
# Filters
# --------------------------------------------------------------------------


def _week_start(d: date) -> date:
    return d - timedelta(days=d.weekday())  # weeks start on Monday


def date_range(value: Any, today: date) -> tuple[str, str] | None:
    """A filter value -> the day range [lo, hi] as YYYY-MM-DD strings."""
    if isinstance(value, str):
        return (value[:10], value[:10])
    if not isinstance(value, dict):
        return None
    rel, t = value.get("relative"), today
    if rel == "today":
        lo = hi = t
    elif rel == "tomorrow":
        lo = hi = t + timedelta(days=1)
    elif rel == "yesterday":
        lo = hi = t - timedelta(days=1)
    elif rel == "this_week":
        lo = _week_start(t)
        hi = lo + timedelta(days=6)
    elif rel == "next_week":
        lo = _week_start(t) + timedelta(days=7)
        hi = lo + timedelta(days=6)
    elif rel == "past_7_days":
        lo, hi = t - timedelta(days=6), t
    elif rel == "next_7_days":
        lo, hi = t, t + timedelta(days=6)
    elif rel == "this_month":
        lo = t.replace(day=1)
        hi = (lo.replace(day=28) + timedelta(days=4)).replace(day=1) - timedelta(days=1)
    else:
        return None
    return (lo.isoformat(), hi.isoformat())


NEGATIVE_OPS = ("is_not", "does_not_contain", "!=")


def condition_matches(cond: dict[str, Any], row: dict[str, Any], ctx: Context) -> bool:
    prop = ctx.prop(cond.get("property") or "")
    op = cond.get("op")
    value = cond.get("value")
    if prop is None:
        return True  # a deleted property: ignore the condition
    if op not in VALUE_OPS_NOT_NEEDED and (value is None or value == ""):
        return True  # the user hasn't finished typing it
    kind_, v = cell(row, prop, ctx)
    empty = kind_ != "checkbox" and is_empty(v)
    if op == "is_empty":
        return empty
    if op == "is_not_empty":
        return not empty
    if kind_ == "null":
        return op in NEGATIVE_OPS  # an empty formula/rollup of unknown type behaves like any empty value

    if kind_ == "text":
        a, b = (v or "").lower(), str(value).lower()
        ops = {"is": a == b, "is_not": a != b, "contains": b in a, "does_not_contain": b not in a,
               "starts_with": a.startswith(b), "ends_with": a.endswith(b)}
        return ops.get(op, True)
    if kind_ == "number":
        if op == "!=" and empty:
            return True
        if empty:
            return False
        try:
            b = float(value)
        except (TypeError, ValueError):
            return True
        ops = {"=": v == b, "!=": v != b, ">": v > b, ">=": v >= b, "<": v < b, "<=": v <= b}
        return ops.get(op, True)
    if kind_ == "select":
        if op == "is":
            return v == value
        if op == "is_not":
            return v != value
        if op == "in_group":
            groups = (prop.get("config") or {}).get("groups") or {}
            return v is not None and v in (groups.get(value) or [])
        return True
    if kind_ == "multi":
        if op == "contains":
            return value in v
        if op == "does_not_contain":
            return value not in v
        return True
    if kind_ == "checkbox":
        if op == "is":
            return v is bool(value)
        return True
    if kind_ == "date":
        bounds = date_range(value, ctx.today)
        if bounds is None or op not in ("is", "before", "after", "on_or_before", "on_or_after"):
            return True
        if empty:
            return False
        day, (lo, hi) = v[:10], bounds
        return {"is": lo <= day <= hi, "before": day < lo, "after": day > hi,
                "on_or_before": day <= hi, "on_or_after": day >= lo}[op]
    return True


def matches(flt: Any, row: dict[str, Any], ctx: Context) -> bool:
    """Does the row pass the filter tree? (null, and empty and/or lists, match everything)."""
    if not flt:
        return True
    if "and" in flt:
        return all(matches(child, row, ctx) for child in flt["and"] or [])
    if "or" in flt:
        children = flt["or"] or []
        return not children or any(matches(child, row, ctx) for child in children)
    return condition_matches(flt, row, ctx)


# --------------------------------------------------------------------------
# Sorts
# --------------------------------------------------------------------------

_KIND_RANK = {"checkbox": 0, "number": 1, "date": 2, "text": 3, "select": 4}


def _sort_key(row: dict[str, Any], prop: dict[str, Any], ctx: Context) -> tuple[bool, tuple]:
    """(is_empty, comparable value)."""
    if prop["type"] in ("created_time", "last_edited_time"):
        v = row.get("created_at" if prop["type"] == "created_time" else "updated_at") or ""
        return (v == "", (0, v))
    kind_, v = cell(row, prop, ctx)
    if kind_ == "checkbox":
        return (False, (0, bool(v)))
    if kind_ == "null" or is_empty(v):
        return (True, (0, 0))
    if kind_ == "text":
        return (False, (_KIND_RANK[kind_], v.lower()))
    if kind_ == "select":
        options = _option_ids(prop)
        return (False, (_KIND_RANK[kind_], options.index(v) if v in options else len(options)))
    return (False, (_KIND_RANK.get(kind_, 9), v))


def sort_rows(rows: list[dict[str, Any]], sorts: list[dict[str, Any]] | None, ctx: Context) -> list[dict[str, Any]]:
    """Sort with Python's stable sort, one pass per sort key, last key first.

    Because each pass keeps the order of rows that tie, sorting by the final
    tie-break first and the first sort key last gives the multi-key order.
    Empty values are moved to the end after each pass, whatever the direction.
    """
    out = sorted(rows, key=lambda r: (r.get("created_at") or "", r["id"]))
    for spec in reversed(sorts or []):
        prop = ctx.prop(spec.get("property") or "")
        if prop is None or prop["type"] in SORT_IGNORED:
            continue
        keys = {r["id"]: _sort_key(r, prop, ctx) for r in out}
        out.sort(key=lambda r: keys[r["id"]][1], reverse=spec.get("direction") == "desc")
        out.sort(key=lambda r: keys[r["id"]][0])  # empties last; stable, so the order above stays
    return out


def run(rows: list[dict[str, Any]], flt: Any, sorts: list[dict[str, Any]] | None, ctx: Context) -> list[dict[str, Any]]:
    """Filter then sort: the rows a view shows, in order."""
    return sort_rows([r for r in rows if matches(flt, r, ctx)], sorts, ctx)


# --------------------------------------------------------------------------
# Grouping (board columns, grouped tables)
# --------------------------------------------------------------------------


def group_rows(rows: list[dict[str, Any]], prop_id: str, ctx: Context) -> list[dict[str, Any]]:
    """Split ordered rows into groups by one property. Rows keep their order inside a group.

    select/status: one group per option in option order, then "No value".
    multi_select/relation: a row appears under each of its values.
    checkbox: Checked, Unchecked. Anything else: by its displayed text.
    """
    prop = ctx.prop(prop_id)
    if prop is None:
        return [{"key": None, "label": "All", "rows": rows}]
    groups: dict[Any, dict[str, Any]] = {}
    if prop["type"] in ("select", "status", "multi_select"):
        for option in (prop.get("config") or {}).get("options") or []:
            groups[option["id"]] = {"key": option["id"], "label": option.get("name", ""), "rows": []}
    if prop["type"] == "checkbox":
        groups[True] = {"key": True, "label": "Checked", "rows": []}
        groups[False] = {"key": False, "label": "Unchecked", "rows": []}
    no_value = {"key": None, "label": "No value", "rows": []}
    for row in rows:
        kind_, v = cell(row, prop, ctx)
        keys = v if kind_ == "multi" else [v]
        if kind_ != "checkbox" and is_empty(v):
            no_value["rows"].append(row)
            continue
        for key in keys:
            label = key if kind_ != "multi" or prop["type"] != "relation" else \
                (ctx.pages.get(key) or {}).get("title") or "Untitled"
            groups.setdefault(key, {"key": key, "label": fx.to_text(label) if not isinstance(label, str)
                                    else label, "rows": []})["rows"].append(row)
    return [*groups.values(), *([no_value] if no_value["rows"] else [])]
