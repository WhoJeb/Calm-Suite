#!/usr/bin/env python3
"""Fill a LOCAL calm-server with Calm Dashboard's demo week (spec §11).

The data is the Friday-night shift drawn in `.scratch/calm-dashboard/mockups/`
(lantern.png): five weekdays of Calm Time entries, Thursday's forgotten 9h12
"deploy" timer, a timer running since 01:58, earlier weeks for streaks and
estimates, the calendar events around the shift, and a few Notes pages.

Everything is placed relative to one Friday (default 2026-12-11; the mockup
images say 12/13 Dec, spec §11 moves the demo one day earlier because 12 Dec
2026 is a Saturday) in Australia/Sydney, so the dashboard is then viewed with
a fake now:

    DASHBOARD_ALLOW_FAKE_NOW=1  →  /?now=<Friday+1>T02:48:00+11:00

Only the standard library is used, so plain `python3` runs it:

    python3 scripts/seed-demo.py --url http://127.0.0.1:8787 --token "$TOKEN"
    python3 scripts/seed-demo.py --url http://127.0.0.1:8787 --pairing-code ABCD2345

It refuses any URL whose host isn't 127.0.0.1 or localhost (it would
otherwise write a fake week into your real data). Ids are derived from the
Friday, so running it again updates the same rows instead of adding copies.
"""

from __future__ import annotations

import argparse
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
import uuid
from dataclasses import dataclass
from datetime import date, datetime, time, timedelta
from zoneinfo import ZoneInfo

TZ_NAME = "Australia/Sydney"
TZ = ZoneInfo(TZ_NAME)
LOCAL_HOSTS = {"127.0.0.1", "localhost"}
ROLLOVER_HOUR = 6
LONG_TIMER_HOURS = 3
NS = uuid.UUID("6f1c5e1a-2b0d-4c55-9a51-ca1dda5b0a2d")  # namespace for this script's ids


# --------------------------------------------------------------------------
# HTTP
# --------------------------------------------------------------------------


class Api:
    def __init__(self, base: str, token: str | None = None):
        self.base = base.rstrip("/")
        self.token = token

    def call(self, method: str, path: str, body=None, ok404: bool = False):
        data = json.dumps(body).encode() if body is not None else None
        req = urllib.request.Request(self.base + path, data=data, method=method)
        req.add_header("content-type", "application/json")
        if self.token:
            req.add_header("authorization", f"Bearer {self.token}")
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                return json.loads(resp.read() or b"null")
        except urllib.error.HTTPError as exc:
            if ok404 and exc.code == 404:
                return None
            detail = exc.read().decode(errors="replace")
            sys.exit(f"{method} {path} -> {exc.code}: {detail}")
        except urllib.error.URLError as exc:
            sys.exit(f"can't reach {self.base}: {exc.reason}")

    def get(self, path, **kw):
        return self.call("GET", path, **kw)

    def post(self, path, body=None):
        return self.call("POST", path, body if body is not None else {})

    def put(self, path, body):
        return self.call("PUT", path, body)

    def patch(self, path, body):
        return self.call("PATCH", path, body)


def check_local(url: str) -> None:
    parsed = urllib.parse.urlparse(url)
    if parsed.scheme not in ("http", "https") or parsed.hostname not in LOCAL_HOSTS:
        sys.exit(f"refusing {url!r}: the demo seed only writes to a local calm-server "
                 f"(host must be one of {', '.join(sorted(LOCAL_HOSTS))})")


def sid(*parts: object) -> str:
    """A stable id for one seeded row, so re-running updates instead of duplicating."""
    return str(uuid.uuid5(NS, "/".join(str(p) for p in parts)))


# --------------------------------------------------------------------------
# The demo data
# --------------------------------------------------------------------------

PROJECTS = [
    # key, name, colour, glyph, client, billable_default, estimate_minutes
    ("fjord", "Fjord Labs", "#3D5A99", "■", "Fjord Labs", True, None),
    ("calm", "Calm Suite", "#FF5A1F", "●", None, False, None),
    ("norsk", "Norwegian", "#2F7A55", "▲", None, False, None),
    ("reading", "Reading", "#8A4FB8", "◆", None, False, None),
    ("admin", "Admin", "#8A8F94", "○", None, False, None),
]
# key, project key, name, estimate_minutes. Every Fjord Labs entry is on Invoice export.
TASKS = [("invoice", "fjord", "Invoice export", 30 * 60), ("notes", "calm", "Notes", 20 * 60)]


