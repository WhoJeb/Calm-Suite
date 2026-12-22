#!/bin/bash
# After phone-run.sh: time the predicted-speed step (valhalla_add_predicted_traffic) on the phone-built tiles, with a
# synthetic profile on every drivable edge (make-traffic-csv.py), and check that 08:00 and 22:00 now take different
# times. Changes the tiles on the phone, so run it after the route comparison.
#
# Usage: phone-traffic-test.sh <work-dir>
set -euo pipefail
WORK="${1:?usage: phone-traffic-test.sh <work-dir>}"
HERE="$(cd "$(dirname "$0")" && pwd)"
ADB=(adb -s "${ANDROID_SERIAL:-5A071JEBF23250}")
DIR=/data/local/tmp/calm-maps-spike
OUT="$WORK/phone/traffic"
rm -rf "$OUT" && mkdir -p "$OUT"

"${ADB[@]}" shell "cd $DIR && LD_LIBRARY_PATH=$DIR/bin toybox time -v bin/valhalla_ways_to_edges -c valhalla.json > ways.log 2>&1"
"${ADB[@]}" pull "$DIR/tiles/way_edges.txt" "$OUT/way_edges.txt" > /dev/null
"${ADB[@]}" pull "$DIR/ways.log" "$OUT/ways.log" > /dev/null
python3 -I "$HERE/make-traffic-csv.py" "$OUT/way_edges.txt" "$OUT/csv"
( cd "$OUT/csv" && tar cf ../traffic-csv.tar . )
"${ADB[@]}" shell "rm -rf $DIR/traffic && mkdir -p $DIR/traffic"
"${ADB[@]}" push "$OUT/traffic-csv.tar" "$DIR/traffic-csv.tar" > /dev/null
"${ADB[@]}" shell "cd $DIR/traffic && toybox tar xf ../traffic-csv.tar && rm ../traffic-csv.tar"
"${ADB[@]}" shell "cd $DIR && LD_LIBRARY_PATH=$DIR/bin toybox time -v bin/valhalla_add_predicted_traffic -c valhalla.json -s traffic > traffic.log 2>&1; echo exit \$? >> traffic.log"
"${ADB[@]}" pull "$DIR/traffic.log" "$OUT/traffic.log" > /dev/null
# Same trip, Monday 08:00 and 22:00, after the profiles are in.
for t in 08:00 22:00; do
  req=$(python3 -I -c "import json,sys; r=json.load(open(sys.argv[1])); r['date_time']['value']='2026-12-21T$t'; print(json.dumps(r))" "$HERE/requests/2-fitzroy-to-st-kilda.json")
  "${ADB[@]}" shell "cd $DIR && LD_LIBRARY_PATH=$DIR/bin bin/valhalla_service valhalla.json route '$req' 2>/dev/null" > "$OUT/fitzroy-st-kilda-$t.json"
  python3 -I -c "import json,sys; t=json.load(open(sys.argv[1]))['trip']['summary']; print(sys.argv[2], round(t['length'],2),'km', round(t['time']/60,1),'min')" "$OUT/fitzroy-st-kilda-$t.json" "$t"
done
grep -E "Real time|Max RSS|exit" "$OUT/ways.log" "$OUT/traffic.log"
grep -iE "edges|coverage|tiles|error" "$OUT/traffic.log" | head -20
