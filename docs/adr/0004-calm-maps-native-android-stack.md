# ADR 0004: Calm Maps is a native Kotlin + Compose Android app on MapLibre and Ferrostar, split into a pure-JVM `:core` and an Android `:app`, and its UI follows the mockups

Status: accepted, 2026-12-19
Context: Calm Maps (spec `Calm Maps/spec.md` "How it fits together", "Directions", "Look and feel", "What to build it with", Decisions Q4–Q6, Q14–Q18 and chat items 1, 3, 7–9; mockups `Calm Maps/design/mockups.html`)

## Context

Calm Maps is a personal maps app for one Android phone. Everything runs on the phone, with no Calm server (spec Decisions, chat 1) and nothing paid for (Q3). It has to draw a map, search, route and navigate turn by turn, with GPS running while the screen is off and spoken instructions. There will never be an iPhone version (Q6) or a Mac app (Q5). Android Auto is unimportant (Q18) but shouldn't be ruled out, and **Driver mode** comes later (chat 9).

The hardest part is navigation: following GPS, rerouting, speaking turns. That choice decides most of the rest. The look is already settled. The user has asked for the app to match the approved mockups as closely as possible (chat 7), in the Meridian style shared by the Calm apps (Q4).

We need to decide:

- **the toolkit** (native Kotlin + Jetpack Compose, or Flutter);
- **the map renderer and the navigation core**, and which parts of their UI we use;
- **how the code is split**, so the rules can be written test-first without an emulator;
- **where navigation state lives**, so screens, Android Auto and Driver mode can all read it;
- **the UI contract**: what "match the mockups" means for the build;
- **storage on the phone**.

## Options considered

| Option | Why not / why |
| --- | --- |
| Flutter (one codebase for Android and iPhone) | Rejected. Its only advantage is an iPhone version, which will never be wanted (Q6). Navigation would rest on `ferrostar_flutter`, an unofficial v0.1 bridge from an unverified publisher, with map drawing still to be built. Background GPS, voice and Android Auto need native Android code alongside it anyway. And it would be a new toolkit for the suite, whose Android apps (Calm Calendar, Calm Notes) are Compose. |
| **Native Kotlin + Jetpack Compose, Android only** | **Chosen.** Ferrostar's official Android library is built for Compose and MapLibre. Background location, foreground services, text-to-speech and Android Auto are all native. Same toolkit and habits as the other Calm Android apps. |
| Google Maps SDK / Mapbox for the map | Rejected. Both need accounts, keys and, past free quotas, payment (Q3). Neither draws Protomaps tiles from a **city download** with no signal. |
| **MapLibre Native Android** for the map | **Chosen.** Open source, no key, draws vector tiles from local files or online, and takes a style JSON we write ourselves. |
| Write our own GPS following, snapping, rerouting and voice timing | Rejected. That is the hardest, most error-prone part of the app, and it is already solved. |
| **Ferrostar (Android, beta)** for the navigation core | **Chosen** for GPS following, route progress, rerouting and spoken instructions. It takes routes from Valhalla, whether on the phone (valhalla-mobile) or online (FOSSGIS). Its Android version is beta, so we take only its core and not its UI. |
| Ferrostar's ready-made Compose navigation UI | Rejected. It can't show the **Then card**, the **speed ring** or the mockup layout, and a beta UI would break with every update. We draw the **turn card**, **Then card**, **speed ring** and **alert** chips ourselves in Compose. |
| One Android module for everything | Rejected. The rules (which turns the Then card shows, search ranking, **aliases**, address formatting) could only be tested with Android on the classpath, which is slow and pulls UI into logic. |
| **`:core` (pure Kotlin/JVM) + `:app` (Android, Compose, MapLibre, Ferrostar)** | **Chosen.** Rules are plain functions, tested first on the JVM in seconds. |
| Navigation state held in the Compose screen / ViewModel | Rejected. It dies with the screen. It can't keep GPS and voice running with the screen off, and Android Auto or Driver mode would have to copy it. |
| **Navigation state in a foreground service, as plain data** | **Chosen.** One owner that outlives screens; every surface just reads it. |
| Plain SQLite by hand / a key-value store for the app's own data | Rejected: hand-written SQL loses compile-time checks, and a key-value store can't hold places, lists and trips with their links. |
| **Room over SQLite for the app's own data; search index files in SQLite FTS4** | **Chosen.** |

## Decision

1. **Native Kotlin + Jetpack Compose, Android only.** Calm Maps is never built for iPhone and never in Flutter. The project lives in `Calm Maps/android/` and is a Gradle build with two modules, `:core` and `:app`.

2. **MapLibre Native Android draws the map.** The **base map** is either **simple** or **satellite** (satellite online only, after the core app). The simple map uses a custom **Meridian map style** in light and dark: the mockups' `--m-*` colours (street, block, main road, park, water, rail, labels, halo), fewer labels and calmer roads, and Inter for labels (Inter glyphs bundled so labels draw offline). Until that style exists, OpenFreeMap's hosted style is a **placeholder** for development only. **Layers** (speed cameras, mobile camera hotspots, road hazards, RBT markers, rain radar, saved lists) are MapLibre sources and style layers added on top of the base map, each switched on or off on its own.