@dataclass
class E:
    """One entry: local start on `day` (+1 day if `next_day`), minutes, project, task, text."""
    day: int  # offset from the Friday
    start: str  # HH:MM local
    minutes: int | None  # None = running
    project: str
    desc: str
    task: str | None = None
    next_day: bool = False


def week_entries() -> list[E]:
    """Mon..Fri of the demo week. Shift-day totals (rollover 06:00, held-out
    long timer excluded): Mon 7:40, Tue 8:15, Wed 6:05, Thu 8:30, Fri 7:10.
    Late entries start before midnight, so calm-server's calendar-day reports
    agree with the shift days for Mon-Wed."""
    return [
        # Mon (-4): 7:40, 2:50 of it after midnight
        E(-4, "10:00", 70, "admin", "Invoices + email"),
        E(-4, "13:00", 35, "norsk", "Ch. 6 — past tense"),
        E(-4, "14:00", 90, "fjord", "Schema"),
        E(-4, "16:00", 90, "fjord", "CSV writer"),
        E(-4, "23:55", 175, "calm", "Notes: sync fixes", task="notes"),
        # Tue (-3): 8:15, 2:50 after midnight; the only Reading this week
        E(-3, "11:00", 35, "norsk", "Ch. 6 — exercises"),
        E(-3, "12:00", 120, "fjord", "Totals"),
        E(-3, "14:30", 120, "fjord", "Tests"),
        E(-3, "19:00", 45, "reading", "Pachinko"),
        E(-3, "23:55", 175, "calm", "Notes: editor toolbar", task="notes"),
        # Wed (-2): 6:05, 2:50 after midnight
        E(-2, "10:00", 70, "admin", "Tax + receipts"),
        E(-2, "12:30", 35, "norsk", "Ch. 6 — listening"),
        E(-2, "15:00", 85, "calm", "Notes: search", task="notes"),
        E(-2, "23:55", 175, "fjord", "Deploy prep"),
        # Thu (-1): 8:30, then the forgotten deploy timer (held out)
        E(-1, "09:30", 170, "fjord", "PDF layout"),
        E(-1, "13:00", 35, "norsk", "Ch. 6 — review"),
        E(-1, "14:00", 155, "fjord", "Review fixes"),
        E(-1, "17:00", 150, "calm", "Notes: Tower deploy", task="notes"),
        E(-1, "22:28", 9 * 60 + 12, "fjord", "deploy"),  # to 07:40 Fri: flagged long_timer
        # Fri (0): the mockup's shift
        E(0, "13:40", 45, "norsk", "Ch. 7 — modal verbs"),
        E(0, "15:00", 140, "fjord", "Invoice export endpoint"),
        E(0, "19:05", 90, "fjord", "Code review + deploy"),
        E(0, "22:10", 105, "calm", "Notes: Tower deploy fix", task="notes"),
        E(0, "01:58", None, "calm", "Dashboard design read", next_day=True),  # running
    ]


def history_entries() -> list[E]:
    """Earlier weeks: a 9-weekday run of 8h+ days (best streak 9), Norwegian
    every day for the 23 days ending on the Friday, and the hours that bring
    the estimates to Invoice export 26:40 (without the held-out timer) and
    Notes 31:30. Fjord Labs entries all go on the Invoice export task."""
    out: list[E] = []
    streak = [-25, -24, -23, -22, -21, -18, -17, -16, -15]  # Mon..Fri, Mon..Thu: 9 weekdays
    for i, d in enumerate(streak):
        notes = 120 if d == -15 else 135  # 8*135 + 120 = 20h of Notes
        fjord = 90 if i < 5 else 0  # 5 * 90 = 7:30 of Invoice export
        norsk = 30 if d >= -22 else 0
        out.append(E(d, "09:00", notes, "calm", "Notes: block editor", task="notes"))
        if norsk:
            out.append(E(d, "12:00", norsk, "norsk", "Duolingo + workbook"))
        if fjord:
            out.append(E(d, "13:00", fjord, "fjord", "Discovery"))
        rest = 490 - notes - fjord - norsk  # every streak day is 8:10
        clock = datetime.combine(date(2000, 1, 1), time(15, 0))
        while rest > 0:
            chunk = min(rest, 150)
            out.append(E(d, clock.strftime("%H:%M"), chunk, "calm", "Calm Calendar: polish"))
            clock += timedelta(minutes=chunk + 30)
            rest -= chunk
    for d in range(-22, -4):  # the rest of Norwegian's 23 days (the week has its own)
        if d in streak:
            continue
        out.append(E(d, "12:00", 30, "norsk", "Duolingo + workbook"))
        if (4 + d) % 7 < 5:  # a weekday (offset 0 is Friday)
            out.append(E(d, "14:00", 180 - 30, "calm", "Calm Calendar: bugs"))
            out.append(E(d, "16:30", 60, "admin", "Email"))
    for d in (-11, -9):
        out.append(E(d, "19:00", 30, "reading", "Pachinko"))
    return out


