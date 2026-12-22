#!/usr/bin/env python3
"""Write a tiny OSM file with stand-in admin boundaries for a city extract.

Why: a BBBike city is cut by a box, so the real Australia and Victoria boundary relations arrive incomplete and
valhalla_build_admins skips them ("degenerate"). With no country, Valhalla assumes driving on the right. This stub
gives Valhalla one box-shaped Australia (admin_level 2, so lua/admin.lua sets drive_on_right=false) and one
Victoria (admin_level 4) covering the extract. It's the "small bundled table" ADR 0005 decision 6 allows for.

Usage: make-admin-stub.py <min_lon> <min_lat> <max_lon> <max_lat> > admins-stub.osm
then:  osmium cat admins-stub.osm -o admins-stub.osm.pbf
"""
import sys

min_lon, min_lat, max_lon, max_lat = (float(x) for x in sys.argv[1:5])
pad = 0.05
corners = [
    (min_lat - pad, min_lon - pad),
    (min_lat - pad, max_lon + pad),
    (max_lat + pad, max_lon + pad),
    (max_lat + pad, min_lon - pad),
]
base = 9_000_000_000_000
out = ['<?xml version="1.0" encoding="UTF-8"?>', '<osm version="0.6" generator="calm-maps-spike">']
for i, (lat, lon) in enumerate(corners):
    out.append(f'  <node id="{base + i}" version="1" lat="{lat:.7f}" lon="{lon:.7f}"/>')
out.append(f'  <way id="{base}" version="1">')
for i in list(range(len(corners))) + [0]:
    out.append(f'    <nd ref="{base + i}"/>')
out.append('  </way>')
for rel_id, tags in (
    (base, {"type": "boundary", "boundary": "administrative", "admin_level": "2", "name": "Australia",
            "name:en": "Australia", "ISO3166-1": "AU", "ISO3166-1:alpha2": "AU"}),
    (base + 1, {"type": "boundary", "boundary": "administrative", "admin_level": "4", "name": "Victoria",
                "name:en": "Victoria", "ISO3166-2": "AU-VIC"}),
):
    out.append(f'  <relation id="{rel_id}" version="1">')
    out.append(f'    <member type="way" ref="{base}" role="outer"/>')
    for k, v in tags.items():
        out.append(f'    <tag k="{k}" v="{v}"/>')
    out.append('  </relation>')
out.append('</osm>')
print("\n".join(out))