3. **Ferrostar (Android) is the navigation core, and only the core.** It does GPS following, route progress, off-route detection and rerouting, and spoken instructions, with routes from Valhalla on the phone or from FOSSGIS online, so both look the same. We do not use Ferrostar's Compose or MapLibre UI. Ferrostar's types stay in `:app`: an adapter turns its route and trip progress into `:core`'s plain types (manoeuvres with distances, the full road shape, the current position on the route). That way a Ferrostar beta change touches one file. **Linking Ferrostar to on-phone Valhalla is the first thing to test** (spec "Directions"), before anything is built on it.

4. **Module split.**
   - **`:core`** is pure Kotlin on the JVM, with no Android, MapLibre or Ferrostar dependencies. It holds every rule that can be tested without a phone:
     - guidance rules: when the Then card shows (about 150 m in town, about 10 s at speed, up to two following turns, with the tunable thresholds as parameters) and what the voice says for joined turns;
     - speed ring state: fill fraction, over the limit, "?" when the limit is unknown;
     - school zones: lower limit in the state's school-zone hours on school days, else "School zone, check signs";
     - search: ranking across the **search layers**, the **Australian vocabulary** of aliases, and **result lines** (address formatting);
     - driving data parsing: state camera lists into **camera sites**, **mobile camera hotspot** counts, and **alerts** ahead on the road;
     - the plain data types they all use: **place**, **saved list**, **trip**, **stop**, the navigation state.
   - **`:app`** holds everything Android: Compose screens and theme, MapLibre, Ferrostar, location, text-to-speech, the foreground service, Room, networking, downloads.
   - **Tests are written first, against `:core`** (JVM unit tests, `./gradlew :core:test`), before the code that passes them. `:app` stays thin: it wires Android to `:core` and draws what `:core` returns. Like ADR 0002's snapshot, numbers shown on screen (distances, the fill of the ring, which turns the Then card lists) are decided in `:core`, never in a composable. Anything time-dependent takes `now` as a parameter.