CALENDARS = [("personal", "Personal", "#4C8063", "●"), ("work", "Work", "#3D5A99", "■")]


def events() -> list[tuple[str, int, str, int, str]]:
    """(calendar, day offset, HH:MM, minutes, title). Reading blocks in the
    week add up to 3h30 planned."""
    return [
        ("personal", -4, "19:00", 30, "Reading — Pachinko"),
        ("personal", -3, "19:00", 60, "Reading — Pachinko"),
        ("personal", -2, "19:00", 30, "Reading — 30 min"),
        ("personal", -1, "19:00", 30, "Reading — 30 min"),
        ("personal", 0, "13:30", 60, "Norwegian lesson"),
        ("personal", 0, "19:00", 30, "Reading — Pachinko"),
        ("work", 0, "21:00", 30, "Call: Fjord Labs (Mikkel)"),
        ("personal", 1, "03:30", 30, "Reading — 30 min"),
        ("personal", 1, "11:00", 60, "Gym"),
        ("personal", 1, "14:00", 60, "Norwegian lesson"),
    ]


PAGES = [  # title, icon, favourite?
    ("Fjord Labs — Invoice export spec", "📄", True),
    ("Norsk — ord og uttrykk", "🇳🇴", True),
    ("Calm Dashboard — design read", "🕯️", False),
]


# --------------------------------------------------------------------------
# Writing it
# --------------------------------------------------------------------------


def local(friday: date, day: int, hhmm: str, next_day: bool = False) -> datetime:
    d = friday + timedelta(days=day + (1 if next_day else 0))
    return datetime.combine(d, time.fromisoformat(hhmm), tzinfo=TZ)


def seed_time(api: Api, friday: date) -> dict[str, str]:
    # Settings (no REST write exists: go through Calm Time's sync push like a device would).
    settings = api.get("/v1/time/settings")["settings"]
    wanted = {"home_timezone": TZ_NAME, "currency": "AUD", "default_rate_cents": 10000, "week_start": 1,
              "daily_goal_minutes": 480, "weekly_goal_minutes": 2400, "long_timer_hours": LONG_TIMER_HOURS,
              "rounding_minutes": 0}
    res = api.post("/v1/time/sync/push", {"mutations": [{
        "mutation_id": str(uuid.uuid4()), "table": "settings", "row_id": "settings", "op": "upsert",
        "base_version": settings["version"], "fields": wanted}]})["results"][0]
    if res["status"] not in ("applied", "merged"):
        sys.exit(f"settings push: {res}")

    client_id = sid("client", "fjord")
    existing = {c["id"] for c in api.get("/v1/time/clients?include_archived=true")["clients"]}
    client = {"name": "Fjord Labs", "rate_cents": None, "archived": False}
    if client_id in existing:
        api.patch(f"/v1/time/clients/{client_id}", client)
    else:
        api.post("/v1/time/clients", {"id": client_id, **client})

    ids: dict[str, str] = {}
    existing = {p["id"] for p in api.get("/v1/time/projects?include_archived=true")["projects"]}
    for key, name, colour, glyph, client_name, billable, estimate in PROJECTS:
        pid = ids[key] = sid("project", key)
        body = {"name": name, "colour": colour, "glyph": glyph, "client_id": client_id if client_name else None,
                "billable_default": billable, "estimate_minutes": estimate, "active": True}
        if pid in existing:
            api.patch(f"/v1/time/projects/{pid}", body)
        else:
            api.post("/v1/time/projects", {"id": pid, **body})

    existing = {t["id"] for t in api.get("/v1/time/tasks")["tasks"]}
    for key, project, name, estimate in TASKS:
        tid = ids["task:" + key] = sid("task", key)
        body = {"project_id": ids[project], "name": name, "estimate_minutes": estimate, "done": False}
        if tid in existing:
            api.patch(f"/v1/time/tasks/{tid}", body)
        else:
            api.post("/v1/time/tasks", {"id": tid, **body})

    # Entries: PUT /v1/time/entries/{id} creates or replaces, so re-runs are harmless.
    # The running timer is an entry with stop_at null, written the same way: POST
    # /timer/start would also accept a past started_at, but it would get a fresh id
    # every run and stop whatever else is running. A PUT keeps the id stable and
    # still goes through the sync engine's one-running-timer rule (R1).
    for e in history_entries() + week_entries():
        start = local(friday, e.day, e.start, e.next_day)
        body = {
            "description": e.desc,
            "project": ids[e.project],
            "task": ids["task:" + task] if (task := e.task or ("invoice" if e.project == "fjord" else None)) else None,
            "start_at": start.isoformat(),
            "stop_at": (start + timedelta(minutes=e.minutes)).isoformat() if e.minutes else None,
            "timezone": TZ_NAME,
            "billable": e.project == "fjord",
        }
        api.put(f"/v1/time/entries/{sid('entry', friday, e.day, e.start, e.desc)}?tz={TZ_NAME}", body)
    return ids


