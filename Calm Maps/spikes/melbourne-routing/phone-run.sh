#!/bin/bash
# Push the Android-built Valhalla tools and Melbourne data to the phone, build the route files there, run the routes,
# pull the results and compare them with the Mac's.
#
# Usage: phone-run.sh <work-dir> [cleanup]
#   <work-dir> as for build-android.sh / mac-reference.sh (out/android-arm64, data/, mac/).
#   "cleanup" only deletes /data/local/tmp/calm-maps-spike on the phone.
# Phone rules: user 0 only, only /data/local/tmp/calm-maps-spike, no settings changed, nothing installed.
set -euo pipefail
WORK="${1:?usage: phone-run.sh <work-dir> [cleanup]}"
HERE="$(cd "$(dirname "$0")" && pwd)"
SERIAL="${ANDROID_SERIAL:-5A071JEBF23250}"
ADB=(adb -s "$SERIAL")
DIR=/data/local/tmp/calm-maps-spike

if [ "${2:-}" = cleanup ]; then
  "${ADB[@]}" shell "rm -rf $DIR" && echo "removed $DIR"
  exit 0
fi

free_kb=$("${ADB[@]}" shell "df -k /data/local/tmp | tail -1" | awk '{print $4}')
echo "free on /data: $((free_kb / 1024)) MB"
[ "$free_kb" -gt 1500000 ] || { echo "less than 1.5 GB free on the phone; stopping"; exit 1; }

# Phone config: the Mac's, with phone paths.
python3 -I - "$WORK/mac/valhalla.json" "$WORK/out/valhalla.phone.json" "$WORK" "$DIR" <<'PY'
import json, sys
src, dst, work, d = sys.argv[1:5]
c = json.load(open(src))
m = c["mjolnir"]
m["tile_dir"] = f"{d}/tiles"
m["tile_extract"] = f"{d}/routes.tar"
m["traffic_extract"] = f"{d}/traffic.tar"
m["admin"] = f"{d}/admins.sqlite"
m["timezone"] = f"{d}/data/tz.sqlite"
json.dump(c, open(dst, "w"), indent=2)
PY

"${ADB[@]}" shell "mkdir -p $DIR/bin $DIR/data $DIR/requests $DIR/checks"
"${ADB[@]}" push "$WORK"/out/android-arm64/* "$DIR/bin/" > /dev/null
"${ADB[@]}" push "$WORK/data/Melbourne.osm.pbf" "$WORK/data/admins-stub.osm.pbf" "$WORK/data/tz.sqlite" "$DIR/data/" > /dev/null
"${ADB[@]}" push "$HERE"/requests/*.json "$DIR/requests/" > /dev/null
"${ADB[@]}" push "$HERE"/checks/*.json "$DIR/checks/" > /dev/null
"${ADB[@]}" push "$WORK/out/valhalla.phone.json" "$DIR/valhalla.json" > /dev/null
"${ADB[@]}" push "$HERE/phone/build-on-phone.sh" "$DIR/build-on-phone.sh" > /dev/null
"${ADB[@]}" shell "chmod 755 $DIR/bin/* $DIR/build-on-phone.sh"

echo "before: $("${ADB[@]}" shell "dumpsys battery | grep -E ' (AC powered|level|temperature):' | tr -s ' ' | tr '\n' ' '")"
"${ADB[@]}" shell "cd $DIR && nohup sh build-on-phone.sh > run.log 2>&1 &"

# Wait (at most 90 minutes), watching free space; stop the build if the phone gets under 500 MB free.
deadline=$(( $(date +%s) + 90 * 60 ))
while ! "${ADB[@]}" shell "test -f $DIR/done.marker"; do
  [ "$(date +%s)" -lt "$deadline" ] || { echo "over 90 minutes; stopping"; "${ADB[@]}" shell "pkill -f valhalla_build_tiles"; exit 1; }
  free_kb=$("${ADB[@]}" shell "df -k /data/local/tmp | tail -1" | awk '{print $4}')
  if [ "$free_kb" -lt 500000 ]; then echo "phone under 500 MB free; stopping"; "${ADB[@]}" shell "pkill -f valhalla_"; exit 1; fi
  sleep 15
done
echo "after: $("${ADB[@]}" shell "dumpsys battery | grep -E ' (AC powered|level|temperature):' | tr -s ' ' | tr '\n' ' '")"

mkdir -p "$WORK/phone"
rm -rf "$WORK/phone/results"
for f in admins.log tiles.log valhalla-logcat.txt sampler.log start.time end.time routes-tar.size tiles.size run.log; do
  "${ADB[@]}" pull "$DIR/$f" "$WORK/phone/$f" > /dev/null || true
done
"${ADB[@]}" pull "$DIR/results" "$WORK/phone/" > /dev/null

echo "wall time: $(( $(cat "$WORK/phone/end.time") - $(cat "$WORK/phone/start.time") )) s (admins + tiles)"
grep -E "Real time|Max RSS" "$WORK/phone/tiles.log" "$WORK/phone/admins.log" || true
cat "$WORK/phone/routes-tar.size" "$WORK/phone/tiles.size"
python3 -I - "$WORK/phone/sampler.log" <<'PY'
import re, sys
disk = mem = hwm = 0; low = None; temps = []
for line in open(sys.argv[1]):
    d = dict(re.findall(r"(\w+)=(\S*)", line))
    disk = max(disk, int(d.get("disk_kb") or 0)); hwm = max(hwm, int(d.get("build_tiles_vmhwm_kb") or 0))
    a = int(d.get("memavail_kb") or 0); low = a if low is None else min(low, a)
    bt = line.split("battery_level_temp=")[1].split()[:2]
    if len(bt) == 2 and bt[0].isdigit() and bt[1].isdigit(): temps.append((int(bt[0]), int(bt[1]) / 10))
print(f"peak tile dir: {disk // 1024} MB; build_tiles VmHWM: {hwm // 1024} MB; lowest MemAvailable: {(low or 0) // 1024} MB")
if temps: print(f"battery: {temps[0][0]}% -> {temps[-1][0]}%, temp {temps[0][1]} -> max {max(t for _, t in temps)} C")
PY
python3 -I "$HERE/compare-routes.py" "$WORK/mac/results" "$WORK/phone/results"
