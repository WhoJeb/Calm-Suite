# ADR 0007: Calm Maps routes every trip with Valhalla, keeps routes as trips of stops, and builds its own turn and Then cards on Ferrostar

Status: accepted, 2026-12-19
Context: Calm Maps (spec `Calm Maps/spec.md` "How it fits together", "Directions", "More features to plan in from the start" (Trips, Road hazards, Public transport, Navigation separate from the screens), "Later: Driver mode", "What it won't do", Decisions Q3, Q16 and chat 1–2, 8–9; time-of-day routing asked for in chat 2026-12-19, spec Addendum). Builds on ADR 0003 (phone only, free data) and ADR 0004 (`:core` / `:app`, Ferrostar as the navigation core, navigation in a foreground service); hazards come from ADR 0008.

## Context

Directions are the part of Calm Maps that has to work in the car with no signal, so the choices here are hard to undo. The spec asks for:

- **One look, online or offline.** In a city download the phone routes by itself and reroutes with no signal; elsewhere it uses free public routing. The turn card and Then card must read the same either way.
- **Trips, not single routes.** Several stops, drag to reorder, reverse, distance between stops, save, and resume after backing out by accident. This is the top Organic Maps planning complaint, and "routes must be stop lists from day one".
- **A Then card** for turns that follow close behind the current one, with a voice that says both.
- **Driving, walking and cycling now; public transport later**, without a car-only model that transit has to be bolted onto.
- **Driver mode later**, which needs the road's full shape and voice timing kept as its own part.
- **Time of day matters.** The user wants peak hour and time-limited rules to change the route: Melbourne CBD bans right turns off Flinders Street and other main streets during the day, and a route that is fine at 10 pm can be wrong at 8 am.
- **No paid services, no server** (Q3, chat 1–2). There is no free live traffic.

We need to decide which routing engine, where it runs, what a route is in the app, how guidance (turn card, Then card, lanes, voice) is produced, and how time of day enters routing.

## Options considered