def seed_calendar(api: Api, friday: date) -> int:
    muts = []
    for i, (key, name, colour, glyph) in enumerate(CALENDARS):
        muts.append({"mutation_id": str(uuid.uuid4()), "entity": "calendar", "id": sid("calendar", key),
                     "op": "upsert", "base_version": 0,
                     "fields": {"name": name, "colour": colour, "glyph": glyph, "sort_order": i,
                                "default_reminders": []}})
    for cal, day, hhmm, minutes, title in events():
        start = local(friday, day, hhmm)
        end = start + timedelta(minutes=minutes)
        muts.append({"mutation_id": str(uuid.uuid4()), "entity": "event",
                     "id": sid("event", friday, day, hhmm, title), "op": "upsert", "base_version": 0,
                     "fields": {"calendar_id": sid("calendar", cal), "title": title, "description": None,
                                "location": None, "all_day": False,
                                "start": start.strftime("%Y-%m-%dT%H:%M:%S"),
                                "end": end.strftime("%Y-%m-%dT%H:%M:%S"), "timezone": TZ_NAME,
                                "rrule": None, "exdates": [], "label_ids": [], "attendees": [],
                                "reminders": []}})
    results = api.post("/v1/sync/push", {"mutations": muts})["results"]
    bad = [r for r in results if r["status"] == "rejected"]
    if bad:
        sys.exit(f"calendar push rejected: {bad}")
    return len(muts) - len(CALENDARS)


def seed_notes(api: Api, friday: date) -> list[str]:
    """Pages through Notes' REST API, favourites through its sync push (there's
    no REST call for favourites). `edited_at` is the real time of the run."""
    made = []
    favourite_ids = []
    for title, icon, fav in PAGES:
        page = api.get("/v1/notes/pages/" + urllib.parse.quote(title, safe=""), ok404=True)
        page_id = page["page"]["id"] if page else None
        if not page_id:
            page_id = api.post("/v1/notes/pages", {"title": title, "icon": icon,
                                                   "markdown": "Demo page made by Calm Dashboard's seed script."})["page_id"]
            made.append(title)
        if fav:
            favourite_ids.append(page_id)
    daily = api.get(f"/v1/notes/daily/{friday.isoformat()}")
    if daily.get("created"):
        made.append(f"daily note {friday}")
    muts = [{"mutation_id": str(uuid.uuid4()), "table": "favourites", "row_id": sid("favourite", page_id),
             "op": "upsert", "base_version": 0, "fields": {"page_id": page_id, "position": f"a{i}"}}
            for i, page_id in enumerate(favourite_ids)]
    results = api.post("/v1/notes/sync/push", {"mutations": muts})["results"]
    bad = [r for r in results if r.get("status") == "rejected"]
    if bad:
        sys.exit(f"notes favourites push rejected: {bad}")
    return made


# --------------------------------------------------------------------------
# A plain check of the shift numbers, from calm-server's own entry list
# --------------------------------------------------------------------------


