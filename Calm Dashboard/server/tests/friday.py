"""The mockup week as data: Friday 11 Dec 2026, now Sat 12 Dec 02:48 Australia/Sydney.

(The mockup images say 12/13 Dec; 12 Dec 2026 is a Saturday, so spec §11 moves
the demo one day earlier and keeps the numbers.)

Every number on the Lantern mockup comes out of these rows (see
`.scratch/calm-dashboard/ui-concepts.md` and `mockups/lantern.html`):

- Friday's shift (06:00 Fri → 06:00 Sat): the five entries of the mockup.
  Tracked 7:10, untracked 5:58 in four gaps (longest 23:55–01:58), billable
  3:50 = A$383.33, after midnight 0:50.
- Monday to Thursday are made up so the week reads Mon 7:40, Tue 8:15,
  Wed 6:05, Thu 8:30, Fri 7:10 = 37:40 of 40:00, by project Fjord 19:10,
  Calm 12:20, Norsk 3:05, Admin 2:20, Reading 0:45 (Tue only), after
  midnight 9:20 for the week, A$1,916.67 billable.
- Thursday's "deploy" timer ran 9h12 overnight (22:28 Thu → 07:40 Fri): flagged
  long and held out of totals.
- No single other entry is longer than 3 h (Calm Time's default long_timer_hours),
  so nothing else is flagged.

`history()` adds the weeks before, for best streak 9 and Norwegian's 23-day run.

Times are local Sydney wall-clock (+11:00 in December). `day` is the date the
wall-clock time is on; `next_day=True` puts it on the following date.
"""

from __future__ import annotations

from datetime import date, datetime, timedelta
from zoneinfo import ZoneInfo

TZ = "Australia/Sydney"
Z = ZoneInfo(TZ)
NOW = datetime(2026, 12, 12, 2, 48, tzinfo=Z)
FRIDAY = date(2026, 12, 11)

# Projects (ids are stable strings so tests can refer to them).
FJORD, CALM, NORSK, ADMIN, READING = "p-fjord", "p-calm", "p-norsk", "p-admin", "p-reading"
CLIENT_FJORD = "c-fjord"
TASK_INVOICE, TASK_NOTES = "t-invoice", "t-notes"

PROJECTS = [
    {"id": FJORD, "name": "Fjord Labs", "colour": "#5A6C9A", "glyph": "■", "client_id": CLIENT_FJORD,
     "billable_default": True, "rate_cents": 10000, "estimate_minutes": None, "active": True},
    {"id": CALM, "name": "Calm Suite", "colour": "#B8592F", "glyph": "●", "client_id": None,
     "billable_default": False, "rate_cents": None, "estimate_minutes": None, "active": True},
    {"id": NORSK, "name": "Norwegian", "colour": "#4C8063", "glyph": "▲", "client_id": None,
     "billable_default": False, "rate_cents": None, "estimate_minutes": None, "active": True},
    {"id": ADMIN, "name": "Admin", "colour": "#8C7C66", "glyph": "□", "client_id": None,
     "billable_default": False, "rate_cents": None, "estimate_minutes": None, "active": True},
    {"id": READING, "name": "Reading", "colour": "#7C5C99", "glyph": "◆", "client_id": None,
     "billable_default": False, "rate_cents": None, "estimate_minutes": None, "active": True},
]
CLIENTS = [{"id": CLIENT_FJORD, "name": "Fjord Labs", "rate_cents": 10000, "archived": False}]
TASKS = [
    {"id": TASK_INVOICE, "project_id": FJORD, "name": "Invoice export", "rate_cents": None,
     "estimate_minutes": 30 * 60, "done": False},
    {"id": TASK_NOTES, "project_id": CALM, "name": "Notes", "rate_cents": None,
     "estimate_minutes": 20 * 60, "done": False},
]
# All-time tracked seconds per task, as calm-server's summary report says. It
# includes Thursday's held-out 9h12 on Invoice export: 35:52 - 9:12 = 26:40 counted.
ACTUALS = {("task", TASK_INVOICE): 129120, ("task", TASK_NOTES): 113400}

