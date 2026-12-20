# ADR 0005: Calm Maps city downloads are built on the phone, as one folder per city with a manifest

Status: accepted, 2026-12-19
Context: Calm Maps (spec `Calm Maps/spec.md` "Offline cities and caching", "Where search runs", "Directions", Decisions chat 1–2, Open questions Q11–Q12 and "Still to confirm"; ADR 0003 decisions 3 and 6; ADR 0004 decision 7)

## Context

A **city download** (GLOSSARY) keeps a city or region on the phone so the map, search and directions work with no signal: Melbourne, Sydney, Chongqing, Dallas, Tennessee (Q2). It holds three parts: the **map** (Protomaps tiles), the **search index** (addresses and places) and the **route files** (Valhalla tiles). ADR 0003 settled that the phone builds them itself: no Tower, no Calm server, nothing paid.

This ADR decides how a download is made and stored:

- what goes in it and how it is laid out on disk;
- when and how the phone builds it, given that it is long, heavy work on a phone that is also the user's phone;
- where each part's raw data comes from, and how downloads are kept up to date;
- what happens where two downloads overlap or touch, including routes that cross from one to the other;
- how the home state's addresses are kept on the phone outside any city;
- how route files get made, which is the part nobody has shown working on a phone;
- China, and what the storage screen needs.

Facts this rests on (checked 2026-12-19, see Sources):

- **PMTiles** archives can be cut straight from a remote file: `pmtiles extract` takes a local or remote source, an area (`--bbox`, or `--region` with a GeoJSON polygon) and `--maxzoom`, and the docs call a 0-to-maxzoom extract "always an efficient operation". The source must be clustered, which Protomaps' builds are. Protomaps publishes a daily world build (`build.protomaps.com/YYYYMMDD.pmtiles`, listed at maps.protomaps.com/builds). How long old builds stay up isn't documented.
- **BBBike** has about 238 ready-cut cities and regions (Melbourne included), all re-cut together (every entry dated 2026-12-13 when checked); each is described as 2–50 MB. Custom areas go through extract.bbbike.org, a queued service meant for people, not apps.
- **Geofabrik** has Australia as one 938 MB file, updated daily, with no state files on its Australia page.
- **valhalla-mobile** routes on Android "entirely against the tiles on the device", from a "pre-parsed valhalla tileset". It only routes; it does not build tiles. It is built with the NDK.
- **Valhalla's tile builder** (mjolnir, `valhalla_build_tiles`, built when `ENABLE_DATA_TOOLS` is on) officially builds on Linux, macOS and Windows. Android and cross-compiling aren't mentioned anywhere, and nobody has published memory figures. A Docker setup uses 6 GB of RAM "which only covers the build", and needs several times the extract's size in free disk.
- **G-NAF** comes as one zip of pipe-separated (PSV) files for all states (in GDA94 or GDA2020), released quarterly in February, May, August and November. There are no per-state downloads.
- **Overture** places are GeoParquet in dated monthly releases (e.g. `2026-12-16.0`), with a `bbox` column so a reader can fetch only one area.
- **BRouter** stores routing data as 5° × 5° `rd5` segments, published weekly. Its focus is bicycles; its car profiles are tuned by hand and have been reported routing cars down bike lanes.

## Options considered

| Option | Why not / why |
| --- | --- |
| Tower as map factory (Tower cuts the map, builds the index and route files, the phone downloads them) | Rejected by the user (ADR 0003): Tower may be off or out of reach, and it puts a server in the middle of an app that needs none. |
| CoMaps / Organic Maps map files (`.mwm`), downloaded ready-made | Rejected: the format belongs to their engine. Their map, search and routing come as one package, so we'd be tied to their renderer and their search, which is the search that fails today. MapLibre and Ferrostar (ADR 0004) can't read it. |
| BRouter segments for offline routes (free, ready-made, weekly) | Rejected for driving: BRouter is built for bikes and its car routing is weak (reported bike-lane routes for cars). It has no turn lanes and returns different instructions from online Valhalla, so offline and online turn cards would differ. Its 5° squares are also big for one city (Melbourne sits in one square that covers most of Victoria). |
| Ready-made Valhalla tiles from someone else | Rejected: nobody publishes free ready-made Valhalla route files. |
| **Phone builds everything itself: map cut from Protomaps by range requests, search index and Valhalla route files built from raw OpenStreetMap and address data** | **Chosen.** Nothing at home, nothing paid, one routing engine online and offline. Route files are the risk (decision 6). |
| Free scheduled cloud build of route files only (GitHub Actions), downloaded by the phone | **Fallback, not decided.** Used only if the on-phone build fails the Melbourne experiment (decision 6). |
| One big download per country or state | Rejected as the unit: Q2 asks for cities, and Victoria or Texas is far bigger than a trip needs. A region can still be drawn by hand. |

