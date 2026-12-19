# Offline routing in the app: smoke test (about 10 minutes)

This checks the real app on the Pixel: it builds Melbourne's route files with its own Valhalla, then routes with no
signal. Run everything from `Calm Maps/android`.

## 1. Install and open once

```sh
./gradlew :app:assembleDebug
adb install --user 0 -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n app.calm.maps/.MainActivity   # Android ignores broadcasts to a freshly installed app until it's opened
```

## 2. Build Melbourne's route files (the hidden debug trigger)

In one terminal, watch the log:

```sh
adb logcat -c && adb logcat -s RouteFiles RouteBuild valhalla OfflineRouters ValhallaNative
```

In another, start the build. `--ez now true` drops the "charging and Wi-Fi" rule for the test; leave it out to check
that the build waits until the phone is plugged in and on Wi-Fi.

```sh
adb shell am broadcast -n app.calm.maps/.data.offline.routes.DebugRouteBuild -a app.calm.maps.DEBUG_BUILD_ROUTES --ez now true
```

Expect:
- a toast, then the notification "Melbourne: building routes" counting "1 of 9 · Downloading map data" up to "9 of 9";
- the build in its own process while it runs: `adb shell ps -A | grep calm` shows `app.calm.maps:routebuild`;
- `RouteBuild` lines like `parse took 21000 ms`, ending with `speeds took ... {"ok":true,"tiles":..,"edgesWithProfile":..}`
  (`edgesWithProfile` should be many thousands; 0 means the peak-hour speeds are missing);
- finally `RouteFiles: Route files for melbourne: ~195000000 bytes in ~150 s`.

Optional, during the build: `adb shell dumpsys meminfo app.calm.maps:routebuild | grep TOTAL` (the spike peaked at
1.65 GB with a 1 GB cache; this build uses 256 MB, so expect less).

Check the files:

```sh
adb shell run-as app.calm.maps ls -la no_backup/route-areas/melbourne
adb shell run-as app.calm.maps cat no_backup/route-areas/melbourne/area.json
```

There should be only `routes.tar` (about 195 MB) and `area.json` (with `"valhalla": "3.9.3"`); no `melbourne.building`
folder should be left.

## 3. Route with no signal

1. Turn on airplane mode (Wi-Fi off too).
2. Plan a trip from Flinders St at Queen St to West Melbourne (or any two places in Melbourne).
3. The route sheet's label reads **1 ROUTE · offline route** (or 2 or 3 routes). Avoid tolls and Avoid motorways still work.
4. Start the drive (long-press Start for the demo drive): the speed-limit ring shows limits (40 on Flinders St).
   Leaving the route reroutes with no signal.
5. Peak hour: with **Later**, pick next Monday 08:00, then 22:00. The 08:00 time is longer (CBD streets are
   slowed to 0.6 of their speed in the peaks).
6. A trip with a stop outside Melbourne (Geelong, say) fails calmly with no signal ("No signal, and this trip isn't in
   a downloaded city"). With signal back it routes online, with no "offline route" note.

## If something goes wrong

- `Offline routing isn't available on this phone`: the native library didn't load; look for `ValhallaNative` in logcat.
- `Android stopped the route build part-way`: the build process was killed (probably memory). The job retries up to
  three times, picking up at the step it stopped in.
- `Not enough space to build Melbourne's route files...`: needs about 0.9 GB free while building.
- To start again from nothing: `adb shell run-as app.calm.maps rm -rf no_backup/route-areas`.
