#!/bin/bash
# Makes the three files the app bundles for building route files on the phone, in app/src/main/assets/valhalla/:
#   admins.sqlite  every country and state, simplified, with its driving side (make_admins.py)
#   tz.sqlite      the world's time zones, simplified (make_timezones.py)
#   config.json    Valhalla 3.9.3's default configuration, which the app fills in per build (paths, cache, threads)
# All three are made with Valhalla 3.9.3 itself (the pyvalhalla wheel), the same version as libcalmvalhalla.so.
#
# Usage: make-data.sh <work-dir>
#   <work-dir> keeps the downloads (Natural Earth, about 20 MB; the time-zone shapes, about 120 MB) for reruns. If
#   <work-dir>/data/tz.sqlite exists (Valhalla's own valhalla_build_timezones output) it's used as it is.
# Needs: python3, Homebrew spatialite-tools and osmium-tool, curl, unzip; network for the first run.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
ASSETS="$(cd "$HERE/../../../app/src/main" && pwd)/assets/valhalla"
WORK="${1:?usage: make-data.sh <work-dir>}"
mkdir -p "$WORK" && WORK="$(cd "$WORK" && pwd)"
mkdir -p "$WORK/ne" "$WORK/data" "$WORK/admins" "$WORK/tzsmall" "$ASSETS"

# Python with Valhalla 3.9.3 (its tools) and the geometry libraries.
VENV="$WORK/calm-data-venv"
[ -x "$VENV/bin/python" ] || { python3 -m venv "$VENV"; "$VENV/bin/pip" -q install pyvalhalla==3.9.3 shapely pyshp; }
PY="$VENV/bin/python"
VBIN="$("$PY" -I -c 'import valhalla, pathlib; print(pathlib.Path(valhalla.__file__).parent / "bin")')"

# Natural Earth 1:10m countries and states (public domain).
for f in ne_10m_admin_0_countries ne_10m_admin_1_states_provinces; do
  if [ ! -s "$WORK/ne/$f.shp" ]; then
    curl -sSL -o "$WORK/ne/$f.zip" "https://naciscdn.org/naturalearth/10m/cultural/$f.zip"
    unzip -oq "$WORK/ne/$f.zip" -d "$WORK/ne"
  fi
done

# Valhalla's default configuration (paths are placeholders the app replaces).
"$VENV/bin/valhalla_build_config" --mjolnir-tile-dir /calm/tiles --mjolnir-admin /calm/admins.sqlite \
  --mjolnir-timezone /calm/tz.sqlite > "$WORK/config.json"

# Admins: an OSM file of simplified boundaries, Valhalla's own admin builder, then the driving-side fixes.
cd "$WORK/admins"
"$PY" -I "$HERE/make_admins.py" "$WORK/ne/ne_10m_admin_0_countries.shp" "$WORK/ne/ne_10m_admin_1_states_provinces.shp" \
  admins.osm fix.sql
osmium cat admins.osm -o admins.osm.pbf --overwrite
"$PY" -I - "$WORK/config.json" "$WORK/admins/admins.sqlite" > admins-config.json <<'PY'
import json, sys
c = json.load(open(sys.argv[1])); c["mjolnir"]["admin"] = sys.argv[2]; print(json.dumps(c))
PY
rm -f admins.sqlite
"$VBIN/valhalla_build_admins" -c admins-config.json admins.osm.pbf 2> admins.log || { tail -20 admins.log; exit 1; }
spatialite admins.sqlite < fix.sql > /dev/null

# Time zones: Valhalla's own world file, simplified.
if [ ! -s "$WORK/data/tz.sqlite" ]; then
  VALHALLA_SRC="$WORK/src/valhalla"
  [ -d "$VALHALLA_SRC" ] || git clone -q --depth 1 --branch 3.9.3 https://github.com/valhalla/valhalla.git "$VALHALLA_SRC"
  ( mkdir -p "$WORK/data/tzbuild" && cd "$WORK/data/tzbuild" && \
    sh "$VALHALLA_SRC/scripts/valhalla_build_timezones" > "$WORK/data/tz.sqlite" )
fi
cd "$WORK/tzsmall"
"$PY" -I "$HERE/make_timezones.py" "$WORK/data/tz.sqlite" tz.sql
rm -f tz.sqlite
spatialite tz.sqlite < tz.sql > /dev/null 2>&1

cp "$WORK/admins/admins.sqlite" "$ASSETS/admins.sqlite"
cp "$WORK/tzsmall/tz.sqlite" "$ASSETS/tz.sqlite"
cp "$WORK/config.json" "$ASSETS/config.json"
ls -l "$ASSETS"