## Decision

1. **A city download is one folder with four things in it.** In the app's internal storage, excluded from Android backup (`noBackupFilesDir`, so a few GB never goes to Google Drive):

   ```
   cities/<city-id>/
     manifest.json   what this download is
     map.pmtiles     the map: Protomaps tiles cut to the area, zoom 0–15
     search.sqlite   the search index
   route-areas/<route-area-id>/
     routes.tar      route files: Valhalla tiles in one tar (Valhalla's tile_extract)
   addresses/<state>/
     gnaf.sqlite     the home state's G-NAF addresses (decision 5)
   ```

   Route files live in a **route area** shared by downloads that touch or overlap (decision 4); a download on its own has a route area of one.

   **The manifest** (JSON, with a `schema` number so later versions can read old ones) holds:
   - `id`, `name` ("Melbourne"), `kind` (`listed` from the city list, or `drawn`);
   - `area`: the GeoJSON polygon, plus its bounding box;
   - `version` (counts up on each update), `builtAt`;
   - `sources`: for each source, its date or release: Protomaps build (`20261218`), OSM extract timestamp and where it came from (BBBike or Geofabrik), G-NAF release (`2026-11`) and state, Overture release (`2026-12-16.0`);
   - `sizes`: bytes for map, search index and route files, and the peak temporary space the build used;
   - `routeArea`: which route area its routes are in;
   - `builder`: app version and the Valhalla version the route files were built with (tiles from another Valhalla version are rebuilt, never loaded).

   **Search index:** SQLite with FTS4 full-text tables, opened read-only with Android's built-in SQLite. Every index file, the home state's `gnaf.sqlite` included, has the same tables, so one query path serves them all (ADR 0004 decision 7). It holds streets, addresses and places, each with its source and source id (OSM id, G-NAF PID, Overture id) for removing duplicates, plus a grid-cell index for nearest-first. The table layout and ranking belong to ADR 0006 (decision 8); this ADR only says the file is per download and built on the phone.

2. **Built on Wi-Fi while charging, as a resumable background job.** A build is a WorkManager chain with constraints **unmetered network**, **charging** and **storage not low**. While it runs it is a foreground worker with a progress notification ("Melbourne: building routes, 3 of 5"). The download screen shows the same progress. Steps:
   1. **Map:** cut `map.pmtiles` from the newest Protomaps daily build, area polygon, maxzoom 15. We use go-pmtiles' own extract code (the reference implementation) bound to Kotlin, so results match the `pmtiles extract` CLI. Only the needed tiles are fetched, by HTTP range requests.
   2. **Raw OSM:** download the area's extract (decision 3), resuming with HTTP `Range` if interrupted.
   3. **Places and addresses:** Overture places for the bounding box; in Australia, the state's G-NAF if the area isn't in the home state (decision 5).
   4. **Search index:** build `search.sqlite` from steps 2–3. The same step keeps the area's OpenStreetMap speed cameras (`highway=speed_camera`), which ADR 0008 uses as its backup camera source.
   5. **Route files:** build the route area's `routes.tar` (decisions 4 and 6), then write the built-in time-of-week speed profiles into the tiles' predicted-speed slots (ADR 0007 decision 4).
   6. **Check and swap:** open each part, run a test search and a test route, write the manifest, then move the new folder into place in one rename. An update builds next to the old version, which keeps working until the swap.

   Every step writes its output and a done marker into `cities/<city-id>.building/`. A chain that stops (Wi-Fi lost, unplugged, phone restarted, app killed) starts again at the first unfinished step. Downloads resume mid-file; a build step that was cut off restarts from its start. Raw downloads are deleted once the download is swapped in. Android 15+ limits `dataSync` foreground work to 6 hours a day, which is another reason each step must be able to stop and pick up again.

