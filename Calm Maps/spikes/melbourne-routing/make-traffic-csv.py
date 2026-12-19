#!/usr/bin/env python3
"""Write a synthetic time-of-week speed profile for every drivable edge, in valhalla_add_predicted_traffic's CSV layout.

Only to time and check the predicted-speed step on the phone (ADR 0005 decision 6, ADR 0007 decision 4a). The
real profiles (by road type and area) don't exist yet. Every edge gets the same week: 50 km/h, slowed to 25 km/h on
weekdays 07:00-09:30 and 16:00-18:30. That's wrong for freeways, so routes after this step are not compared.

Usage: make-traffic-csv.py <way_edges.txt from valhalla_ways_to_edges> <out-dir>
Writes <out-dir>/<level>/<tile path>.csv rows "level/tileid/id,freeflow,constrained,<base64 DCT profile>".
"""
import base64
import math
import pathlib
import struct
import sys

BUCKETS = 2016  # 5-minute buckets in a week, starting Sunday 00:00
COEFFS = 200
NORM = math.sqrt(2.0 / 2016.0)


def profile():
    speeds = []
    for b in range(BUCKETS):
        minute = b * 5
        day, minute_of_day = divmod(minute, 24 * 60)
        weekday = 1 <= day <= 5  # Sunday is day 0
        peak = (7 * 60 <= minute_of_day < 9 * 60 + 30) or (16 * 60 <= minute_of_day < 18 * 60 + 30)
        speeds.append(25.0 if weekday and peak else 50.0)
    coeffs = []
    for c in range(COEFFS):
        coeffs.append(sum(math.cos(math.pi / 2016.0 * (b + 0.5) * c) * speeds[b] for b in range(BUCKETS)))
    coeffs[0] *= 1 / math.sqrt(2)
    ints = [max(-32768, min(32767, round(NORM * x))) for x in coeffs]
    return base64.b64encode(struct.pack(">200h", *ints)).decode()


def tile_path(level, tileid):
    # Valhalla's tile file layout: level 0 has 3-digit groups for up to 1,036,800 tiles (level 2: 6 digits + 3)
    max_tiles = {0: 16200, 1: 259200, 2: 4147200}[level]
    digits = len(str(max_tiles - 1))
    digits += (3 - digits % 3) % 3
    s = str(tileid).zfill(digits)
    parts = [s[i:i + 3] for i in range(0, len(s), 3)]
    return pathlib.Path(str(level), *parts[:-1], parts[-1] + ".csv")


def main(way_edges, out_dir):
    encoded = profile()
    rows = {}
    seen = set()
    for line in open(way_edges):
        fields = line.strip().split(",")
        for i in range(2, len(fields), 2):
            value = int(fields[i])
            if value in seen:
                continue
            seen.add(value)
            level, tileid, eid = value & 0x7, (value >> 3) & 0x3FFFFF, (value >> 25) & 0x1FFFFF
            rows.setdefault((level, tileid), []).append(f"{level}/{tileid}/{eid},50,25,{encoded}\n")
    out = pathlib.Path(out_dir)
    for (level, tileid), lines in rows.items():
        p = out / tile_path(level, tileid)
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text("".join(lines))
    print(f"{len(seen)} edges in {len(rows)} tiles")


if __name__ == "__main__":
    main(*sys.argv[1:3])
