#!/system/bin/sh
# Runs ON the phone (adb shell, user 0, in /data/local/tmp/calm-maps-spike). Builds Melbourne's route files and
# records time, peak memory, peak disk, free memory and battery while it runs. Started by phone-run.sh with nohup
# so a USB hiccup doesn't kill it.
DIR=/data/local/tmp/calm-maps-spike
cd "$DIR" || exit 1
export LD_LIBRARY_PATH="$DIR/bin"
rm -rf tiles results done.marker sampler.log
mkdir -p tiles results

# Sampler: every 2 s, tile dir size (KB), MemAvailable (KB), battery level and temperature (tenths of a degree C).
(
  while [ ! -f done.marker ]; do
    t=$(date +%s)
    disk=$(du -sk tiles 2>/dev/null | cut -f1)
    avail=$(grep MemAvailable /proc/meminfo | tr -s ' ' | cut -d' ' -f2)
    batt=$(dumpsys battery 2>/dev/null | grep -E ' (level|temperature):' | tr -s ' ' | cut -d' ' -f3 | tr '\n' ' ')
    pid=$(pidof valhalla_build_tiles)
    hwm=""
    [ -n "$pid" ] && hwm=$(grep VmHWM /proc/$pid/status 2>/dev/null | tr -s ' ' | cut -d' ' -f2)
    echo "$t disk_kb=$disk memavail_kb=$avail battery_level_temp=$batt build_tiles_vmhwm_kb=$hwm" >> sampler.log
    sleep 2
  done
) &

date +%s > start.time
toybox time -v bin/valhalla_build_admins -c valhalla.json data/admins-stub.osm.pbf > admins.log 2>&1
echo "admins exit $?" >> admins.log
toybox time -v bin/valhalla_build_tiles -c valhalla.json data/Melbourne.osm.pbf > tiles.log 2>&1
echo "tiles exit $?" >> tiles.log
date +%s > end.time
# Valhalla logs to logcat on Android (tag "valhalla"), not stdout: keep its step timings.
logcat -d -v time -s valhalla > valhalla-logcat.txt 2>/dev/null

# One routes.tar, as a city download stores it (plain tar; Valhalla reads it without the optional index).
( cd tiles && toybox tar cf ../routes.tar . ) && ls -l routes.tar > routes-tar.size && rm -f routes.tar
du -sk tiles > tiles.size

# Routes from the phone-built tiles (tile_dir; there's no routes.tar any more, so Valhalla reads the folder).
for f in requests/*.json; do
  n=$(basename "$f")
  bin/valhalla_service valhalla.json route "$f" > "results/$n" 2> "results/${n%.json}.err"
done
bin/valhalla_service valhalla.json trace_attributes checks/driving-side.json > results/driving-side.check 2> results/driving-side.err
touch done.marker