| Option | Why not / why |
| --- | --- |
| OSRM | Rejected: fast and well known, but its data is prepared per profile on a server with a lot of memory. There is no maintained on-phone build, so offline routing would need a second engine with different instructions. No time-dependent routing. |
| GraphHopper | Rejected: has an Android history, but importing OSM data into a routing graph isn't supported on the device, and the phone has to build its own route files (ADR 0005). |
| BRouter | Rejected: runs offline on Android and is excellent for bikes, but its car routing is experimental and its turn instructions are thin. |
| CoMaps / OsmAnd engines | Rejected: built into those apps, with their own data formats and download pipelines. Lifting either out means carrying a large C++ or Java codebase with no navigation library around it. |
| **Valhalla** | **Chosen.** One engine runs on the phone ([valhalla-mobile](https://github.com/Rallista/valhalla-mobile)), on FOSSGIS's free public server and on Stadia Maps' free plan. All three give the same instructions. It returns OSRM-format JSON that Ferrostar reads directly, has lanes, multi-stop routes, avoid-areas, and time-dependent routing with OSM conditional rules. |
| Different engines online and offline | Rejected: two sets of instruction wording and turn rules, and the Then card would behave differently with and without signal. |
| Route as one origin–destination pair, multi-stop added later | Rejected: the spec says routes must be stop lists from day one. Retrofitting legs means rewriting the model, storage and screens. |
| **Every route is a trip of stops, with legs and full geometry kept** | **Chosen.** |
| Use Ferrostar's own Compose banners and lane view | Rejected: Ferrostar's Android UI is beta and can't match screen 06 of the mockups (ADR 0004). |
| **Ferrostar for following, rerouting and voice; the app draws its own turn card, Then card and lane arrows from route data** | **Chosen.** |
| Ignore time of day (one fixed speed per road, rules always or never applied) | Rejected: the route goes the wrong way at peak, or uses a turn that is banned at that hour. |
| Live or bought traffic data | Rejected: no free source exists (spec "What it won't do", Q3). |
| **Always send the departure time; built-in time-of-week slowdowns now; learn speeds from the user's own drives later** | **Chosen.** |

## Decision

1. **Valhalla everywhere, so instructions look identical online and offline.** Three routers, tried in order:
   - **On the phone** (valhalla-mobile), when every stop of the trip lies in one route area whose city downloads have route files (ADR 0005 decision 4). If it can't find a path (the route leaves the downloaded area), the app falls back to online.
   - **FOSSGIS's public Valhalla** (`valhalla1.openstreetmap.de`) everywhere else, within its fair-use terms: at most one request per second ([FOSSGIS terms](https://wiki.openstreetmap.org/wiki/FOSSGIS/Server/Policy)). The app enforces this itself with one shared limiter (a pure `:core` rule with an injected clock): reroutes and edits to the trip wait their turn rather than fire together. FOSSGIS asks apps not to hard-code its URLs, so each router's address is a setting with these as defaults.
   - **Stadia Maps' free plan** as a backup when FOSSGIS fails or is down. It needs a free account and API key that the user makes. When its free quota is spent, it stops: there is no paid fallback (Q3).
   - Offline, with no route files for the trip: the app says so plainly ("No signal, and this trip isn't in a downloaded city") and offers to download the area. It doesn't guess.

   The route files a city download holds must be built with the same Valhalla version as the valhalla-mobile library in the app. ADR 0005 (decision 6) owns how they are built.

2. **One request shape, one response shape.** `:core` builds the Valhalla route request (locations, costing, costing options, `date_time`, avoid-areas, language, metric units) as plain JSON, whichever router answers. Every router is asked for `format=osrm` with full-precision `polyline6` shape and lanes. Valhalla documents that `osrm` "creates a OSRM compatible route directions JSON" ([route API](https://valhalla.github.io/valhalla/api/route/api-reference/)), and valhalla-mobile returns that format on Android. The same bytes go two ways:
   - to Ferrostar, through its **custom route provider** (`CustomRouteProvider`, building a Ferrostar `Route` from OSRM JSON; [route providers](https://stadiamaps.github.io/ferrostar/route-providers.html)). The online routers also go through the custom provider, not Ferrostar's built-in Valhalla adapter, so all three share one code path and the rate limiter.
   - to `:core`'s own parser, which turns them into Calm Maps' route model (3).

3. **Every route is a trip of stops (GLOSSARY "Trip", "Stop").** The model, in `:core`:
   - **Trip:** an ordered list of stops (each a place, GLOSSARY "Place"), a travel mode, avoid options (tolls, motorways, ferries), a departure time ("now" by default, or one the user picks), and an optional name. Even a single destination is a trip with one stop after the start.
   - **Operations are pure functions on the trip:** add, remove, move (drag to reorder), reverse, and make from a saved list in the list's order. Each change re-requests the route. There's no automatic "best order": valhalla-mobile doesn't support `optimized_route`.
   - **Route:** what the router returns for a trip. It has one **leg** per pair of neighbouring stops, each with its distance, time, manoeuvres and full shape, plus the whole route's full shape. Shapes are kept at full precision and never simplified, because Driver mode will read corners from them. Per-segment data the router sends (lanes; speed limits and other annotations other ADRs ask for) is kept with the leg.
   - Stops are sent to Valhalla as `break` locations, so each one ends a leg and gets its own arrival.
   - **Saved and resumed trips.** A saved trip stores its stops, mode and options, not its route; the route is requested fresh when it's opened, because map data changes monthly. The **active trip** is stored in Room as it goes: stops, the next stop, and the last route's OSRM JSON. Backing out or the app being killed brings it back, offline too.

4. **Time of day is part of every route.**
   - **Algorithm, plainly:** Valhalla searches with variants of **A\***. With no time given it uses **bidirectional A\*** (searching from both ends at once). When a departure or arrival time is given, it uses **time-dependent A\*** (forward from a departure, or backward from an arrival), which works out the clock time at each road as it goes. That way rules and speeds that depend on the hour apply at the hour you'll actually reach that road.
   - **Always send `date_time`.** Every request carries the trip's departure time in the local time of the first stop (type 1, `YYYY-MM-DDThh:mm`; "now" is sent as the actual clock time rather than type 0, so a test can fix it). Reroutes send the current time. Valhalla then applies OpenStreetMap's `:conditional` rules for that time: time-limited access, oneway and turn bans, such as Melbourne CBD's "no right turn 7am–7pm" off Flinders Street.
   - **Hook turns** (Melbourne CBD). OpenStreetMap has no settled way to tag them ([community discussion](https://community.openstreetmap.org/t/how-to-tag-hook-turns/133992)), so the app keeps its own small list of signed hook-turn intersections in `:core`. A right turn at one of them shows on the turn card, and is spoken, as "Hook turn: keep left, turn right when the lights change". Missing or wrong OSM tags (turn bans, conditional times) are fixed upstream through "Report a problem" (spec, More features).
   - **Peak hour without traffic data.** Valhalla can use **predicted speeds**: a weekly profile per road of 2016 five-minute slots, added to route files when they're built ([historical traffic](https://valhalla.github.io/valhalla/mjolnir/historical_traffic)). There is no free source of those profiles, so:
     - **(a) Now: built-in time-of-week slowdowns** by road type and area. CBD and arterial roads are slower at morning and evening peak. Clearway times come from OSM conditional parking tags (`parking:*:conditional` and similar), since a clearway marks a road the state treats as a peak-hour route. The profiles are `:core` tables with tests, written into the predicted-speed slots when the phone builds a city's route files. They are guesses, tuned on real drives.
     - **(b) Later: learn from the user's own drives.** The phone records typical speeds on roads the user drives, by time of week, and blends them into the predicted-speed slots at the next route-file build. This works because the phone builds its own route files (ADR 0005 decision 6; if route files come from the cloud fallback instead, this step has to run on the phone over the downloaded tiles). It uses only drives made with navigation or the driving screen on, so there's no background tracking (Q10 default).
   - Online routers apply time-of-day rules (conditional restrictions) but only have the predicted speeds their operator loaded. Peak slowdowns are an offline, city-download feature.

5. **Ferrostar is the navigation core; navigation state lives in a foreground service** (as ADR 0004 decides). Ferrostar follows GPS along the route, tracks progress, detects going off route and asks the custom route provider for a new route from the current position and heading to the remaining stops, and triggers spoken instructions. The service publishes one plain navigation state, which the screens only draw. Ferrostar's types stay behind the adapter in `:app`.

6. **The app owns the turn card, Then card and lane arrows**, built from route data, not from Ferrostar's UI or Valhalla's instruction strings. Each manoeuvre's type, direction, street names and exit numbers go through one `:core` formatter, so the card, the turn list and the voice use the same words. Lane arrows come from the route's lane data (`valid` and `active` lanes) and show under the turn card where OSM has lanes. When a Then turn is chained, lanes that also suit that turn are preferred, so you're in the right lane for the second turn. The exact lane rule is settled in the first spike, against real Melbourne lane data.

7. **The Then card rule** (GLOSSARY "Then card"; Q16) is a set of pure functions in `:core`, written test-first:
   - The **gap** to the following manoeuvre is the distance from the current manoeuvre to it. Non-turns (a road changing name, "continue" with no change of direction) don't count as turns, and their distance adds to the gap.
   - A following manoeuvre is chained when its gap is within **max(about 150 m, about 10 s at current speed)**. 150 m governs in town. Above about 54 km/h, the 10 s figure takes over, so faster roads look further ahead.
   - Chain **up to two**. The first chained turn is the Then line. The **"after that" line** appears only for a quick run of turns, when the gap from the first chained turn to the next is also within the threshold. The chain stops at the first gap that's too long. Arriving at a stop counts as a manoeuvre ("then arrive at Mum's").
   - Once a Then card is shown for a manoeuvre, it stays until that manoeuvre is passed, so it doesn't flicker as speed changes.
   - The thresholds (150 m, 10 s, the maximum of two, the speed smoothing) are **named constants** in one place, to be tuned on real drives.

8. **The voice says the chain.** Ferrostar decides **when** to speak. The service's voice part decides **what** is said: `:core` builds the phrase from the current manoeuvre and the Then chain ("In 300 metres, turn right, then immediately turn left onto Church Street"). "Immediately" is used for the closest gaps, "then in 120 metres" otherwise. Valhalla joins close manoeuvres in its own spoken text by its own rule. Calm Maps builds the combined phrase itself so the voice and the Then card always agree. The voice part stays separate from the turn card (ADR 0004), so Driver mode's seconds-ahead pace notes can replace it later.

9. **Travel modes: driving, walking and cycling now** (Valhalla `auto`, `pedestrian`, `bicycle`). Each is turn-by-turn with the same cards and Then rule. **Public transport ([Transitous](https://transitous.org/sources)) is designed for but built later.** It returns a transit route of sections (walk, bus, train, tram, ferry) shown on a multi-section transit screen, not turn-by-turn. A trip's route is therefore a choice of two kinds: a guided route (Valhalla, legs of manoeuvres) or, later, a transit route. Screens switch on that, so adding transit adds a kind rather than changing the driving one. "Leg" stays the path between two stops; a transit route's parts are **sections**.

10. **No live traffic; hazards are avoided, not predicted.** Routes use typical speeds (OSM-derived, plus the time-of-week slowdowns in 4). When a road hazard or closure (ADR 0008) lies on or near the route, the user can choose to avoid it. The app re-requests with that area passed to Valhalla as `exclude_polygons` (a small polygon around the closure; "roads intersecting these rings will be avoided during path finding") or `exclude_locations` for a single point (mapped to the closest roads and "excluded from the route path computation"), per the [route API](https://valhalla.github.io/valhalla/api/route/api-reference/). Avoid tolls, motorways and ferries map to `use_tolls`, `use_highways` and `use_ferry` set to 0. These are a preference, not a ban: Valhalla still uses them when there's no other way, and the route summary says so.

11. **The first spike: Ferrostar on on-phone Valhalla, with time of day.** Before anything is built on it, on the Pixel:
    - build or copy Melbourne route files, route with valhalla-mobile (`format=osrm`), hand the bytes to Ferrostar's custom route provider, and run a simulated drive with a missed turn and the network off. Pass: the route loads, Ferrostar follows it, the reroute comes from the phone, and route time is acceptable.
    - route the same Melbourne CBD trip at **8 am and 10 pm** on a weekday, across a signed time-limited right-turn ban off Flinders Street. Pass: the two routes differ the way the signs say. Valhalla's tests show `date_time` changing routes for conditional access, but whether conditional **turn** restrictions are honoured isn't confirmed. If they aren't, the fallback is to handle the known ones like hook turns (an app list, or avoid-locations at the banned hours) and report it upstream.
    - check how to get **route choices** with a departure time. The Valhalla docs say alternates aren't supported on multi-stop or time-dependent routes. Try `alternates` with `prioritize_bidirectional`, which keeps time-dependent arrival times. If that ignores the time rules, choices come from variant requests (fastest, no motorways, no tolls), each time-dependent.

## Consequences

- One engine means one set of instruction wording and one Then card behaviour, online and offline. It also means one dependency to track: the route files' Valhalla version is tied to the valhalla-mobile version in the app, and upgrading one means rebuilding the other.
- FOSSGIS is a free, single-server service with no availability promise. The rate limiter makes rapid edits to a trip feel slightly slower online (at most one route a second). Stadia's free plan covers outages until its quota runs out, then online routing outside downloads simply fails with a clear message. Downloading the cities the user drives in is the reliable path.
- Trips from day one cost a little more now: the model, storage and screens all deal in stops and legs, even for one destination. Multi-stop, reorder, reverse, save and resume then need no later rewrite, and transit adds a route kind rather than a new model.
- Keeping full-precision shapes and the last route's JSON uses more storage per trip (a long drive's polyline6 is tens to hundreds of kB). That's fine on the phone, and it's what Driver mode and offline resume need.
- Route choices are limited by Valhalla: no alternates on multi-stop trips, and alternates with a departure time are uncertain until the spike. Single-stop trips get choices; multi-stop trips get one route plus the avoid options.
- Time of day now changes routes. A CBD trip at 8 am and at 10 pm can differ, and that's intended. Conditional rules apply only where OSM has them tagged; the hook-turn list and "Report a problem" cover the gaps. Peak slowdowns are guesses by road type until the user's own drives (later) replace them, and they apply only in city downloads, since the online routers have no such profiles.
- Adding predicted speeds makes the phone's route-file build one step longer (writing the time-of-week profiles), and that step is part of the Melbourne build experiment in ADR 0005 decision 6.
- The Then card, the voice phrase, the gap rule and the time-of-week tables are pure `:core` functions with JVM tests. Their constants can be tuned after real drives without touching the screens. The card and voice can't disagree, because both read one chain.
- Owning the cards means more UI work than using Ferrostar's, but Ferrostar's beta UI can change without touching ours. If Ferrostar can't take on-phone routes (the spike fails), offline rerouting is at risk, and this ADR is revisited before any navigation screen is built.

## Amendment 2026-12-19: what the first build found

- **Guidance runs in `:core`, not Ferrostar** (ADR 0004 amendment). Where decisions 2, 5 and 8 say Ferrostar decides when to speak or reroutes, read `:core` `VoiceCues` and `TripTracker` instead. Off route means more than 40 m away for more than 5 s, both tunable. Reroutes send the current time as `date_time`.
- **Response format:** the app reads Valhalla's native JSON (polyline6 shape, maneuvers), not `format=osrm` as decision 2 said. With no Ferrostar there is no need for OSRM format.
- **Departure time and alternatives (decision 11), confirmed** against the FOSSGIS server on 2026-12-19:
  - `date_time` is accepted and changes the route. From Flinders St to Queen Victoria Market, the 8 am route goes via Queen St and the untimed one via Kings Way.
  - `alternates` returns nothing when `date_time` is set. The app falls back to extra timed requests (no motorways, then no tolls) through the one-per-second limiter.
- **Speed limits:** after each route, one `/trace_attributes` call on the route shape gives `edge.speed_limit` per edge, kept as `RouteSpeedLimits`. The ring shows "?" where there is no limit or the call fails.

## Amendment 2026-12-20: the drive's basics, after the first review

A review from the driver's seat found four gaps in how a drive behaves. They are decided here.

- **The screen stays on while the navigation screen is shown**, as Driver mode's does (ADR 0009 decision 7). It goes back to the phone's normal timeout when the screen closes. With the screen off, the notification and the voice carry on as before.
- **Back doesn't end the drive.** Back on the navigation screen asks "End the drive?". "Keep driving" is the default and the big button; "End" is the small one under it. The drive, the voice and the notification keep running while it shows. Back again, or no answer in 10 seconds, means Keep driving. The End button on the screen still ends the drive at once.
- **Car-only parts show only when driving** (decision 9). On a walk or a ride there is no speed ring and no camera chip, and nothing chimes (ADR 0008 amendment 2026-12-20 (3)). The drive decides this from the trip's travel mode, in `DriveSession`.
- **No parking spot at Home.** "Remember where I parked" never saves a spot within 150 m of the Home saved place. This covers both the end-of-drive rule and the Bluetooth rule. Otherwise every drive home showed "Car · 10 m" on Home. `ParkingRules` decides it, and it is tested.

## Amendment 2026-12-20 (2): drive times on Home and Work

Mockup 01 shows "Home 12 min". The chips now show a typical drive time (decision 4: the router's road speeds, never live traffic).

- **One route request per chip,** from the last location fix, through the app's router: on the phone when the trip is inside a route area, else online through the one-per-second limiter. No route choices are asked for.
- **Kept, not asked again on every visit.** An answer (or a failure) is kept for 10 minutes, or until you have moved more than 500 m from where it was asked. `:core` `DriveTimeCache` decides this, and it is tested.
- **No time when it would mislead or cost for nothing:** with no fix, within 300 m of the place, or when the route fails. The chip then just says "Home".

## Amendment 2026-12-20 (3): where a trip starts before there is a fix

The route preview used to start "Your location" at the map's centre until a fix came. From a place card the map has just moved to the place, so the trip ran from the destination to itself. With location refused it stayed that way, and the row said "Map centre (no GPS fix yet)".

- **The route preview never starts from the map's centre.** While the plan has a "Your location" stop and there is no fix, no route is asked for and Start stays off.
- **Waiting:** location is allowed but there is no fix yet. The row says "Waiting for your location". The trip is routed as soon as a fix comes. A fix within 100 m is used at once. After 10 s of waiting any fix is used, and a sharper one that lands 30 m or more away replaces it once.
- **Location is off:** permission was refused. The row says "Location is off". The sheet offers **Allow** (the system prompt, or the app's settings page if Android won't show the prompt again) and **Choose a start**. The route preview no longer asks for location on its own when it opens.
- **Choose a start** opens search, as "+ Stop" does. The chosen place takes the place of "Your location", and the trip is routed from it. It is offered while waiting, too.
- A fix is "now" if it is under 2 minutes old. Older last known positions are never routed from.
- **The navigation screen follows the same rule** when it has to route a drive itself (reopened with no drive, or Driver mode's "Your route to …"). It uses the plan's chosen start if there is one, else a fix. With neither it shows "Waiting for your location" (or "Location is off") and keeps waiting. It never uses the map's centre. `:core` `DriveStart` decides it, and is tested.
- `:core` `TripStart` decides which start is used and what the row and sheet say, and is tested.

## Amendment 2026-12-22: right turns, U-turns, and pulling over

From the user's first real drives.

- **Avoid right turns** is a chip on the route preview, on for every new trip (`Avoid.RIGHT_TURNS`). Valhalla has no such option, and raising its turn penalty changed none of three Melbourne trips. So `:core` `CrossingTurns` compares routes itself: a right turn across traffic counts as 2 minutes, a U-turn as 4. For each one the app asks again with a `through` point just before the junction on the road being turned onto, facing the way the route goes, which means going around the block. It is kept only if it wins on that count, and never adds more than 10 minutes to the whole trip (the user's cap, so several turns can't add up to a long detour).
  - Tries: online 2 for route choices (one request a second), and 1 on a reroute, only for a U-turn. On the phone 6 and 3.
  - The fastest route stays among the choices. The other says "1 fewer right turn".
  - Right turns count only in Australia and New Zealand. A right turn with a green arrow counts too, because the answer doesn't say which have one.
  - Checked live: on three trips across Melbourne and Adelaide, one swapped a right turn for 109 s more. The others had no way around worth it. Changing Valhalla's own turn cost in the on-phone library would do better, for downloaded areas only. Not done.
- **Reroutes send the car's heading** when it is moving, so the route carries on instead of assuming the car can turn on the spot.
- **Pulled over.** More than 15 m from the route (or the fix's accuracy, if larger) the car is drawn where it is, not on the road. Stopped there for 10 s, the trip is routed again from that spot, once per stop. The voice waits until the car moves. Within 100 m of the trip's own next stop nothing is rerouted.
- **Speed without a speed.** A Wi-Fi fix carries no speed. Dividing its distance from the last GPS fix by the moment between them made the ring jump while parked. Now the receiver's last speed holds for 5 s, and after that two fixes count as movement only when further apart than their errors.