5. **Navigation state lives in a foreground service, as plain data.** A location-type foreground service owns the drive: Ferrostar, the GPS feed, voice, alerts and the speed limit. It publishes one immutable navigation state (a `:core` data class: current manoeuvre and distance, the Then card's turns, arrival time, minutes and kilometres left, speed and limit, active alerts) as a flow. Compose screens only collect and draw it. The same service runs **driving with no destination** (speed ring and alerts with no route), because the spec needs that mode from the start. Android Auto and Driver mode, if built, become further readers of this state. Voice timing is a separate part inside the service, not tied to the turn card, so Driver mode's seconds-ahead calls can replace it later. Routes keep their full road shape.

6. **UI contract: the mockups are the reference.** `Calm Maps/design/mockups.html` is the specification for the UI, and the app matches it as closely as possible: layout, sizes, spacing, type, colours, icons and copy. Where the app and the mockups differ, the app is wrong unless this ADR or a later one says otherwise.
   - **Meridian tokens**, taken from the mockups' CSS variables into one Compose theme: dark `--bg #0B1420`, `--surface #172435`, `--surface2 #1E2D40`, `--line #293A4B`, `--ink #F3F0EC`, `--mute #8B96A4`, `--peach #FFB99F`, `--teal #9DDCDE`, and the list colours. The light palette is sandy (`--bg #EFE9DF`, `--peach #F29B7A`, and so on), with the map colours as in the mockups. **Inter** is the only font, bundled.
   - **Screen inventory**: the nine mockup screens:

     | # | Screen | What it must show |
     | --- | --- | --- |
     | 01 | Home | Full-screen map; search bar at the bottom; layers and locate buttons just above it on the right; Home / Work / Coffee / Fuel chips above the search bar; suburb chip top-left; profile and settings top-right |
     | 02 | Search | Search box right above the keyboard; every result in its **result lines**: two for an address, a third for places (category, open now, distance); ↖ arrow to copy a result into the box |
     | 03 | Place card | Half-height bottom sheet; full address; open-now line in teal; one big peach Directions button with the drive time; Save, Share, Call, Web as outlined buttons; "Suggest a fix" |
     | 04 | Dropped pin | Long-press drops a peach pin; short card with "Near 14 Church St"-style address, suburb and distance; draggable pin; tap coordinates to copy |
     | 05 | Route preview | Options led by time, then distance and main road; "+1"-style extra minutes; times floating on the map; Avoid tolls / Avoid motorways chips (remembered); travel mode and add a stop at the top; big Start button |
     | 06 | Navigating | Solid peach **turn card** with dark text, street in large type, lane arrows; joined dark **Then card** with peach outline and peach arrow tile, plus a third slim "and then" line only for quick runs of turns; **speed ring** in a corner with an **alert** chip beside it ("Camera 400 m · 60"); bottom strip with arrival time, minutes left and kilometres to go |
     | 07 | Layers | Two big base map thumbnails (Simple, Satellite); plain on/off switches; rain radar with the playback slider drawn but greyed out and tagged Later; saved lists shown or hidden one at a time; a Driving group (speed cameras, mobile camera hotspots, road hazards, RBT markers); scrolling sheet with a fade at the bottom |
     | 08 | Saved lists | Each list with its own colour and icon, used by its pins on the map; places with address line and the user's note; a map strip showing only the open list's pins; hide a list without deleting it |
     | 09 | Home, light | Screen 01 in the light palette; deeper peach |

   - **Mockup defaults that are decided** (Decisions chat 8): the search bar is at the bottom; the turn card is solid peach; the Then card shows only when the next turn is close (distances tuned on real drives); the chips above the search bar are Home / Work / Coffee / Fuel.
   - **Route choices (screen 05) depend on what Valhalla can return with a departure time** (ADR 0007 decisions 4 and 11). Single-stop trips get choices: Valhalla's alternates if they keep the time rules, otherwise variant requests (fastest, avoid motorways, avoid tolls), each time-dependent. Multi-stop trips get one route plus the avoid chips. The screen's layout stays as drawn; only the number of option rows changes.
   - **No live traffic.** Mockup elements that imply live traffic become **typical travel times** from the router's normal road speeds. This covers the chips' "12 min" / "25 min", the place card's and route preview's drive times, the times floating on the map, and the "light traffic" note in the route preview, which is dropped or replaced by a typical-time note. Nothing on screen claims to know current traffic.
   - Bottom sheets have three heights (peek, half, full) with a grab handle, and dark or light follows the system setting, as the spec's "Look and feel" says.

7. **Storage on the phone: Room over SQLite.** The app's own data (places, saved lists, address fixes, trips, recents, alias additions, fetched camera lists, RBT markers, settings) lives in one Room database. Own places are few enough to be matched in memory by `:core`, so the Room database has no full-text table for search. The search index files (each city download's `search.sqlite` and the home state's `gnaf.sqlite`, ADR 0005) use FTS4 on Android's built-in SQLite, which has no FTS5; they share one table layout, so one query path serves them all (ADR 0006 decision 8). SQLite only finds candidates; `:core` ranks them. Nothing is synced: Calm Maps doesn't talk to calm-server.

## Consequences

- One platform, one toolkit, the same as the rest of the suite's Android apps. An iPhone version would mean a new app, and that is accepted (Q6).
- The navigation core is a beta library. The adapter in `:app` limits the damage of a breaking update, and the first spike (Ferrostar plus on-phone Valhalla) shows early whether the plan holds. If Ferrostar can't take on-phone routes, rerouting with no signal needs another answer before the navigation screen is built.
- Drawing our own turn card, Then card and speed ring is more work than using Ferrostar's UI, but it's the only way to match screen 06. Those composables only draw `:core`'s state, so they are simple.
- Most of the logic is fast JVM tests in `:core`, written first. `:app` needs only a few instrumented or screenshot checks (layout against the mockups, the service lifecycle). A rule bug is fixed once and every screen picks it up.
- Keeping `:core` free of Android means some glue: `:app` maps Ferrostar, Room and location types to and from `:core` types.
- The foreground service needs location (including background) and notification permissions and shows a persistent notification while driving, which is normal for navigation apps. Screens can be closed or recreated without losing the drive.
- The Meridian map style is real work: a MapLibre style for the Protomaps tile schema that city downloads use, in light and dark, plus Inter glyphs. OpenFreeMap's placeholder uses a different tile schema (OpenMapTiles) and needs signal, so it can't draw a city download. The real style has to exist before a city download's map can be checked on the phone.
- "Match the mockups" is a contract, not a mood: a UI change that departs from them needs the user's agreement and a note in an ADR. Showing typical times instead of live traffic is the one standing departure.
- Room ties storage to Android, so storage code stays in `:app`. `:core` gets plain lists of candidates and returns rankings, which keeps search ranking testable without a database.

## Amendment 2026-12-19: no Ferrostar for now

Building live navigation showed that the parts we needed from Ferrostar are small and easy to test as plain Kotlin. Those parts are snapping to the route, progress, off-route detection, reroute triggering and voice timing. So they live in `:core` (`trip/TripTracker`, `trip/RouteSpeedLimits`, `guidance/VoiceCues`) with JVM tests, and Ferrostar is not a dependency.

- Decision 3 (Ferrostar as the navigation core) is replaced. `:core` is the navigation core, and the route provider is any `RouteProvider` (online Valhalla now, on-phone Valhalla later).
- Decision 5: the drive in progress is owned by a process-wide `ActiveDrive`. `NavigationService` (a location foreground service) keeps the process in the foreground and shows the ongoing notification. Screens only draw `NavFrame`s.
- Still open: whether anything from Ferrostar is worth adding once on-phone Valhalla arrives. It is probably not needed, because `:core` only needs a route provider.
