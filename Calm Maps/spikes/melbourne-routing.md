# Spike: Melbourne route files built on the phone

Date: 2026-12-19. Tests ADR 0005 decision 6 (and the time-of-day checks in ADR 0007 decision 4 and its amendment).
Scripts to repeat it: `Calm Maps/spikes/melbourne-routing/`.

## Verdict: PASS

On the Pixel 9a, Valhalla's own tile builder turned the BBBike Melbourne extract into route files in **91 seconds**, against a pass mark of about an hour. **All 9 test routes from the phone-built files are identical** to the routes from the same files built on the Mac: same shape, length, time and manoeuvres. The build knows Australia drives on the left. Time-limited turn bans work offline.

Some caveats. None of them changes the verdict, but each is work for the next step (see "What this didn't prove").

- The build ran from `adb shell`, not inside the app.
- `tz.sqlite` was made on the Mac.
- The admin areas came from a small stand-in file (see below).
- The speed-profile step used made-up profiles.

## Numbers

| | Mac (reference) | Pixel 9a (phone) |
|---|---|---|
| Machine | Apple M6, 12 cores, 32 GB | Pixel 9a, Android 17 (`CP4A.261205.008.B2`), 8 cores, 7.5 GB RAM, on AC |
| Valhalla | 3.9.3 (pyvalhalla 3.9.3 wheel; Homebrew has no `valhalla` formula) | 3.9.3, cross-compiled with NDK 28.2.13676358 (this spike) |
| `valhalla_build_admins` (stand-in boundaries) | 0.18 s, 0.58 GB peak RSS | 0.94 s, 0.54 GB peak RSS |
| `valhalla_build_tiles` | **8.5 s**, 1.87 GB peak RSS | **91 s**, 1.65 GB peak RSS (`toybox time -v`), VmHWM sampled 1.61 GB |
| Peak temporary disk (tile folder while building) | 666 MB | 655 MB |
| Route files: tile folder / `routes.tar` | 186 MB / 194.6 MB (20 tiles) | 186 MB / 194.6 MB |
| Lowest free memory (MemAvailable) during the build | – | 870 MB (about 1.5 GB at the start) |
| Battery / heat | – | 91 % → 92 % (charging), battery 32.6 → 34.2 °C |
| Predicted speeds (`valhalla_add_predicted_traffic`, synthetic profile on all 1,002,238 drivable edges) | – | 176 s, 0.26 GB peak RSS, 100 % coverage |

The Android killer was not triggered, and nothing else on the phone was disturbed. A first phone run, before the admin fix below, took 89 s and 1.56 GB.

Where the phone's 91 s goes, from Valhalla's own timings:

| Step | Time |
|---|---|
| Parse ways | 15 s |
| Parse nodes | 6 s |
| Build local tiles | 12 s |
| Enhance | 27 s |
| Hierarchy | 5 s |
| Restrictions | 11 s |
| Validate | 7 s |
| Everything else | about 8 s |

Input: BBBike `Melbourne.osm.pbf`, 90,962,504 bytes, OSM data of 2026-12-12. Its box is 143.93,-38.34 to 147.16,-36.01, so it reaches well beyond Melbourne, to Geelong, Ballarat, Frankston and the Latrobe Valley edge.

## Routes: phone vs Mac

All requests use the app's own request shape (`ValhallaJson.request`: `auto`, `date_time` type 1, every stop a `break`, km, `en-GB`, `directions_type=maneuvers`). The departure is Monday 2026-12-21, 11:00 unless stated.

| # | Route | Mac | Phone | |
|---|---|---|---|---|
| 1 | Across the CBD: Southern Cross → Parliament | 3.676 km, 5.4 min | same | MATCH |
| 2 | Fitzroy → St Kilda | 9.666 km, 10.3 min | same | MATCH |
| 3 | Flinders St Station → Queen Victoria Market | 2.605 km, 4.1 min | same | MATCH |
| 4 | Freeway: Melbourne Airport → Frankston (M1, Warrigal Rd) | 58.645 km, 50.9 min | same | MATCH |
| 5 | Footscray → Box Hill (Wurundjeri Way, M1, CityLink) | 26.719 km, 25.5 min | same | MATCH |
| 6 | Flinders St Station → QVM, Monday 08:00 | 2.605 km, 4.1 min | same | MATCH |
| 7 | Flinders St Station → QVM, Monday 22:00 | 2.605 km, 4.1 min | same | MATCH |
| 8 | Flinders St at Queen St → West Melbourne, Monday 08:00 | 1.845 km, 3.0 min | same | MATCH |
| 9 | Flinders St at Queen St → West Melbourne, Monday 22:00 | 1.846 km, 2.8 min | same | MATCH |