def hm(seconds: int) -> str:
    return f"{seconds // 3600}:{seconds % 3600 // 60:02d}"


def check(api: Api, friday: date, now: datetime) -> None:
    """Shift-day totals (rollover 06:00, stopped entries over 3h held out,
    running entry up to `now`), computed independently of the dashboard."""
    monday = friday - timedelta(days=4)
    data = api.get(f"/v1/time/entries?from={monday - timedelta(days=1)}&to={friday + timedelta(days=1)}&tz={TZ_NAME}")
    days = [monday + timedelta(days=i) for i in range(5)]
    per_day = {d: 0 for d in days}
    per_project: dict[str, int] = {}
    after_midnight = 0
    held = []
    for e in data["entries"]:
        s = datetime.fromisoformat(e["start_at"].replace("Z", "+00:00"))
        stop = datetime.fromisoformat(e["stop_at"].replace("Z", "+00:00")) if e["stop_at"] else now
        if e["stop_at"] and stop - s > timedelta(hours=LONG_TIMER_HOURS):
            held.append(f"{e['description']} {hm(int((stop - s).total_seconds()))}")
            continue
        for d in days:
            lo = datetime.combine(d, time(ROLLOVER_HOUR), tzinfo=TZ)
            hi = lo + timedelta(days=1)
            a, b = max(s, lo), min(stop, hi)
            if b > a:
                secs = int((b - a).total_seconds())
                per_day[d] += secs
                name = e["project"]["name"] if e["project"] else "(none)"
                per_project[name] = per_project.get(name, 0) + secs
                mid = datetime.combine(d + timedelta(days=1), time(0), tzinfo=TZ)
                after_midnight += max(0, int((min(b, hi) - max(a, mid)).total_seconds()))
    print("Shift days:", "  ".join(f"{d:%a} {hm(s)}" for d, s in per_day.items()),
          f"  week {hm(sum(per_day.values()))}")
    print("Week by project:", " · ".join(f"{k} {hm(v)}" for k, v in sorted(per_project.items(), key=lambda kv: -kv[1])))
    print(f"After midnight (week): {hm(after_midnight)}   held out: {', '.join(held) or 'none'}")


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--url", default=os.environ.get("CALM_SERVER_URL", "http://127.0.0.1:8787"))
    ap.add_argument("--token", default=os.environ.get("CALM_SERVER_TOKEN"),
                    help="a device token for that server (default: $CALM_SERVER_TOKEN)")
    ap.add_argument("--pairing-code", help="register a new device with this code instead of --token")
    ap.add_argument("--friday", default="2026-12-11", help="the demo Friday (YYYY-MM-DD, must be a Friday)")
    ap.add_argument("--no-notes", action="store_true", help="skip Calm Notes pages and favourites")
    args = ap.parse_args()

    check_local(args.url)
    friday = date.fromisoformat(args.friday)
    if friday.isoweekday() != 5:
        sys.exit(f"{friday} is a {friday:%A}, not a Friday")
    now = datetime.combine(friday + timedelta(days=1), time(2, 48), tzinfo=TZ)

    api = Api(args.url)
    if args.pairing_code:
        reg = api.post("/v1/devices", {"name": "Calm Dashboard demo seed", "platform": "other",
                                       "pairing_code": args.pairing_code})
        api.token = reg["token"]
        print(f"Registered device {reg['device_id']}. Token (for the dashboard's CALM_SERVER_TOKEN):")
        print(f"  {reg['token']}")
    elif args.token:
        api.token = args.token
    else:
        sys.exit("give --token (or set CALM_SERVER_TOKEN) or --pairing-code")
    api.get("/v1/health")

    seed_time(api, friday)
    n_events = seed_calendar(api, friday)
    made = [] if args.no_notes else seed_notes(api, friday)
    print(f"Seeded Calm Time ({len(history_entries()) + len(week_entries())} entries), "
          f"{n_events} calendar events" + (f", Notes: {', '.join(made) or 'pages already there'}" if not args.no_notes else ""))
    check(api, friday, now)
    print("\nView it with the dashboard started with DASHBOARD_ALLOW_FAKE_NOW=1 at")
    print(f"  /?now={urllib.parse.quote(now.isoformat())}&tz={urllib.parse.quote(TZ_NAME, safe='')}")


if __name__ == "__main__":
    main()
