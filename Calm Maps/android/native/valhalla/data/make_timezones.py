#!/usr/bin/env python3
"""Shrinks Valhalla's world time-zone database (tz.sqlite, about 123 MB) to the small one the app bundles.

Why: the route-file build stamps every road junction with its time zone (`mjolnir.timezone`), which is how a
departure time becomes local time for OpenStreetMap's timed rules (`no right turn Mo-Fr 07:00-09:30`, ADR 0007
decision 4). Valhalla's own valhalla_build_timezones makes the full-detail world file from timezone-boundary-builder
(the "with oceans" 1970 set): far too big to ship.

The zones are a clean coverage of the whole globe (land and sea), so they're simplified as a coverage: shared borders
stay shared and no gaps open between zones. A junction within about a kilometre of a zone border may be given the
neighbouring zone; most borders between zones that differ run through sea or sparse country.

Usage: make_timezones.py <valhalla tz.sqlite> <out.sql>
  then: spatialite <tz-small.sqlite> < out.sql
Needs: shapely >= 2.1 and the spatialite command-line tool (to read the source).
"""
import binascii
import subprocess
import sys

import shapely

TOLERANCE = 0.01  # degrees, about 1 km


def main(source, out_path):
    dump = subprocess.run(
        ["spatialite", "-batch", "-noheader", "-separator", "|", source,
         "SELECT tzid, Hex(ST_AsBinary(geom)) FROM tz_world ORDER BY tzid;"],
        check=True, capture_output=True, text=True,
    ).stdout
    names, geoms = [], []
    for line in dump.splitlines():
        if "|" not in line:
            continue
        name, wkb = line.split("|", 1)
        names.append(name)
        geoms.append(shapely.make_valid(shapely.from_wkb(binascii.unhexlify(wkb.strip()))))
    before = sum(shapely.get_num_coordinates(g) for g in geoms)
    if not shapely.coverage_is_valid(geoms):
        print("warning: the time zones are not a clean coverage; simplifying anyway", file=sys.stderr)
    simple = shapely.coverage_simplify(geoms, TOLERANCE)
    after = sum(shapely.get_num_coordinates(g) for g in simple)

    with open(out_path, "w", encoding="utf-8") as out:
        out.write('CREATE TABLE "tz_world" ("pk_uid" INTEGER PRIMARY KEY AUTOINCREMENT, "tzid" TEXT);\n')
        out.write("SELECT AddGeometryColumn('tz_world', 'geom', 4326, 'MULTIPOLYGON', 2);\n")
        out.write("BEGIN;\n")
        for name, geom in zip(names, simple):
            polys = [p for p in getattr(geom, "geoms", [geom]) if p.geom_type == "Polygon" and not p.is_empty]
            if not polys:
                continue
            wkb = shapely.to_wkb(shapely.MultiPolygon(polys), hex=True)
            safe = name.replace("'", "''")
            out.write(f"INSERT INTO tz_world (tzid, geom) VALUES ('{safe}', CastToMultiPolygon(GeomFromWKB(X'{wkb}', 4326)));\n")
        out.write("COMMIT;\n")
        out.write("SELECT CreateSpatialIndex('tz_world', 'geom');\n")
        # Only WGS 84 is used: drop the few thousand other coordinate systems the spatialite tool fills in.
        out.write("DELETE FROM spatial_ref_sys_aux WHERE srid <> 4326;\nDELETE FROM spatial_ref_sys WHERE srid <> 4326;\n")
        out.write("DELETE FROM sql_statements_log;\nVACUUM;\nANALYZE;\n")
    print(f"{len(names)} zones, {before} -> {after} points", file=sys.stderr)


if __name__ == "__main__":
    main(*sys.argv[1:3])
