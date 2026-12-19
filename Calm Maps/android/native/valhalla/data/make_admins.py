#!/usr/bin/env python3
"""Writes the OSM file the bundled admins.sqlite is built from: every country and state of the world, simplified.

Why: Valhalla's route-file build reads which country and state each road is in from an admin database
(`mjolnir.admin`): above all which side of the road is driven on, which feeds turn costs and instructions. A city
extract cut by a box (BBBike) has its country and state boundaries cut too, so Valhalla skips them and assumes driving
on the right. The app ships one small world table instead (ADR 0005 decision 6, "a small bundled table").

Source: Natural Earth 1:10m admin-0 countries and admin-1 states and provinces (public domain), which together are a
clean coverage of the world's land. The states are simplified as a coverage (shared borders stay shared, so no gaps
open between them), then each is pushed about 5 km out to sea, so that coastal roads, piers and bridges just off
Natural Earth's coarse coastline still land in their state. Countries are the union of their states, coarser and
pushed further out to sea: Valhalla always prefers a state, so a country only catches points that are in no state.

Valhalla's own valhalla_build_admins (3.9.3, the app's version) then turns this file into admins.sqlite, and
fix_admins.sql (written next to the output) sets what its name-based Lua rules can't know from Natural Earth's names:
the driving side and intersection-name rule of each country by ISO code (the same countries as Valhalla's
lua/admin.lua), and each state's country.

Usage: make_admins.py <ne_10m_admin_0_countries.shp> <ne_10m_admin_1_states_provinces.shp> <out.osm> <fix.sql>
Needs: shapely >= 2.1 (coverage_simplify), pyshp.
"""
import sys
from xml.sax.saxutils import quoteattr

import shapefile
import shapely
from shapely.geometry import MultiPolygon, Polygon, shape
from shapely.strtree import STRtree

TOLERANCE = 0.02  # degrees, about 2 km: states are only told apart near their borders, where little depends on it
COUNTRY_TOLERANCE = 0.05  # countries only catch what no state does (well out to sea), so they can be coarse
COUNTRY_BUFFER = 0.15  # degrees, about 15 km out to sea
# Valhalla's own name for a country where its country-specific road access rules (adminconstants.h) need it.
NAME_OVERRIDES = {"USA": "United States", "TUR": "Türkiye", "THA": "ประเทศไทย"}
SEA_BUFFER = 0.05  # degrees, about 4-5 km out to sea

# Valhalla 3.9.3 lua/admin.lua's left-driving countries (it matches them by OSM name; Natural Earth's names differ,
# so they're listed by ISO 3166-1 code here). England, Scotland, Wales and Northern Ireland are the United Kingdom.
DRIVE_ON_LEFT = set("""
AI AG AU BD BB BM BT BW VG BN KY CK CY DM TL GB FK GD GG GY HK IN ID IE IM JM JP JE KE KI LS MO MW MY MV MT MU MZ MS
NA NR NP NZ NU PK PG PN SH KN LC VC WS SC SG SB SO ZA LK SR SZ TZ TH BS TK TO TT TC TV UG VI FJ ZM ZW
""".split())
# lua/admin.lua's allow_intersection_names.
INTERSECTION_NAMES = {"JP", "KP", "KR", "NI"}
WORLD = shapely.box(-180, -90, 180, 90)


def polygons(geom):
    if isinstance(geom, Polygon):
        return [geom]
    if isinstance(geom, MultiPolygon):
        return list(geom.geoms)
    if hasattr(geom, "geoms"):
        return [p for g in geom.geoms for p in polygons(g)]
    return []


def clean(text):
    return (text or "").strip()


