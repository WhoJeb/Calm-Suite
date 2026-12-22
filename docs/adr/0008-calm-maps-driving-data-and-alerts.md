# ADR 0008: Calm Maps driving data: the phone fetches published lists itself, and cameras, hazards and later weather share one Alert pipeline

Status: accepted, 2026-12-19
Context: Calm Maps (spec `Calm Maps/spec.md` "Driving: speed limits, cameras and breath tests", "Map views and layers", "Decisions"; terms as in GLOSSARY "Maps")

## Context

While driving, Calm Maps shows the **Speed ring** and warns about things on the road ahead: fixed, red-light and point-to-point cameras, mobile camera sites, road hazards (crash, roadworks, flood, fire, closure) and, later, weather. It also draws them as **Layers**: speed cameras, mobile camera hotspots, road hazards and the user's own RBT markers.

The data is uneven. Each state publishes something different, in a different shape and on a different schedule:

| State | Fixed, red-light, point-to-point | Mobile cameras | Updated | Open licence? |
|---|---|---|---|---|
| [NSW](https://data.nsw.gov.au/data/dataset/d1ee41dd-35ce-4ee6-8615-392a0074a83e) | GPS points, school-zone cameras flagged | Approved sites, by street and suburb | Irregular (last Feb 2025) | Yes (CC BY) |
| [VIC](https://www.vic.gov.au/mobile-road-safety-cameras) | Listed | About 2,000–2,500 approved sites | Monthly | Yes (data.gov.au copy) |
| [QLD](https://www.data.qld.gov.au/dataset/active-mobile-speed-camera-sites) | Listed | About 3,500 active sites, plus trailer sites | Quarterly | Yes (CC BY 4.0) |
| SA | Listed | Selected locations by day, metro and country | Weekly | No, web page only |
| WA | Listed, incl. average-speed zones | Locations for the week | Weekly | No, web page only |
| TAS | Listed | Picked monthly from approved sites | Monthly | No, web page only |
| ACT | All cameras | Where the camera vans actually went | Regularly | Yes |
| NT | Listed | Not published | – | No |

OpenStreetMap also marks about 800 Australian cameras (2022 count). No state publishes breath-test (RBT) locations; police keep them random on purpose.

We need to decide:

- **who fetches the data and how often**, given the decision that Calm Maps has no server of any kind (spec Decisions, chat 1) and never pays for anything (chat 2);
- **how many warning systems there are**: one per kind, or one shared;
- **how a mobile camera list that only names a street and suburb is shown** without pretending to know an exact spot;
- **where the Speed ring's limit comes from**, including school zones;
- **what RBT support means**, and which lines the app never crosses.

The constraints: it must work offline once fetched; a state changing its web page must not break driving; warnings must not need a tap while driving; radar detectors are illegal across Australia (WA banned them in October 2020); and the rules have to be testable without a phone or a car.

## Options considered

| Option | Why not / why |
| --- | --- |
| A server (Tower, or any hosted service) fetches, cleans and serves the lists | Rejected: Tower is vetoed and the app is phone-only. Nothing to keep running, nothing to pay for. |
| **The phone fetches each state's list itself, on that state's schedule, and caches it** | **Chosen.** The lists are small, change weekly at most, and a phone can parse and match them. |
| Crowd reports (Waze-style shared cameras and RBT sightings) | Rejected: needs other users and a server to pass reports between them, and some countries are moving to ban sharing police locations. RBT stays personal (spec Decisions, chat 6). |
| OpenStreetMap cameras only | Rejected as the main source: about 800 cameras in 2022, no mobile sites, and nobody keeps them current. **Used only as a backup**, for cameras no state list covers (and for NT). |
| A separate system per kind (a camera warner, a hazard warner, later a weather warner) | Rejected: three copies of "what's ahead on my road, how far, and should I chime", which drift apart the first time one is fixed. |
| **One Alert pipeline: every kind becomes an Alert with the same fields** | **Chosen.** One matcher, one chip, one chime rule, one set of switches. |
| Mobile sites drawn as a pin at the street's midpoint, or geocoded to one point | Rejected: fake precision. A camera "on Smith St, Richmond" could be anywhere along it. |
| **Mobile sites matched to road sections and drawn as shaded stretches** | **Chosen.** Shows what the list actually says. |
| Detecting enforcement (radar, laser, Bluetooth or radio sniffing, police scanners) | Rejected: radar detectors are illegal across Australia, and the app uses published lists and the user's own notes only. |

## Decision

1. **One Alert pipeline.** Cameras, hazards and later weather all become an **Alert** (GLOSSARY "Alert") with the same fields:
   - **type**: `fixed`, `red-light`, `red-light-speed`, `point-to-point zone`, `mobile approved site`, `mobile scheduled` (on a published list for a given day or week, as in SA and WA), `trailer site`, `phone-detection camera`, the hazard kinds (`crash`, `roadworks`, `flood`, `fire`, `closure`), and `RBT marker`. Weather types are added later without changing the other fields.
   - **shape**: a `point`, a `road section` (a stretch of road from the on-phone map data, e.g. a point-to-point zone or a matched street), or `street in suburb` (a name pair as published). A `street in suburb` is never drawn or alerted on directly; it is first matched to road sections (point 3).
   - **validity**: when it applies. Always for fixed cameras; a day or a week for SA and WA lists; a list's period for VIC, QLD and TAS; a start and expected end for hazards; a few hours for RBT markers. An Alert outside its validity is not drawn and never chimes.
   - **source**: which state reader (or OpenStreetMap, or the user) produced it.
   - **licence**: the licence it was published under, e.g. CC BY 4.0, "© OpenStreetMap contributors", or "no open licence, personal use".
   - **fetchedAt**: when the phone got it, so stale data can be shown as stale.

   Everything after this point (matching to the road, choosing what's ahead, the chip, the chime, the Layers) works on Alerts only and doesn't care where they came from.

2. **Fetched by the phone directly, on each state's own schedule.** No server, no Calm service, no paid API. A background job checks once a day (network required) and fetches only what is due:
   - **SA and WA**: weekly, when the new week's list is out.
   - **VIC**: monthly. **TAS**: monthly.
   - **QLD**: quarterly.
   - **NSW and ACT**: when they change (the job compares the dataset's last-modified date or ETag and downloads only on a change).
   - **NT**: fixed cameras as listed; no mobile data exists.
   - **OpenStreetMap cameras**: come with city downloads (ADR 0005 decision 2, step 4); no separate fetch.
   - **Hazards**: live, polled while online and driving or while the hazard Layer is on (NSW first). Not kept past their validity.

   The last good copy of each state's list is cached on the phone, so cameras and hotspots work offline. A failed fetch or a reader that can't parse a changed page keeps the last good copy and marks that state stale, as Calm Dashboard does with its sources (ADR 0002 point 3); it never clears the state's data or stops the app.

   **Each state reader is small, pure and tested in `:core`**: bytes in (CSV, JSON or the published web page), a list of Alerts out, with the source, licence and `fetchedAt` passed in. Each reader is tested against saved sample files of that state's real data, so a format change shows up as a failing test against a fresh sample rather than as wrong alerts on the road.

3. **Street-name lists become shaded road stretches, never fake points.** A `street in suburb` Alert is matched to road sections using the on-phone search index (street and suburb names, G-NAF localities in Australia) and the downloaded map's roads. The matched sections are drawn lightly shaded ("cameras may operate here"). If the street can't be found, or the name matches more than one road and the suburb doesn't settle it, the Alert stays unmatched: it is not drawn and does not alert, and the count of unmatched sites per state is visible in the attribution screen. Matching is a pure function in `:core` over a road-lookup interface, so it is tested with a small fake road network.

4. **Layers you can switch on and off.** The layers sheet has, each on its own:
   - **Speed cameras**: fixed, red-light, red-light-speed, point-to-point and phone-detection cameras as icons.
   - **Mobile camera hotspots**: shading over road sections, darker where mobile cameras turn up most (GLOSSARY "Mobile camera hotspot"). Built per state from the best data there is: in the **ACT**, real van visits; in **SA and WA**, the history of weekly lists the phone has kept (it saves each week's list, so the shading builds up over time from install); **elsewhere**, site density (how many approved sites fall on each stretch).
   - **Road hazards**: live, online only.
   - **RBT markers**: the user's own, fading.

   Separately, **each alert category can be switched on or off per state** in Settings (e.g. "QLD: mobile camera alerts off"). These are settings stored on the phone, not code, so changing them needs no app update. Layer switches decide what is drawn; per-state switches decide what is drawn and what chimes.

5. **Speed ring** (GLOSSARY "Speed ring"):
   - **The limit** comes from OpenStreetMap `maxspeed` along the route, read from the route's annotations (Ferrostar route annotations from Valhalla). With no route ("driving, no destination"), it comes from map matching the GPS position to the nearest road section in the on-phone route files; where there are none, the limit is unknown.
   - **The ring** fills toward the limit (full at the limit) and turns red when the speed is over it. Current speed shows small underneath.
   - **"?"** when the limit is unknown. The app never guesses one from the road type.
   - **School zones** use a small per-state calendar bundled with the app: that state's school-zone hours, which days are school days, and that year's term dates. The lower limit shows only when the road is a school zone and the calendar says the zone is active now. When unsure (no term dates for this year, a school-zone road whose times can't be read, or a state with no calendar entry), the ring shows **"School zone – check signs"** instead of a number.
   - **All of this is pure functions in `:core`** with the time, position, speed and road data passed in: which limit applies, how full the ring is, whether it is red, whether a school zone is active. Tested without a phone.

6. **RBT: personal markers only.** A one-tap "RBT seen here" adds an Alert of type `RBT marker` with source "you". It is kept on the phone only, never sent anywhere, and fades out after a few hours (its validity). No sharing, import or export of RBT markers.

7. **Never detect enforcement.** The app uses only published lists, OpenStreetMap and the user's own markers. It never tries to sense police or cameras by radar, laser, radio, Bluetooth or anything else. Warnings are a chip beside the Speed ring with a soft chime, voice optional, with nothing to tap or dismiss while driving. The design assumes the phone is mounted; phone-use laws are the real legal risk.

8. **Attribution screen.** An about screen lists every source in use, with its licence, the credit line it requires (CC BY for NSW, VIC's data.gov.au copy, QLD and ACT; "© OpenStreetMap contributors"), when it was last fetched, and whether it is stale. The screen is built from the `source`, `licence` and `fetchedAt` fields of the cached Alerts, so a new source is credited as soon as it is added.

## Consequences

- No server to keep running, and no cost. Each phone does its own small fetches; one state being down or changing its format affects only that state, and only until its reader is fixed.
- SA, WA and TAS publish web pages, not open data. Their readers parse HTML and will break when the page changes; the saved-sample tests and the stale marking keep that from becoming wrong alerts. Their data has no open licence, so it is used on the phone for the user only and never passed on.
- Street matching needs on-phone map and search data. The home state's addresses alone have no road shapes, so mobile sites outside a city download stay unmatched until that area is downloaded.
- The SA and WA hotspot shading starts empty and gets better each week the app is installed. Losing the phone's data loses that history.
- The Speed ring is only as good as OpenStreetMap's `maxspeed` coverage, which isn't known for Australian roads yet (spec: measure it for the usual areas early). Gaps show as "?", not as wrong numbers. School-zone term dates need a yearly data update in the app.
- A new kind of warning (weather, or a new camera type) is a new Alert type and, if it has a new source, a new reader. The matcher, chip, chime, Layers and switches already handle it.
- Hazards are online only; with no signal the hazard Layer is empty rather than out of date.
- Because the alert and speed-limit logic lives in `:core` and not in the screens, it stays usable by a later Driver mode or Android Auto without change (spec "Navigation separate from the screens").

## Amendment 2026-12-19: state sources as found

The first live build found these sources. They update the state table above.

- **VIC fixed cameras:** these come from vic.gov.au's "Find a road safety camera" search endpoint (CC BY 4.0 dataset). That endpoint is not a published file and may change without notice. A change marks the state stale and keeps the last good copy.
- **VIC mobile camera sites:** a monthly spreadsheet, found by reading its link from the approved-locations page (CC BY 4.0).
- **SA:** data.sa.gov.au "Mobile Camera Location Codes" is **CC BY**, not personal use. The police daily list and fixed cameras sit behind a bot check, so they are skipped.
- **WA:** the cameras page's HTML tables are used for personal use only. They give street and suburb only, and there is no mobile list.
- **QLD:** the S3 CSVs returned 403 on 2026-12-19. The app keeps the last copy, marked stale.
- **TAS and NT:** both sites block automated downloads, so there is no list.
- **ACT:** use `https://www.data.act.gov.au/resource/426s-vdu4.csv?$limit=5000`; the old export is deprecated.
- **Road hazards:** NSW Live Traffic and VIC "Unplanned Disruptions – Road" both need a free API key. The hazards layer stays empty until the user decides to register.
- **Refresh:** the once-a-day check runs through WorkManager (androidx.startup), and only for states the user has turned on. The default is VIC.

## Amendment 2026-12-20: hotspots from where cameras were used, within a time window

SA's "Mobile Camera Location Codes" list holds every *approved* location: 5,505 codes, or 4,095 street-and-suburb sites. Drawn whole, it shaded nearly every non-residential road in Adelaide, which told the user nothing. The same CC BY dataset ("Expiation Notice System data") publishes a yearly **Camera Offence Report**: one row per camera fine, with the camera's category, location code and incident date. In 2025-26 only 1,238 of the 5,505 codes were used at all. This changes point 4's SA plan, which was to build up a history of weekly lists (SA Police's list is behind a bot check, so there is none).

1. **Shade and alert only where cameras were used.** For a state that publishes usage (SA), a mobile site is drawn and alerts only if a camera was used there in the user's **hotspot window**. Its shading has three steps by the number of distinct days it was used in the window (for 12 months: 1–4 days light, 5–11 medium, 12 or more strong; the steps were set from the real data so about the busiest third are medium or stronger and the busiest tenth strong). A site's codes (usually one per direction) are merged, and a day counts once.
2. **The window is a setting** in Layers → Driving data ("Hotspots: cameras used in the last …"): 5 days, 2 weeks, 1, 3, 6, 12, 18 or 24 months; 12 months by default. Changing it re-filters the cached data at once, with no download.
3. **The window ends at the newest data, not today.** Fines are published monthly, weeks after the month ends: on 19 Dec 2026 the newest incident date was 30 Nov 2026. Counted from today, "the last 5 days" would always be empty, which reads as "no cameras", the wrong message. Driving data shows "data up to 30 Nov 2026" and says why the window counts back from then.
4. **"Show all approved sites"**, off by default, brings back every approved site, unused ones drawn faint. Unused sites never alert, whatever the switch says (`alertsForDrive`).
5. **Fetching.** The phone reads the dataset's listing from data.sa.gov.au's CKAN API (User-Agent `CalmMaps/0.1 (Android)` only), then the newest three yearly zips: financial years run July to June, so any 24 months fall within three. Each zip (about 10 MB) is unzipped and read as it streams, keeping only the mobile cameras' location codes and incident dates. Nothing about vehicles or notices is kept. The cache is a sorted list of days per code, about 10–17 KB a year and 40 KB in all, plus each file's ETag and Last-Modified. Checked monthly, through the same daily job, and only on Wi-Fi (an unmetered network). Older years are dropped. A failed or changed file keeps the last good copy and marks usage out of date, as in point 2.
6. **States with approved sites only** (VIC, NSW, QLD, ACT) publish no usage. Their mobile sites are drawn only from street-level zoom (MapLibre `minzoom` 14 on separate style layers), so a whole city isn't shaded, and they alert as before, subject to "Alert for mobile cameras". Until SA's usage arrives, SA's sites are treated the same way. Driving data says "Approved sites only; shown when zoomed in" under those states.

## Amendment 2026-12-20 (2): SA's fixed cameras from OpenStreetMap, and driving data with every city download

**Why OpenStreetMap for SA.** SA had mobile sites only. SA Police's fixed camera list is on police.sa.gov.au, which answers automated requests with a bot check. The CC BY camera offence reports (previous amendment) name fixed-camera sites only by road and suburb, with no coordinates, so they can't place a camera. OpenStreetMap can: on 2026-12-20 Overpass found 167 `highway=speed_camera` nodes in South Australia and 95 `type=enforcement` relations (93 `traffic_signals`, 2 `average_speed`). Point 2 said OpenStreetMap cameras would come only with city downloads, as a backup; for SA they are now a state feed of their own, because no state list covers them.

1. **A feed like the others.** `sa-fixed` ("Fixed and red-light cameras (OpenStreetMap)") sits beside `sa-mobile` in `CameraFeeds`. It asks the public Overpass API (`overpass-api.de`, falling back to `overpass.kumi.systems`) for the state's area (`area["ISO3166-2"="AU-SA"]`): every speed camera node, the enforcement relations of kind `maxspeed`, `traffic_signals` or `average_speed`, and those relations' member nodes, as JSON, with a 90-second server limit. It is a GET with the query as `data`, User-Agent `CalmMaps/0.1 (Android)` only, the same one Driver mode's circuit search sends. Nothing about the user or their position is sent. The answer is about 100 KB. Overpass sends no ETag, so it is fetched whole each time.
2. **The reader** (`OsmCameraReader`, `:core`) turns each camera into one point Alert. A plain speed camera is `fixed`. A camera in a `traffic_signals` relation is `red-light-speed` when the node is also a speed camera (SA's intersection "Safety Cameras" are both), and `red-light` when it isn't. One in an `average_speed` relation is a `point-to-point zone`, at both ends, and one in a `maxspeed` relation is `fixed`. A relation's cameras are its speed-camera members in any role, or else its `device` nodes. A relation with neither is left out. The node's `maxspeed` becomes the Alert's limit. A relation's `from` towards its `to` (or its device) is the direction of travel it enforces. That is kept as the Alert's new `travelBearing`, which point 1's direction check uses before the label's words. A node's own `direction` tag is ignored: on OpenStreetMap it says where the camera points, which may be towards the traffic or away from it. The id is `sa-fixed:n<OSM node id>`, stable while the node is.
3. **Duplicates.** A camera node that is also a relation's device is one Alert. A camera within 12 m of one already kept is dropped, unless both have refs and the refs differ (two cameras on one pole, one each way). Relation cameras are kept first, then those with a ref.
4. **The full answer on 2026-12-20** (OSM data of 2026-12-19) gave 165 cameras: 91 red-light and speed, 70 fixed, and 4 point-to-point (the Southern Expressway zone, two each way). Ninety-two speed-camera nodes were also relation devices and were read once. Two untagged-ref nodes about 10 m from a red-light camera were dropped as duplicates. Two relations with no camera were left out. 95 cameras carry a direction of travel. 134 are inside the Adelaide download's box (138.45–138.80 E, 35.20–34.65 S).
5. **Format errors.** A body that isn't Overpass JSON, has no `elements`, or carries a `remark` with an error is a format change. Overpass answers a timeout with 200 and a remark. Each endpoint is tried in turn. If none gives a readable, non-empty answer, the last good copy stays and SA is marked out of date, as point 2 says.
6. **Licence and credit.** OpenStreetMap data is ODbL. The SA credit reads "South Australia Police (data.sa.gov.au), CC BY; fixed cameras © OpenStreetMap contributors, ODbL". A tapped OpenStreetMap camera's card credits "© OpenStreetMap contributors, ODbL". The map's own credit line already names OpenStreetMap. The Credits sheet lists both feeds and both licences under SA. The app only reads the data and passes nothing on, so the ODbL's share-alike terms aren't triggered.
7. **Refresh.** The feed is on SA's schedule, the same as its other list: weekly through the daily job, "Update now", and city downloads (point 8).
8. **Driving data comes with every city download.** Before this, a download only turned its states on, and lists were fetched only if they were due. Usage files waited for Wi-Fi. Now the download job (`CityDownloadRun`) has its own step after the parts and before the swap. It fetches the driving data of every state its area touches that is on in Driving data: every camera list, including `sa-fixed`, and the state's camera usage files where it has them. This ignores the schedule and the Wi-Fi-only rule, and runs under the download's own network rule: Wi-Fi, or mobile data if the user allowed it for downloads. Anything confirmed current within the last day is skipped (`drivingDataForDownload`), so a re-download doesn't hammer the sources. A failure never fails the download: it is logged and recorded as out of date, and the last good copies stay. A done marker in the building folder means a stopped job doesn't fetch it again. RBT markers are the user's own and are never fetched. The city row's camera line says what came with it, e.g. "Cameras · SA (fixed, mobile, use up to 30 Nov)".

**Limits.** OpenStreetMap is kept by volunteers. It may miss new or moved cameras, keep removed ones, or have the wrong limit, and nobody checks it against SA Police's list. The Driving data screen says so under SA. The free Overpass service is sometimes busy: both endpoints returned errors at times on 2026-12-20. A missed week only keeps the last copy. The point-to-point zone is drawn as its end cameras, not the road between them.

## Amendment 2026-12-20 (3): the camera chime and the spoken line

Point 1 and the spec say a camera chip comes "with a soft chime". Until now the drive only showed the chip.

1. **When it chimes.** Only when a new camera chip appears. A chip that updates as the car gets closer doesn't chime again, and neither does the same camera if its chip comes back (after a reroute, or after another chip showed in between). Hazards and RBT markers stay silent for now. The rule is `:core` `CameraChime`, a pure state step with tests.
2. **The sound.** A short, soft two-note bell (A5 then E6, each fading fast, about 0.6 s in all). It is made in code (`:core` `ChimeTone`) and played with `AudioTrack`, so the app ships no sound files. It uses the voice's audio attributes (`USAGE_ASSISTANCE_NAVIGATION_GUIDANCE`) and transient, may-duck audio focus, so music dips under it.
3. **The spoken line is optional.** When it is on, the voice says "Camera ahead, 60" after the chime, using the limit when it is known. It waits for any line already being said rather than cutting it off.
4. **Settings**, in Layers → Driving data, beside "Alert for mobile cameras": "Chime for cameras" (on by default) and "Say cameras out loud" (off by default).
5. **Mute mutes both.** The navigation screen's mute button silences the chime as well as the voice.
6. **Driving only.** Walks and rides get no camera chip and no chime (ADR 0007 amendment 2026-12-20).

## Amendment 2026-12-20 (4): cameras follow the home state

The first amendment's "the default is VIC" is replaced. A fresh install has no camera states on until a home state is known (ADR 0005 amendment 2026-12-20 (3)). Then:

1. **The home state's cameras turn on by themselves**, once for each new home state, as long as the user has never switched a state on or off by hand in Driving data. They are never turned off by this, and a state the user turned on stays on. Deleting downloads never turns off the home state (nor Home's state).
2. **Existing installs** keep every state they have on. When this version first runs, states switched by hand before it count as the user's: if what is on, minus what downloads turned on, is anything other than the old default (Victoria), the user is taken to have chosen, and nothing turns on by itself.
3. **Driving data lists the home state first**, then the rest in the usual order, and starts with a row "Home state: South Australia · Change". Change shows the states as chips, plus "Work it out", which goes back to the automatic order.

The rule for when to turn a state on is `:core` `HomeStateCameras`, with tests.

## Amendment 2026-12-20 (5): performance, alerts on the route are worked out once per route, off the main thread

On 2026-12-20 the app froze and was killed (ANR) the moment Start was tapped on a route, on a phone with SA's street sites, camera usage and fixed cameras on. Starting a drive found the next alert ahead there and then, on the main thread. It did that by sampling every street site every 20 m and projecting each sample onto every segment of the route. It also did it again on every fix. With a few thousand street sites and a long route, that is billions of projections: about 28 s per fix on a desktop JVM in the test, more on a phone.

1. **Once per route, not per fix.** `:core` `RouteAlerts` works out where each Alert starts along a route once, when the drive starts, reroutes, or the alert list changes. Each fix only looks ahead from the car through a sorted list. Point 1's rules (tolerance, direction, street-site overlap, zone ends) are unchanged, and a test checks the answers against the old way, alert for alert and metre for metre.
2. **A corridor first.** The route's segments are filed in a grid of about 1 km cells (`:core` `RouteIndex`), each under every cell within the 30 m tolerance of it. An Alert whose shape touches no filled cell is passed over without looking at its points. The rest are projected only onto the segments in their own cell.
3. **Off the main thread.** The drive works the alerts out on a background dispatcher. Starting a drive does no heavy work, so the navigation screen opens at once. Until the alerts are ready (well under a second) no chip shows. The camera lists' snapshot and the route's and speed limits' JSON are also put together off the main thread, and the map makes its Driving layers' features on a background thread and keeps them for style reloads.
4. **The numbers**, from the test (a 5,000-point route, about 150 km, through 4,000 street sites, 2,000 point cameras and 50 zones): about 45 ms to set up once, then well under a millisecond per fix.