3. **Sources per part, and monthly updates.**

   | Part | Source | Their schedule |
   | --- | --- | --- |
   | Map | [Protomaps daily build](https://maps.protomaps.com/builds), cut by range requests | daily |
   | Raw OSM | A [BBBike](https://download.bbbike.org/osm/bbbike/) city when the area fits inside one; otherwise the smallest [Geofabrik](https://download.geofabrik.de/) extract that contains it, streamed and cut to the area polygon on the phone, so the large file is never stored whole | weekly (BBBike), daily (Geofabrik) |
   | Addresses | Australia: [G-NAF](https://data.gov.au/data/dataset/geocoded-national-address-file-g-naf), GDA2020 (close enough to the map's WGS 84 for finding a house). Elsewhere: OSM `addr:*` plus Overture addresses where they exist (early-stage) | quarterly (G-NAF) |
   | Places | OSM, plus [Overture places](https://docs.overturemaps.org/getting-data/) read for the bounding box | monthly |
   | Route files | The same raw OSM, built into Valhalla tiles, plus the app's built-in time-of-week speed profiles (ADR 0007 decision 4) | with the raw OSM |

   A periodic WorkManager job checks each download **once a month** and rebuilds it whole as a new version (no partial patches: simpler, and every source moves at least monthly except G-NAF). G-NAF is only re-read when a new quarterly release is out. Updates use the same constraints as a first build. The user can also update or delete a download by hand. Foursquare Open Source Places is left for later, as another source for the same index step.

4. **Overlapping and adjoining downloads.**
   - **Map:** each download keeps its own `map.pmtiles`. The app serves map tiles to MapLibre through one local tile source that looks up each tile in the downloads covering it, newest first. Each map is cut on whole-tile boundaries, so a tile from either archive is complete; there are no seams or doubled labels.
   - **Search:** search queries every download's index plus the home state's addresses, and removes duplicates by source id.
   - **Routes:** Valhalla tiles from two separate builds can't be mixed. A road crossing a tile edge points at a node in the next tile by number, and the numbering depends on the input data, so two builds' versions of the same tile disagree. So downloads whose areas **touch or overlap** form one **route area**, and its route files are built once, from all of their raw OSM combined (merged, duplicates dropped). Adding Geelong next to Melbourne rebuilds the Melbourne–Geelong route area; deleting one rebuilds the rest. Downloads that don't touch (Melbourne and Sydney) are separate route areas, and a trip between them is routed online (ADR 0007 decision 1).
   - A new area entirely inside an existing download is not built twice; the app says it's already covered.

5. **The home state's G-NAF addresses are always on the phone.** They are kept separately from city downloads, in `addresses/<state>/gnaf.sqlite`, and built on first run (Wi-Fi and charging) from the national G-NAF zip, keeping only that state. If the data.gov.au host allows range requests, only that state's files are read out of the zip. Otherwise the whole zip is downloaded once a quarter, read and deleted. This index can't be deleted from the storage screen, only replaced by changing the home state. City downloads inside the home state don't copy its addresses; downloads in other Australian states include that state's G-NAF addresses inside their area. **The home state is Victoria (assumed from the user's examples; confirm)** (spec Addendum, Q12), so `addresses/VIC/gnaf.sqlite` is the always-on-phone address set. G-NAF's licence limits must be confirmed before it is built (spec "Still to confirm").

6. **Route files: build on the phone, after one experiment. This is the main technical risk in Calm Maps.**
   - **Experiment first:** cross-compile Valhalla with its data tools (mjolnir) for Android arm64 with the NDK, beside the routing that valhalla-mobile already builds. Then build Melbourne's route files on the Pixel from the BBBike Melbourne extract. The build includes the step that writes the time-of-week speed profiles into the tiles (ADR 0007 decision 4, Valhalla's `valhalla_add_predicted_traffic`), so that is timed and checked too. Record wall time, peak memory, peak temporary disk, `routes.tar` size and battery and heat. Then check the result: routes from the phone-built tiles must match routes from the same tiles built on the Mac. Also check that the build knows Australia drives on the left. Valhalla reads that from its admin database (`valhalla_build_admins`), which needs SpatiaLite, so that has to build for Android too or be replaced by a small bundled table.
   - **Pass:** Melbourne finishes in about an hour or less, while charging, without Android killing the app for memory, and its routes match the Mac's. Chongqing is built second, for a non-Australian size.
   - **Fallback (still open, Q11):** a free GitHub Actions workflow in a public repo builds route files on a schedule (monthly) for a list of areas, and publishes them as release assets for the phone to download. It costs nothing and runs nothing at home (ADR 0003 decision 6). Only route files would move; map and search stay on the phone. The speed-profile step would then run in that workflow too, and learning speeds from the user's own drives (ADR 0007 decision 4b) would need that step to run on the phone over downloaded tiles. Open points if it's needed: how a new city gets onto the list (a commit, or a token on the phone), whether to build fixed regions (states) instead of cities, which would also make route areas simpler, and the 2 GB limit per release file.
   - Nothing that depends on offline routes is built before the experiment's result. Until then, directions use online Valhalla (FOSSGIS) everywhere.

7. **China.**
   - **Download before you go.** Many foreign services are blocked there, so the app expects to be fully offline in China. When a trip or a saved place is in mainland China and no download covers it, the app says so while it still has a good connection. The sources (Protomaps, BBBike or Geofabrik, Overture) may themselves be slow or blocked from inside China.
   - **Coordinates.** Everything Calm Maps stores is WGS 84, as OpenStreetMap and Protomaps are. Chinese apps and links use GCJ-02 (and Baidu's BD-09), which are deliberately shifted by hundreds of metres. A coordinate from a Chinese source is **never imported without converting it to WGS 84 first**. The conversion lives in `:core` with tests, and applies only inside China's borders.
   - Expect thin data: few house numbers, so address search in China leans on OSM names and Overture places.

8. **What the storage screen needs.** Pixels have no memory card, so everything is in internal storage and the screen must make space visible:
   - for each download: size of the map, search index and route files, total, last updated and source dates (from the manifest), and its route area;
   - the home state's addresses as a separate line that can't be deleted;
   - the phone's free space;
   - **before** a build: an estimate of the final size and the temporary space needed. The map size is known exactly before downloading (from the PMTiles directories), raw OSM from its download size, and search and routes from ratios measured on Melbourne and Chongqing. A build won't start if free space is below the temporary space plus a margin.
   - update and delete per download; deleting one that shares a route area says the others will be rebuilt.

## Consequences

- Everything works with no server and no account, and a download's sources are written in its manifest, so an odd result can be traced to a release.
- **The whole offline-routes promise rests on one unproven build.** If mjolnir won't build or run on Android, offline directions wait for the GitHub Actions fallback, a separate piece of infrastructure in a public repo. If that is also rejected, offline routing waits altogether. Map and offline search don't depend on it.
- Route areas make neighbouring downloads join up, but each change to a group rebuilds the group's routes, and a group can grow large (all of Victoria plus Melbourne is one Victoria-sized build).
- Monthly whole rebuilds use more data and charging time than patches would, but they keep one simple path that's easy to test.
- Builds need temporary space well beyond the final size (raw OSM plus mjolnir's working files). On a phone without a card, that limits how big a drawn region can be. The estimates only become real after Melbourne and Chongqing.
- Many small rules can be tested in `:core` without a phone, test-first: manifest reading and schema versions, grouping downloads into route areas, the size and free-space checks, the step-resume rules, the monthly and quarterly update decisions, and GCJ-02/BD-09 to WGS 84 conversion.
- New native code: go-pmtiles bound to Kotlin, Valhalla's data tools built with the NDK, and a GeoParquet reader for Overture on Android (still to choose). Each adds to the app's size and build setup.
- Still to confirm: G-NAF licence limits and whether its host allows range requests; the home state (Victoria, assumed from the user's examples; confirm); how long Protomaps keeps daily builds (the job always takes the newest, so this matters only for a stalled build); real download sizes.

## Sources

- [Protomaps getting started](https://docs.protomaps.com/guide/getting-started), [PMTiles CLI](https://docs.protomaps.com/pmtiles/cli)
- [BBBike city extracts](https://download.bbbike.org/osm/bbbike/), [Geofabrik Australia and Oceania](https://download.geofabrik.de/australia-oceania.html)
- [valhalla-mobile](https://github.com/Rallista/valhalla-mobile), [Valhalla building](https://valhalla.github.io/valhalla/start/building/), [docker-valhalla specs discussion](https://www.github.com/gis-ops/docker-valhalla/discussions/90), [community-scripts Valhalla](https://community-scripts.org/scripts/valhalla?from=home)
- [G-NAF on data.gov.au](https://www.data.gov.au/data/dataset/geocoded-national-address-file-g-naf), [Geoscape G-NAF](https://geoscape.com.au/?p=4593)
- [Overture getting data](https://docs.overturemaps.org/getting-data/), [Overture addresses](https://docs.overturemaps.org/guides/addresses/)
- [BRouter](https://github.com/abrensch/brouter), [c:geo issue on BRouter car routes](https://www.github.com/cgeo/cgeo/issues/15620)

## Amendment 2026-12-19: the Melbourne experiment passed

See `Calm Maps/spikes/melbourne-routing.md`.

**The result:**
- Valhalla 3.9.3, cross-compiled with the NDK, built Melbourne's route files on a Pixel 9a in 91 s, with 1.65 GB peak memory and 655 MB of temporary disk. The output, `routes.tar`, is 194.6 MB.
- All 9 test routes matched a Mac build of the same files.
- The time-of-week speeds step took 176 s.
- Timed turn bans are honoured offline. For example, the right turn from Flinders St into Kings Way is banned on weekdays 06:00–10:00 and 15:00–19:00.

**What changes:**
- Route files are built on the phone. The GitHub Actions fallback is not needed, so Q11 is closed.
- The map part is extracted in pure Kotlin (`:core` `offline/`), not with go-pmtiles.
- The map file name is versioned (`map.v<N>.pmtiles`), because MapLibre caches PMTiles directories by URL.
- The builder and the router must come from one pinned Valhalla version.
- The route build runs in a separate process, and needs charging and Wi-Fi.

## Amendment 2026-12-19 (2): Android's 10-minute job limit

**What went wrong.** On the Pixel 9a (GrapheneOS, Android 16), long downloads never finished. A city download (Adelaide: map, search index, then South Australia's G-NAF addresses) and the home state's addresses (Victoria's G-NAF, about 475 MB built) ran as WorkManager workers that called `setForeground`. The foreground service started, but after 10 minutes JobScheduler stopped both jobs (`Client timed out while executing`). A job that started in the background (its Wi-Fi constraint met later) couldn't start a foreground service at all (`Background started FGS: Disallowed`). And a stopped G-NAF build started again from nothing: its staging file was deleted at the start of each run.

**Why.** Android 16 holds every JobScheduler job to its runtime quota, including jobs running alongside a foreground service, and that includes WorkManager's. Android's own guidance is that a foreground-service worker longer than 10 minutes "will be rescheduled by the system", and that a long transfer the user starts should be a user-initiated data transfer job instead.

**Decision.**

1. **What the user starts with a tap is a user-initiated data transfer (UIDT) job.** That covers a city download, Get addresses, Update and Try again. `DownloadJobService` is our own `JobService`, because WorkManager has no support for UIDT jobs. `DownloadJobs` schedules it with `setUserInitiated(true)`, and `DownloadPlans` holds the rules (tested):
   - **Network:** Wi-Fi, or any network if the user allows mobile data. A network constraint is required.
   - **Other constraints:** storage not low; charging not needed. Both are allowed on UIDT jobs.
   - **Persisted:** yes.
   - **Estimated bytes:** 250 MB for G-NAF at scheduling. For the map, the job reports its size once it's planned (`updateEstimatedNetworkBytes`).
   - **Notification:** posted with `setNotification` as the job starts, and updated as it goes.
   - **Limits:** no 10-minute limit and no standby quota. AOSP guarantees 6 hours and allows up to 12. A UIDT job must be scheduled while the app is visible, but it can start later in the background once its constraints are met.
   - **Permissions:** `RUN_USER_INITIATED_JOBS`, plus `RECEIVE_BOOT_COMPLETED` for persisted jobs.
   - **Namespace:** the jobs live in their own JobScheduler namespace, apart from WorkManager's ids.

   If Android refuses a UIDT job because the app isn't on screen, the same job is scheduled as a plain job. Android stops that after about 10 minutes, and it then carries on from its checkpoints.

2. **Reconcile on start and on the downloads screen** (`JobReconcile`, tested).
   - A download that says it's waiting or running but has no job is scheduled again. This covers updates from the WorkManager version, whose old work is cancelled.
   - If the app's last exit was the user's doing (Task Manager's Stop or Force stop), the download shows "Stopped before it finished" with Try again instead. Both of those drop the app's jobs without telling it.
   - A plain job becomes a UIDT job once the downloads screen is open.

3. **Automatic work stays with WorkManager and fits each run under the limit.** Route files wait for Wi-Fi and charging, so they can't be user-initiated: Android says UIDT is "NOT" for automatic features. Each run plans its steps from the Melbourne timings, scaled by extract size and doubled for a phone that's warm and in the background:
   - parse 26 s, graph 15 s, enhance 26 s, hierarchy 7 s, shortcuts to validate 22 s, cleanup and speeds 1 s each, pack about 5 s;
   - the run takes only the steps that fit in 9 minutes (`RouteBuildPlan.nativeStepsForRun`, tested), then queues the next run with `APPEND_OR_REPLACE`;
   - a run that has done nothing yet always takes one step;
   - Melbourne's whole native build (about 3.3 min with the margin) fits in one run after its download;
   - an area 12 times Melbourne's takes six runs after its download.

   The build process runs only the steps it's given (`RouteBuildSpec.steps`). The monthly updates (decision 3) aren't built yet; they'll use the same pattern.

4. **Every stage resumes.**
   - **Map:** from its last saved request (unchanged).
   - **Raw OSM extract:** resumes with `Range`. It now also sends `If-Range` with the first response's ETag, so a new weekly extract is fetched again rather than glued onto the old one.
   - **G-NAF entries:** each zip entry is saved to disk byte by byte (`RangedZip.save`, resuming with `Range`), then staged from disk.
   - **G-NAF staging:** the staging file and a checkpoint stay between runs. It is keyed by release, state and box, and records which files are staged and the id prefixes seen. A stopped build skips the files already staged and stages a file cut off mid-way again from its start. The staging file now uses a rollback journal (`TRUNCATE`, not `OFF`), so a killed process leaves it as it was at the last commit. Only the joins start over.
   - **Search index build** (OSM to `search.sqlite`, about a minute for a city): restarts, from the extract already on disk.

**Sources** (checked 2026-12-19): [User-initiated data transfer](https://developer.android.com/develop/background-work/background-tasks/uidt), [Data transfer options](https://developer.android.com/develop/background-work/background-tasks/data-transfer-options), [Android 16 behaviour changes: JobScheduler quota](https://developer.android.com/about/versions/16/behavior-changes-all), [`JobInfo.Builder.setUserInitiated`](https://developer.android.com/reference/android/app/job/JobInfo.Builder#setUserInitiated(boolean)), [WorkManager release notes](https://developer.android.com/jetpack/androidx/releases/work) (no UIDT support up to 2.12). AOSP `JobSchedulerService` (main) sets the UIDT runtime guarantee to 6 hours and the cap to 12 hours, with 30 minutes for an app whose UIDT jobs keep timing out. AOSP `JobInfo` checks that a UIDT job has a network constraint, no delay or deadline, no device-idle constraint and isn't periodic.

## Amendment 2026-12-20: driving data with each download

A download or update now has one more step, after the parts and before the swap: it fetches the driving data of every Australian state its area touches. That means each state's camera lists, SA's fixed cameras from OpenStreetMap, and SA's camera usage files. The step runs under the download's own network rule and skips anything fetched within the day. It never fails the download, and a done marker in the building folder keeps a resumed job from fetching it twice. ADR 0008's amendment of the same date has the details. Step 4's OpenStreetMap speed cameras in the search index are still not built. SA's come from their own feed instead.

## Amendment 2026-12-20 (2): Update only when something is newer, and routes on demand

**What went wrong** (end-user review, Bug 7 and Annoyances 12–13). The map part was pinned to one Protomaps build (`20260811`). Update downloaded the whole map again from that same build and recorded the same version: about 100 MB for nothing, then "Updated today". Route files built only on Wi-Fi while charging, and the only way to build them sooner was a debug broadcast. And a row waiting for Wi-Fi had its fix, "Use mobile data", at the foot of the sheet.

**Decision.**

1. **The newest build comes from Protomaps' public build list.** `https://build-metadata.protomaps.dev/builds.json` is free, needs no key and lists every kept build with its `key` (`20261219.pmtiles`) and basemap schema `version` (`4.15.2`). The app takes the newest build with the same schema major as its map styles (4), asked with a 5-second timeout and kept for 10 minutes (the list's own cache time). If the list can't be read, it falls back to the pinned build, which Protomaps keeps. This is decision 2.1 as first written ("the newest Protomaps daily build"). The online map stays on the pinned build, because daily builds are deleted after a week.
2. **A download remembers which build it is cut from.** The build is chosen when the map is planned and saved beside the plan (`map.source`), so a resumed job reads the same build. If that build has gone (404), the job plans again against the newest. The map part's version is the build it was really cut from.
3. **Update checks before it downloads** (`CityUpdate`, `:core`, tested). It compares each part's version with its source's newest:
   - **Map:** a build at least 30 days later (`CityUpdate.MAP_MIN_GAP_DAYS`) means a whole new version, as before (decision 3). Protomaps builds daily, and a few days of edits aren't worth about 100 MB. A city with no recorded build is always updated.
   - **Otherwise nothing is downloaded again for the map.** Only parts whose source is newer are rebuilt: search when BBBike's extract is newer (its `Last-Modified`, with 2 days' slack, because the index records the data's timestamp, not the file's date), addresses when a newer G-NAF release is out, and routes when the extract is newer. Camera lists are always checked.
   - The job reuses the finished map and the parts that didn't change. It links them into the building folder, or copies them if it can't, and swaps in as usual. A part with no known newer source is never rebuilt.
   - The row says "Map is up to date" and what it refreshed. It doesn't say "newest", because a slightly newer build may exist.
   This changes decision 3's "rebuilds it whole" for the case where the map hasn't changed.
4. **"Build routes now".** A city whose routes wait for Wi-Fi and charging gets a button that builds them at once, on any connection, without charging (`DownloadPlans.routesNow`). A note says it uses battery and, off Wi-Fi, mobile data. It is still a WorkManager job split into runs of 9 minutes or less (amendment 2, decision 3), because the build runs in its own process in steps. The rows say "Routes build on Wi-Fi while charging" unless the user chose to build now.
5. **Mobile data for one download.** A row waiting for Wi-Fi has a "Use mobile data for this one" chip. It lets that download use any connection until it finishes. The setting at the foot of the sheet still covers every download.

## Amendment 2026-12-20 (3): the home state is worked out, not assumed

Decision 5 assumed Victoria. The app no longer assumes any state. It works the home state out, in this order:

1. **The user's choice**, if they picked one (Layers → Driving data → "Home state · Change").
2. **Home's saved place**, if it is in Australia. If Home moves to another state, the home state follows.
3. **The last state worked out**, kept on the phone so it doesn't change from one launch to the next. It is only replaced by a better source than the one it came from (a phone location replaces one that came from downloads).
4. **Where the phone is**, from the first fix the app already gets. No new location request; travelling later doesn't change it.
5. **The downloaded cities' states**: the state most of them are in (the oldest download breaks a tie).
6. Otherwise **unknown**. Home's address tip doesn't show, and the Offline maps screen has no addresses row until a state is known.

The rule is `:core` `HomeStateRule`, a pure function with tests. The point-in-state test is the one city downloads already use (`AreaStates`).

The addresses follow it, with one guard: a file already on the phone (or being built) keeps its own state, so changing the home state never deletes or rebuilds addresses by itself. The row shows that state's name with its Delete button; once it is deleted, the row offers the new home state's addresses. A city in the state whose addresses are on the phone still carries no addresses of its own.

**Sizes.** Only Victoria's size is known (475 MB built, 247 MB read, November 2026). For other states the row and the job give no size until one has been built. No figure is guessed.