"MATCH" means the encoded route shapes (polyline6) are byte-identical, not just close.

**Driving side:** `trace_attributes` on Collins St returns admins `AU / Australia, VIC / Victoria` and `drive_on_right: false` on both builds.

**Tile bytes are not a usable comparison.** Two Mac builds of the same input differ in 20 tile files, because of the threaded build order, yet give identical routes. So "matches the Mac" is judged by routes, as ADR 0005 says, not by checksums. A manifest can't use a checksum of the tiles to say "same build".

## Flinders Street, day and night

**What OSM has.** I checked the extract's CBD area (144.945,-37.825 to 144.980,-37.805):

- 142 turn restrictions in total.
- 7 carry `restriction:conditional`. Only 3 of those are time-based:
  - **Flinders St → Kings Way, no right turn, Mo–Fr 06:00–10:00 and 15:00–19:00** (relation 7939316, at the west end by the Kings Way ramps).
  - Russell St → Collins St, no right turn, Mo–Fr 16:00–18:30 (relation 8113121).
  - Power St → Kavanagh St (Southbank), no right turn, Mo–Fr 07:00–09:30 and 16:00–18:30 (relation 1651347).
- The other four are height limits for tall vehicles, such as Flinders St → Spencer St and Flinders St → William St.
- The other turn bans off Flinders St have **no time condition**: no right turn into Swanston St, Spencer St or William St, and others. Valhalla applies those all day.

There is **no "7am–7pm" ban off Flinders St in OSM**. Where Flinders St has a timed ban, it's the Kings Way one, with different hours.

**What Valhalla does with them.** It honours conditional **turn** restrictions offline, on both builds. This answers the open question in ADR 0007 ("whether conditional turn restrictions are honoured isn't confirmed").

- **Flinders St at Queen St → West Melbourne (routes 8 and 9):**
  - At **08:00** the right turn onto Kings Way is banned. The route goes Flinders St → William St → Collins St → Spencer St (8 manoeuvres, 3.0 min).
  - At **22:00** it turns right onto Kings Way (6 manoeuvres, 2.8 min).
  - The phone and the Mac agree exactly.
- **Flinders St Station → QVM (routes 6 and 7)** is the **same at 08:00 and 22:00**. From the station the best route runs east and north via Russell St and never reaches the timed turn.
  - The first-build amendment saw FOSSGIS change this trip with time ("8 am via Queen St, untimed via Kings Way"). That fits the Kings Way ban, from a start point that heads west. A request with no `date_time` ignores timed bans, which is why the app always sends one.

**Predicted speeds also work offline.** After the speed-profile step (a synthetic weekday peak at half speed on every road), Fitzroy → St Kilda took:

- Monday 08:00: 21.7 min, on an 8.68 km route.
- Monday 22:00: 11.3 min, on a 9.0 km route.

So the time-of-week slots are read and change both the time and the route.

## How it was done

**Valhalla for Android.** I evaluated two ways to get the tools:

- **valhalla-mobile (Rallista) has no tile builder.** It builds only the routing library (`ENABLE_DATA_TOOLS OFF`). It's still useful twice over: its vcpkg + NDK setup and arm64 triplet are the base used here, and its AAR is the routing side (see "App integration").
- **Cross-compiling Valhalla 3.9.3 with its data tools worked**, using vcpkg, pinned to Valhalla's own baseline `66c0373`, and the NDK. Everything is static except the NDK's `libc++_shared.so`. The build is `android-build/build-android.sh`, with the vcpkg manifest `android-build/vcpkg.json` (Valhalla's dependency list, minus gdal, curl, nanobind and spatialite-tools). From scratch it takes about 15 minutes on the M6, most of it vcpkg building about 190 packages. About 1 hour of the 2-hour limit went on fighting the build.

Four problems came up, and the build script fixes each one:

1. **LuaJIT:** vcpkg's port doesn't set `TARGET_SYS` for Android. The Mac-hosted `buildvm` then writes Mach-O assembly and the NDK rejects it. Fixed with an overlay port that sets `TARGET_SYS=Linux` for Android.
2. **`graphtilebuilder.cc`:** `streampos - int64_t` is ambiguous with NDK libc++. Fixed with one `static_cast`.
3. **Admins:** `valhalla_build_admins` crashed (null statement) because `ST_MakeValid` needs SpatiaLite's RTTOPO feature, and `librttopo` doesn't cross-compile under vcpkg for Android (its configure loses the NDK target). Fixed by using `CastToMulti(GEOSMakeValid(...))` in that one SQL statement. Spatialite's GEOS-based `GEOSMakeValid` does the same job. It gives a 7,024,640-byte `admins.sqlite`, the same size as the Mac's.
4. Valhalla's CMake insists on finding the `spatialite` command-line tools, which are only used to make `tz.sqlite`. That check is skipped when cross-compiling.

On Android, Valhalla logs to **logcat** (tag `valhalla`), not to stdout. `build-on-phone.sh` saves the log from there.

Stripped arm64 sizes:

| Tool | Size |
|---|---|
| `valhalla_build_tiles` | 41.5 MB |
| `valhalla_build_admins` | 36.3 MB |
| `valhalla_add_predicted_traffic` | 41.6 MB |
| `valhalla_service` | 9.3 MB |
| `valhalla_ways_to_edges` | 2.2 MB |
| `libc++_shared.so` | 9.2 MB |

Each data tool carries its own copy of GEOS, PROJ, SpatiaLite, SQLite, LuaJIT, protobuf and libvalhalla.

**Admin areas: a stand-in, and why.** BBBike cuts its cities by a box, so the Australia and Victoria boundary relations arrive with ways missing. `valhalla_build_admins` then skips both ("degenerate") and inserts **0 admin areas**, and the tiles fall back to driving on the right. `make-admin-stub.py` writes a box-shaped Australia (admin level 2) and Victoria (level 4) over the extract. This is the "small bundled table" ADR 0005 allows. Routes 1–9 came out the same with and without it, but the side of the road feeds turn costs and instructions, so it must be right.

**Time zones.** `tz.sqlite` (123 MB, the whole world, from timezone-boundary-builder 2026f) was built on the Mac with Valhalla's `valhalla_build_timezones` and pushed to the phone. Building it on the phone would need the `spatialite` command-line tools, which aren't needed for anything else.

**On the phone.** Everything ran as user 0 under `/data/local/tmp/calm-maps-spike/` and was then deleted. No settings were changed and nothing was installed; `app.calm.maps` was left as it was. The phone has only about 3.9 GB free; the build and the speed-profile test together peaked at about 1.1 GB.

## App integration

**`RouteProvider` on the phone is a small change.** valhalla-mobile's `Valhalla(configPath).routeRaw(json)` takes the request JSON and returns Valhalla's native answer. That's exactly what `ValhallaJson.request` builds and `ValhallaJson.routes` reads. `app-integration/ValhallaOfflineRouteProvider.kt` reuses `ValhallaOnlineRouteProvider` with its `post` swapped for `routeRaw` and the rate limiter switched off, so route choices, the variant requests and `date_time` behave identically. It isn't compiled into the app. It was written against valhalla-mobile 0.6.6's API, but not built or run.

**APK size, measured.** I built the app's debug APK twice in a scratch copy: without valhalla-mobile 0.6.6 it's 87.6 MB, with it 121.2 MB.

- That's **+33.6 MB for all four ABIs**, including Moshi and the model classes.
- `libvalhalla-wrapper.so` alone is **7.6 MB for arm64**; the other three ABIs take 6.1–8.4 MB each.
- On a Pixel-only build (arm64 `abiFilters`, or App Bundle splits), routing costs about 8 MB.
- The tile builder costs more. A single library with routing plus building would be about 40 MB for arm64, judging by the `valhalla_build_tiles` binary, which links all of libvalhalla. PROJ and SpatiaLite are most of the extra, and may be trimmable.

**Version mismatch to settle.** valhalla-mobile 0.6.6 is pinned to **Valhalla 3.9.2**, but these tools are 3.9.3. ADR 0005 says route files from another Valhalla version are rebuilt, never loaded. So the builder and the router must come from **one Valhalla commit**. There are two ways:

- (a) Build the data tools from valhalla-mobile's own submodule commit.
- (b) Build one Calm Maps native library from a pinned Valhalla with vcpkg + NDK. It would expose build-admins, build-tiles, add-speeds and route, and could drop valhalla-mobile.

I'd do (b): one version, one library, no second copy of libvalhalla.

**Running the builder from the app.** An app can't run executables from its own data folder (W^X, targetSdk ≥ 29). The builder has to be either:

- called through JNI, preferably in a separate process (`android:process=":builder"`), so a crash or a memory kill doesn't take the app down; or
- packaged as `lib*.so` in `jniLibs` and run from `nativeLibraryDir`.

## What this didn't prove (next checks)

- **Inside the app.** This ran from `adb shell`, which Android treats more kindly than an app. An app's foreground worker may be killed for memory at about 1.6 GB peak RSS, with 0.9–1.5 GB free on this phone. Two config settings should bring the peak down: `mjolnir.max_cache_size`, which is 1 GB by default, and `mjolnir.concurrency`. Test both inside the app's WorkManager job, while charging. I didn't check whether LuaJIT's JIT is allowed in an app process; LuaJIT can be built with the JIT off if not.
- **Speed profiles for real.** The CSV route works: 176 s, 1 M edges, 560 MB of CSV text. But it's clumsy, and `way_edges.txt` has no road class, which ADR 0007 4a needs. A small native step that writes the profiles straight into the tiles by road class would be simpler and faster.
- **Admins and time zones in a real download.**
  - Bundle simplified country and state polygons (Natural Earth admin-0/1, public domain), or cut them per route area. Geofabrik extracts, which ADR 0005 uses when an area doesn't fit a BBBike city, may keep the real boundaries; check that when one is first used.
  - Instead of the 123 MB world `tz.sqlite`, bundle a cut-down one per route area. I didn't test whether timed restrictions still apply without a tz database.
- **Chongqing**, the second size test ADR 0005 asks for.

## Recommended next step

Keep the on-phone build (ADR 0005 decision 6). **The GitHub Actions fallback isn't needed** (Q11 can close as "not needed").

Next is the in-app spike:

1. Build one Valhalla native library for arm64 from a pinned commit (b above).
2. Run build-admins and build-tiles in a `:builder` process from the city-download WorkManager chain, and route through the `ValhallaOfflineRouteProvider` shape.
3. Measure memory and memory kills with `max_cache_size` at 256 MB and concurrency at 4.
4. Then do Chongqing.

## Reproduce

All paths are relative to `Calm Maps/spikes/melbourne-routing/`; `<work>` is a scratch folder.

```sh
mkdir -p <work>/data && curl -L -o <work>/data/Melbourne.osm.pbf https://download.bbbike.org/osm/bbbike/Melbourne/Melbourne.osm.pbf
brew install cmake ninja pkgconf autoconf autoconf-archive automake libtool spatialite-tools osmium-tool
android-build/build-android.sh <work>   # Valhalla 3.9.3 + data tools for arm64 -> <work>/out/android-arm64
mac-reference.sh <work>                 # tz.sqlite, stub admins, Mac tiles, routes -> <work>/mac
phone-run.sh <work>                     # push, build on the phone, run routes, pull, compare (prints all numbers)
phone-traffic-test.sh <work>            # optional: time the predicted-speed step
phone-run.sh <work> cleanup             # delete /data/local/tmp/calm-maps-spike
```

| File | What it does |
|---|---|
| `android-build/build-android.sh`, `vcpkg.json`, `triplets/arm64-android.cmake` | The Android build and its fixes |
| `mac-reference.sh` | The Mac reference build and routes |
| `phone-run.sh`, `phone/build-on-phone.sh` | The phone run (`ANDROID_SERIAL` overrides the Pixel's serial) |
| `make-admin-stub.py` | The stand-in admin boundaries |
| `make-traffic-csv.py`, `phone-traffic-test.sh` | The predicted-speed timing |
| `compare-routes.py` | The phone/Mac comparison and the day/night pairs |
| `requests/*.json`, `checks/driving-side.json` | The 9 route requests and the driving-side check |
| `app-integration/ValhallaOfflineRouteProvider.kt` | The spike-only offline `RouteProvider` |

No binaries, PBFs or tiles are in git.