BILLABLE = {FJORD}


def at(day: date, hhmm: str, next_day: bool = False) -> datetime:
    h, m = (int(x) for x in hhmm.split(":"))
    d = day + timedelta(days=1) if next_day else day
    return datetime(d.year, d.month, d.day, h, m, tzinfo=Z)


MON, TUE, WED, THU = (date(2026, 12, d) for d in (7, 8, 9, 10))

# (id, project, description, day, start, end, end_on_next_day, task)
_ROWS = [
    # Monday 7:40 (after midnight 3:00)
    ("mon-1", NORSK, "Ch. 6", MON, "13:00", "13:35", False, None),
    ("mon-2", FJORD, "Invoice export model", MON, "14:00", "15:40", False, TASK_INVOICE),
    ("mon-3", ADMIN, "Invoices", MON, "16:00", "16:45", False, None),
    ("mon-4", FJORD, "Review", MON, "22:20", "00:20", True, None),
    ("mon-5", CALM, "Notes sync", None, "00:30", "03:10", False, TASK_NOTES),  # Tue 00:30
    # Tuesday 8:15 (after midnight 3:00), with the week's only reading
    ("tue-1", NORSK, "Ch. 6 exercises", TUE, "12:30", "13:05", False, None),
    ("tue-2", FJORD, "Invoice export API", TUE, "13:30", "15:40", False, TASK_INVOICE),
    ("tue-3", ADMIN, "Email", TUE, "16:00", "16:30", False, None),
    ("tue-4", READING, "Pachinko", TUE, "19:00", "19:45", False, None),
    ("tue-5", FJORD, "Bug bash", TUE, "22:45", "00:45", True, None),
    ("tue-6", CALM, "Notes editor", None, "01:00", "03:15", False, TASK_NOTES),  # Wed 01:00
    # Wednesday 6:05 (after midnight 2:30)
    ("wed-1", NORSK, "Ch. 7", WED, "13:00", "13:35", False, None),
    ("wed-2", FJORD, "Invoice export tests", WED, "14:00", "15:40", False, TASK_INVOICE),
    ("wed-3", ADMIN, "Tax", WED, "16:00", "16:50", False, None),
    ("wed-4", FJORD, "Hotfix", WED, "23:30", "00:30", True, None),
    ("wed-5", CALM, "Tower deploy", None, "00:40", "02:40", False, None),  # Thu 00:40
    # Thursday 8:30 (nothing after midnight except the held-out timer)
    ("thu-1", NORSK, "Ch. 7 vocab", THU, "10:00", "10:35", False, None),
    ("thu-2", FJORD, "Invoice export UI", THU, "11:00", "13:50", False, TASK_INVOICE),
    ("thu-3", ADMIN, "Bank", THU, "14:00", "14:15", False, None),
    ("thu-4", CALM, "Notes search", THU, "14:30", "17:20", False, TASK_NOTES),
    ("thu-5", FJORD, "Release prep", THU, "18:00", "20:00", False, None),
    ("thu-long", FJORD, "deploy", THU, "22:28", "07:40", True, TASK_INVOICE),  # 9h12, flagged
    # Friday: the mockup's five entries
    ("fri-1", NORSK, "Ch. 7 — modal verbs", FRIDAY, "13:40", "14:25", False, None),
    ("fri-2", FJORD, "Invoice export endpoint", FRIDAY, "15:00", "17:20", False, TASK_INVOICE),
    ("fri-3", FJORD, "Review + deploy", FRIDAY, "19:05", "20:35", False, None),
    ("fri-4", CALM, "Tower deploy fix", FRIDAY, "22:10", "23:55", False, None),
    ("fri-run", CALM, "Dashboard design read", None, "01:58", None, False, None),  # Sat 01:58, running
]

# Rows whose start is after midnight: the date they start on.
_AFTER_MIDNIGHT_START = {"mon-5": TUE, "tue-6": WED, "wed-5": THU, "fri-run": FRIDAY + timedelta(days=1)}


