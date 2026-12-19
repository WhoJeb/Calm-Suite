#!/bin/bash
# Reference build on the Mac: Melbourne route files with Valhalla 3.9.3 from the pyvalhalla wheel
# (Homebrew has no valhalla formula), plus tz.sqlite for time-dependent routing.
#
# Usage: mac-reference.sh <work-dir>
#   expects <work-dir>/data/Melbourne.osm.pbf (fetch-data.sh); writes <work-dir>/mac/.
# Needs: python3, Homebrew spatialite-tools (only for tz.sqlite).
set -euo pipefail
WORK="${1:?usage: mac-reference.sh <work-dir>}"
HERE="$(cd "$(dirname "$0")" && pwd)"
PBF="$WORK/data/Melbourne.osm.pbf"
OUT="$WORK/mac"
VENV="$WORK/venv"
mkdir -p "$OUT"

[ -x "$VENV/bin/valhalla_build_tiles" ] || { python3 -m venv "$VENV"; "$VENV/bin/pip" -q install pyvalhalla==3.9.3; }
export PATH="$VENV/bin:$PATH"

# Timezones: the world tz polygons (timezone-boundary-builder) as SpatiaLite, shared by the Mac and phone builds.
if [ ! -s "$WORK/data/tz.sqlite" ]; then
  ( mkdir -p "$WORK/data/tzbuild" && cd "$WORK/data/tzbuild" && \
    sh "$WORK/src/valhalla/scripts/valhalla_build_timezones" > "$WORK/data/tz.sqlite" )
fi

# Same config the phone uses (phone-config.py rewrites only the paths and concurrency).
valhalla_build_config \
  --mjolnir-tile-dir "$OUT/tiles" \
  --mjolnir-tile-extract "$OUT/routes.tar" \
  --mjolnir-traffic-extract "$OUT/traffic.tar" \
  --mjolnir-admin "$OUT/admins.sqlite" \
  --mjolnir-timezone "$WORK/data/tz.sqlite" \
  > "$OUT/valhalla.json"

rm -rf "$OUT/tiles" "$OUT/routes.tar" "$OUT/admins.sqlite"
# Admins from the stand-in boundaries (make-admin-stub.py): the BBBike box cuts the real ones (see the report).
if [ ! -s "$WORK/data/admins-stub.osm.pbf" ]; then
  python3 -I "$HERE/make-admin-stub.py" 143.9326649 -38.3425401 147.1623026 -36.0137962 > "$WORK/data/admins-stub.osm"
  osmium cat "$WORK/data/admins-stub.osm" -o "$WORK/data/admins-stub.osm.pbf" --overwrite
fi
/usr/bin/time -l valhalla_build_admins -c "$OUT/valhalla.json" "$WORK/data/admins-stub.osm.pbf" 2> "$OUT/admins.time.log"
/usr/bin/time -l valhalla_build_tiles -c "$OUT/valhalla.json" "$PBF" 2> "$OUT/tiles.time.log"
# One routes.tar, as the city download stores it (ADR 0005 decision 1).
valhalla_build_extract -c "$OUT/valhalla.json" -v --overwrite 2> "$OUT/extract.log"
ls -l "$OUT/routes.tar"
# Routes, one answer per request file.
BIN="$(ls -d "$VENV"/lib/python3*/site-packages/valhalla/bin)"
mkdir -p "$OUT/results"
for f in "$HERE"/requests/*.json; do
  "$BIN/valhalla_service" "$OUT/valhalla.json" route "$f" > "$OUT/results/$(basename "$f")" 2>/dev/null
done
# Which side of the road: trace_attributes on Collins St returns the edge's drive_on_right and the admins.
"$BIN/valhalla_service" "$OUT/valhalla.json" trace_attributes "$HERE/checks/driving-side.json" > "$OUT/results/driving-side.check" 2>/dev/null
du -sh "$OUT/tiles"
tail -20 "$OUT/tiles.time.log"
