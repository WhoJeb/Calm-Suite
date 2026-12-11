"""Admin commands, run on the server machine.

    uv run calm-admin add-device --name ada --platform other   # prints a new token once
    uv run calm-admin list-devices
    uv run calm-admin revoke-device --id <device id>
    uv run calm-admin export --out calm.json          # whole database, consistent snapshot
    uv run calm-admin import calm.json [--replace]    # into an empty (or replaced) database
    uv run calm-admin notes-snapshots "Garden plan"   # a Notes page's saved versions (id or exact title)
    uv run calm-admin notes-restore <snapshot id>     # put that page back the way the snapshot saved it

Devices can also register themselves over HTTP with the pairing code
(`POST /v1/devices`); this is for clients that can't, such as Ada or a script.
The token is printed only at creation: the database keeps only its hash.

The two `notes-*` commands are the same as `GET /v1/notes/pages/{page}/snapshots`
and `POST /v1/notes/snapshots/{id}/restore`, for when no app or token is at hand.
A restore made here goes through the same sync engine, so devices pull it on
their next sync (they are not nudged, because this is a separate process).
"""

from __future__ import annotations

import argparse
import json
import os
import sys

from dotenv import load_dotenv
from sqlalchemy import select

from .auth import PLATFORMS, register_device
from .config import PROJECT_DIR, database_url_from_env
from .db import Device, fmt_ts, init_db, make_engine, utcnow
from .notes import db as notes_db
from .notes import service as notes_service
from .notes import snapshots as notes_snapshots
from .notes.errors import NotesError
from .time import db as time_db
from .transfer import ImportRefused, export_db, import_db


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="calm-admin", description="Calm server admin")
    sub = parser.add_subparsers(dest="command", required=True)
    add = sub.add_parser("add-device", help="make a device token (printed once)")
    add.add_argument("--name", required=True)
    add.add_argument("--platform", choices=sorted(PLATFORMS), default="other")
    sub.add_parser("list-devices", help="show devices")
    revoke = sub.add_parser("revoke-device", help="stop a device's token working")
    revoke.add_argument("--id", required=True)
    exp = sub.add_parser("export", help="write the whole database to a JSON file (contains token hashes: keep private)")
    exp.add_argument("--out", required=True)
    imp = sub.add_parser("import", help="load a JSON export into this database")
    imp.add_argument("file")
    imp.add_argument("--replace", action="store_true", help="overwrite a database that already has data")
    snaps = sub.add_parser("notes-snapshots", help="list a Notes page's saved versions, newest first")
    snaps.add_argument("page", help="the page's id, or its exact title")
    rest = sub.add_parser("notes-restore", help="put a Notes page back the way a snapshot saved it")
    rest.add_argument("snapshot_id")
    args = parser.parse_args(argv)

    load_dotenv(PROJECT_DIR / ".env", override=False)
    engine = make_engine(database_url_from_env())
    try:
        if args.command == "export":
            # Read-only: no tables are created in the source database.
            data = export_db(engine)
            with open(args.out, "x", opener=lambda p, f: os.open(p, f, 0o600)) as fh:
                json.dump(data, fh)
            print("Exported " + ", ".join(f"{n} {len(r)}" for n, r in data["tables"].items()))
            return 0
        Session_ = init_db(engine)  # runs the migrations: every app's tables exist after this
        time_db.bind(engine)
        notes_db.bind(engine)
        if args.command.startswith("notes-"):
            return notes_command(args)
        if args.command == "import":
            with open(args.file) as fh:
                data = json.load(fh)
            try:
                counts = import_db(engine, data, replace=args.replace)
            except ImportRefused as e:
                print(f"calm-admin: {e}", file=sys.stderr)
                return 1
            print("Imported " + ", ".join(f"{n} {c}" for n, c in counts.items()))
            return 0
        if args.command == "add-device":
            device_id, token = register_device(Session_, args.name, args.platform)
            print(f"Device {args.name!r} created (id {device_id}).")
            print("Token (shown only now, keep it somewhere safe):")
            print(token)
        elif args.command == "list-devices":
            with Session_() as s:
                for d in s.execute(select(Device).order_by(Device.created_at)).scalars():
                    state = (f"revoked {fmt_ts(d.revoked_at)}" if d.revoked_at
                             else f"last seen {fmt_ts(d.last_seen_at) or 'never'}")
                    print(f"{d.id}  {d.name:<20} {d.platform:<8} {state}")
        elif args.command == "revoke-device":
            with Session_.begin() as s:
                dev = s.get(Device, args.id)
                if dev is None:
                    print("no such device", file=sys.stderr)
                    return 1
                if dev.revoked_at is None:
                    dev.revoked_at = utcnow()
                print(f"Revoked {dev.name!r}.")
    finally:
        engine.dispose()
    return 0


def notes_command(args: argparse.Namespace) -> int:
    """`notes-snapshots` and `notes-restore`. Errors (no such page, two pages with that title) -> exit 1."""
    try:
        if args.command == "notes-snapshots":
            with notes_db.session_scope() as s:
                found = notes_snapshots.list_for_page(s, args.page)
            if not found["snapshots"]:
                print(f"No snapshots of {found['title']!r} ({found['page_id']}).")
            for snap in found["snapshots"]:
                print(f"{snap['id']}  {snap['created_at']}  {snap['reason']:<14} "
                      f"{snap['block_count']:>4} blocks  {snap['title']}")
        else:
            result = notes_service.run_write(None, None, "calm-admin notes-restore",
                                             lambda ops: notes_snapshots.restore(ops, args.snapshot_id))
            print(f"Restored {result['title']!r} ({result['page_id']}): {result['restored_blocks']} blocks "
                  f"put back, {result['removed_blocks']} removed.")
            if result["undo_snapshot_id"]:
                print(f"To undo: calm-admin notes-restore {result['undo_snapshot_id']}")
    except NotesError as e:
        print(f"calm-admin: {e.message}", file=sys.stderr)
        for c in e.candidates or []:
            print(f"  {c.get('id', '')}  {c.get('title', '')}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