def main(admin0_path, admin1_path, out_path, fix_path):
    countries = {}
    for rec in shapefile.Reader(admin0_path).records():
        iso = clean(rec["ISO_A2_EH"])
        countries[rec["ADM0_A3"]] = {
            "name": NAME_OVERRIDES.get(rec["ADM0_A3"], clean(rec["ADMIN"])),
            "name_en": clean(rec["NAME_EN"]) or clean(rec["ADMIN"]),
            "iso": iso if len(iso) == 2 and iso.isalpha() else None,
        }

    reader = shapefile.Reader(admin1_path)
    records = reader.records()
    geoms = [shapely.make_valid(shape(s.__geo_interface__)) for s in reader.shapes()]
    assert shapely.coverage_is_valid(geoms), "Natural Earth admin-1 is no longer a clean coverage"
    geoms = list(shapely.coverage_simplify(geoms, TOLERANCE))

    # Out to sea: each state's buffer, less every other state's land.
    tree = STRtree(geoms)
    states = []
    for i, (rec, geom) in enumerate(zip(records, geoms)):
        if geom.is_empty:
            continue
        grown = geom.buffer(SEA_BUFFER, quad_segs=2, join_style="mitre", mitre_limit=2.0)
        others = [geoms[j] for j in tree.query(grown) if j != i and not geoms[j].is_empty]
        if others:
            grown = grown.difference(shapely.union_all(others))
        grown = shapely.union(grown, geom)  # never lose the state's own land to rounding
        grown = grown.intersection(WORLD)  # the sea buffer mustn't cross the antimeridian or the poles
        parts = [p for p in polygons(shapely.make_valid(grown)) if p.area > 1e-8]
        if parts:
            states.append((rec, MultiPolygon(parts)))

    # Countries are their states put together.
    by_country = {}
    for rec, geom in states:
        by_country.setdefault(rec["adm0_a3"], []).append(geom)

    out = open(out_path, "w", encoding="utf-8")
    out.write('<?xml version="1.0" encoding="UTF-8"?>\n<osm version="0.6" generator="calm-maps make_admins.py">\n')
    ids = {"node": 1, "way": 1, "relation": 1}
    relations = []

    def ring(coords):
        coords = list(coords)
        if coords[0] == coords[-1]:
            coords = coords[:-1]
        first = ids["node"]
        for lon, lat in coords:
            out.write(f'  <node id="{ids["node"]}" version="1" lat="{lat:.6f}" lon="{lon:.6f}"/>\n')
            ids["node"] += 1
        way = ids["way"]
        ids["way"] += 1
        refs = list(range(first, ids["node"])) + [first]
        relations.append(("way", way, refs))
        return way

    fix = open(fix_path, "w", encoding="utf-8")
    fix.write("-- Written by make_admins.py: run on Valhalla's admins.sqlite after valhalla_build_admins.\nBEGIN;\n")

    def relation(level, name, key, tags, geom):
        members = []
        for poly in polygons(geom):
            members.append(("outer", ring(poly.exterior.coords)))
            members += [("inner", ring(r.coords)) for r in poly.interiors]
        rid = ids["relation"]
        ids["relation"] += 1
        # name:en carries a unique key until fix.sql puts the English name back, so the fixes find each row.
        all_tags = {"type": "boundary", "boundary": "administrative", "admin_level": str(level), "name": name,
                    "name:en": key, **tags}
        return rid, members, all_tags

    rels = []
    country_keys = {}
    for adm0, parts in sorted(by_country.items()):
        c = countries.get(adm0) or {"name": adm0, "name_en": adm0, "iso": None}
        key = f"calm:{adm0}"
        country_keys[adm0] = key
        tags = {"ISO3166-1": c["iso"], "ISO3166-1:alpha2": c["iso"]} if c["iso"] else {}
        name = c["name"]
        level = 2
        if name == "France":
            # lua/admin.lua drops a level-2 "France" and expects OSM's level-3 "Metropolitan France" instead.
            level, key = 3, "Metropolitan France"
            country_keys[adm0] = key
        coarse = shapely.union_all(parts).simplify(COUNTRY_TOLERANCE)
        coarse = coarse.buffer(COUNTRY_BUFFER, quad_segs=1, join_style="mitre", mitre_limit=2.0).intersection(WORLD)
        rels.append(relation(level, name, key, tags, shapely.make_valid(coarse)))
        left = c["iso"] in DRIVE_ON_LEFT
        names = c["iso"] in INTERSECTION_NAMES
        fix.write(
            f"UPDATE admins SET drive_on_right = {0 if left else 1}, allow_intersection_names = {1 if names else 0} "
            f"WHERE admin_level = 2 AND name_en = {sql(key)};\n"
        )
        c["left"], c["names"] = left, names

    for rec, geom in states:
        adm0 = rec["adm0_a3"]
        iso2 = clean(rec["iso_3166_2"])
        key = f"calm:{adm0}:{clean(rec['adm1_code'])}"
        name = clean(rec["name"]) or clean(rec["name_en"]) or iso2
        tags = {"ISO3166-2": iso2} if iso2 else {}
        rels.append(relation(4, name, key, tags, geom))
        c = countries.get(adm0, {})
        fix.write(
            f"UPDATE admins SET parent_admin = (SELECT rowid FROM admins WHERE admin_level = 2 AND name_en = "
            f"{sql(country_keys[adm0])}), drive_on_right = {0 if c.get('left') else 1}, "
            f"allow_intersection_names = {1 if c.get('names') else 0}, name_en = {sql(clean(rec['name_en']) or name)} "
            f"WHERE admin_level = 4 AND name_en = {sql(key)};\n"
        )

    for adm0, key in country_keys.items():
        c = countries.get(adm0) or {"name_en": adm0}
        fix.write(f"UPDATE admins SET name_en = {sql(c['name_en'])} WHERE admin_level = 2 AND name_en = {sql(key)};\n")
    # Only WGS 84 is ever used: drop the other few thousand coordinate systems SpatiaLite fills in.
    fix.write("DELETE FROM spatial_ref_sys_aux WHERE srid <> 4326;\nDELETE FROM spatial_ref_sys WHERE srid <> 4326;\n")
    fix.write("DELETE FROM sql_statements_log;\nCOMMIT;\nVACUUM;\n")
    fix.close()

    for kind, way, refs in relations:
        out.write(f'  <way id="{way}" version="1">\n')
        out.write("".join(f'    <nd ref="{r}"/>\n' for r in refs))
        out.write("  </way>\n")
    for rid, members, tags in rels:
        out.write(f'  <relation id="{rid}" version="1">\n')
        for role, way in members:
            out.write(f'    <member type="way" ref="{way}" role="{role}"/>\n')
        for k, v in tags.items():
            if v:
                out.write(f"    <tag k={quoteattr(k)} v={quoteattr(v)}/>\n")
        out.write("  </relation>\n")
    out.write("</osm>\n")
    out.close()
    print(f"{len(by_country)} countries, {len(states)} states, {ids['node'] - 1} nodes", file=sys.stderr)


def sql(text):
    return "'" + text.replace("'", "''") + "'"


if __name__ == "__main__":
    main(*sys.argv[1:5])