def rate(project_id: str | None) -> int | None:
    return 10000 if project_id in BILLABLE else None


def raw_entries() -> list[dict]:
    """The week as calm-server stores it (UTC instants), plus `updated_at`."""
    out = []
    for rid, project, desc, day, start, end, end_next, task in _ROWS:
        start_day = _AFTER_MIDNIGHT_START.get(rid, day)
        s = at(start_day, start)
        e = None if end is None else at(start_day, end, end_next)
        out.append({
            "id": rid,
            "start": s,
            "end": e,
            "description": desc,
            "project_id": project,
            "task_id": task,
            "billable": project in BILLABLE,
            "rate_cents": rate(project),
            "updated_at": "2026-12-12T00:00:00Z",
        })
    return out


def history() -> list[dict]:
    """Weeks before the mockup week.

    - Mon 16 Nov → Thu 26 Nov (9 weekdays): three 2:45 Fjord entries = 8:15, goal met → best 9.
      Fri 27 Nov: 2:45 only. Mon 30 Nov → Fri 4 Dec: 6:00 a day (not met).
    - Norwegian 0:30 every day from Thu 19 Nov to Sun 6 Dec, so with Mon–Fri of the
      mockup week the Norwegian run is 23 days.
    """
    out = []
    day = date(2026, 11, 16)
    while day < MON:
        weekday = day.isoweekday()
        if weekday <= 5:
            met = day <= date(2026, 11, 26)
            starts = ["09:00", "12:00", "15:00"] if met else (["09:00"] if day == date(2026, 11, 27) else ["09:00", "12:00"])
            minutes = 165 if met or day == date(2026, 11, 27) else 180
            for i, hhmm in enumerate(starts):
                s = at(day, hhmm)
                out.append({
                    "id": f"h-{day.isoformat()}-{i}", "start": s, "end": s + timedelta(minutes=minutes),
                    "description": "Fjord work", "project_id": FJORD, "task_id": None, "billable": True,
                    "rate_cents": 10000, "updated_at": "2026-12-01T00:00:00Z",
                })
        if day >= date(2026, 11, 19):
            s = at(day, "20:00")
            out.append({
                "id": f"h-{day.isoformat()}-norsk", "start": s, "end": s + timedelta(minutes=30),
                "description": "Duolingo", "project_id": NORSK, "task_id": None, "billable": False,
                "rate_cents": None, "updated_at": "2026-12-01T00:00:00Z",
            })
        day += timedelta(days=1)
    return out


# Calendar events of the week (title prefix "Reading" is the reading plan).
def raw_events() -> list[dict]:
    rows = [
        ("ev-mon-read", "Reading — Pachinko", MON, "19:00", "19:45", False),
        ("ev-tue-read", "Reading — Pachinko", TUE, "19:00", "19:45", False),
        ("ev-wed-read", "Reading — Pachinko", WED, "19:00", "19:30", False),
        ("ev-thu-read", "Reading — Pachinko", THU, "19:00", "19:30", False),
        ("ev-norsk", "Norwegian lesson", FRIDAY, "13:30", "14:30", False),
        ("ev-pachinko", "Reading — Pachinko", FRIDAY, "19:00", "19:30", False),
        ("ev-mikkel", "Call · Mikkel", FRIDAY, "21:00", "21:30", False),
        ("ev-read-next", "Reading — 30 min", FRIDAY, "03:30", "04:00", True),
        ("ev-gym", "Gym", FRIDAY, "11:00", "12:00", True),
        ("ev-sat-norsk", "Norwegian lesson", FRIDAY, "14:00", "15:00", True),
    ]
    out = []
    for eid, title, day, start, end, next_day in rows:
        out.append({
            "id": eid, "occurrence_id": eid, "title": title,
            "start": at(day, start, next_day), "end": at(day, end, next_day), "all_day": False,
            "calendar": {"id": "cal-1", "name": "Personal", "colour": "#7C5C99", "glyph": "●"},
        })
    return out
