#!/usr/bin/env python3
"""Compare Valhalla route answers from two builds (Mac and phone), and the Flinders St day/night pair.

Usage: compare-routes.py <mac-results-dir> <phone-results-dir>
Each dir holds <name>.json answers from valhalla_service one-shot mode, one per file in requests/.
A route "matches" when the shape (polyline6) is identical; length, time and the street sequence are printed too.
"""
import json
import pathlib
import sys


def load(path):
    d = json.loads(path.read_text())
    if "trip" not in d:
        return {"error": d.get("error", "no trip")}
    t = d["trip"]
    leg = t["legs"][0]
    streets = []
    for m in leg["maneuvers"]:
        names = m.get("street_names") or m.get("begin_street_names") or []
        if names and (not streets or streets[-1] != names[0]):
            streets.append(names[0])
    return {
        "km": round(t["summary"]["length"], 3),
        "min": round(t["summary"]["time"] / 60, 1),
        "shape": leg["shape"],
        "streets": streets,
        "maneuvers": len(leg["maneuvers"]),
    }


def main(mac_dir, phone_dir):
    mac_dir, phone_dir = pathlib.Path(mac_dir), pathlib.Path(phone_dir)
    all_match = True
    for mac_file in sorted(mac_dir.glob("*.json")):
        phone_file = phone_dir / mac_file.name
        a = load(mac_file)
        b = load(phone_file) if phone_file.exists() else {"error": "missing"}
        same = a.get("shape") is not None and a.get("shape") == b.get("shape")
        all_match &= same
        print(f"{mac_file.stem}: {'MATCH' if same else 'DIFFER'}")
        for label, r in (("mac", a), ("phone", b)):
            if "error" in r:
                print(f"  {label}: ERROR {r['error']}")
            else:
                print(f"  {label}: {r['km']} km, {r['min']} min, {r['maneuvers']} manoeuvres")
        if "streets" in a:
            print(f"  via: {' > '.join(a['streets'])}")
    pairs = (
        ("Flinders St Station > QVM", "6-flinders-st-to-qvm-0800", "7-flinders-st-to-qvm-2200"),
        ("Flinders St at Queen St > West Melbourne (timed right-turn ban onto Kings Way)",
         "8-flinders-at-queen-to-west-melbourne-0800", "9-flinders-at-queen-to-west-melbourne-2200"),
    )
    for d, label in ((mac_dir, "mac"), (phone_dir, "phone")):
        for title, am_name, pm_name in pairs:
            am, pm = d / f"{am_name}.json", d / f"{pm_name}.json"
            if am.exists() and pm.exists():
                x, y = load(am), load(pm)
                print(f"{title} on {label}: Monday 08:00 vs 22:00 {'DIFFER' if x.get('shape') != y.get('shape') else 'SAME'}")
                print(f"  08:00 {x.get('km')} km via {' > '.join(x.get('streets', []))}")
                print(f"  22:00 {y.get('km')} km via {' > '.join(y.get('streets', []))}")
    for d, label in ((mac_dir, "mac"), (phone_dir, "phone")):
        check = d / "driving-side.check"
        if check.exists():
            try:
                c = json.loads(check.read_text())
                sides = {e.get("drive_on_right") for e in c.get("edges", [])}
                print(f"driving side on {label}: admins {c.get('admins')}, drive_on_right {sides}")
            except ValueError:
                print(f"driving side on {label}: no answer")
    print("ALL ROUTES MATCH" if all_match else "SOME ROUTES DIFFER")
    return 0 if all_match else 1


if __name__ == "__main__":
    sys.exit(main(*sys.argv[1:3]))
