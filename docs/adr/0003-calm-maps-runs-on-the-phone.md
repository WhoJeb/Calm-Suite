# ADR 0003: Calm Maps runs entirely on the phone and uses only free public data

Status: accepted, 2026-12-19
Context: Calm Maps (spec `Calm Maps/spec.md` "What it is", "How it fits together", "Where search runs", "Offline cities and caching", "Map views and layers", Decisions Q3 and chat 1–2, Open questions Q11–Q12)

## Context

Every other Calm app syncs through calm-server on Tower over Tailscale. Calm Maps is different in what it needs: it is one person's maps app on one Pixel, with no Mac app (Q5) and nothing to share between devices. Its heavy work is building city downloads (map, search index, route files) and answering search and routes in places that aren't downloaded.

Two constraints from the user decide where that work happens:

- **No Tower.** The user vetoed Tower as a middleman: it may be offline (away from home, or the server down), and routing every download and online lookup through it overcomplicates the app. The phone is powerful enough to do the processing.
- **Never pay** (Q3). Free sources and free plans only, with no paid fallback when a free tier runs out.

We need to decide where city downloads are built, where online search and routes come from when the phone has no city download, and how the app stays a fair user of free public services it doesn't control.

## Options considered

| Option | Why not / why |
| --- | --- |
| Tower as map factory and API (builds city downloads, runs Photon/Valhalla, proxies online layers) | Rejected by the user. Tower may be off or unreachable, and then search, routes and downloads all fail together. It adds a server, Docker images, deploys and Tailscale to an app that otherwise needs none, and the phone can do the work itself. |
| Hosted paid services (Stadia, Mapbox, Google, a paid geocoder) | Rejected: never pay (Q3). Free plans are fine as long as the app stays within them; nothing with a card on file. |
| **Phone only: the phone builds its own downloads and calls free public services directly** | **Chosen.** Nothing to run at home, nothing to pay, and a downloaded city works with no signal at all. |

## Decision

1. **No Calm server, no Tower.** Calm Maps has no backend of its own and never talks to calm-server or Tower. Nothing syncs. Places, saved lists and address fixes live on the phone only and can be exported to a file so they're never locked in.
2. **Never pay.** Every source is free: open data, or a free plan used within its fair-use rules. If a free tier runs out or a service closes, the app degrades or the feature waits; it never switches to a paid plan.
3. **What lives on the phone:**
   - places (pins, recents, Home and Work, parking, trip stops), saved lists, address fixes, recent searches and the user's own aliases;
   - city downloads, each with its map, search index and route files, built by the phone on Wi-Fi while charging from free open data: the Protomaps map, OpenStreetMap extracts, G-NAF in Australia, and Overture places read for the download's bounding box from Overture's GeoParquet releases (ADR 0005 decision 3). Foursquare Open Source Places isn't used yet, online or offline; it is a later source for the same index step;
   - the home state's G-NAF addresses in the on-phone index, so any real address there is found offline. The home state is Victoria (assumed from the user's examples; confirm);
   - driving data caches: camera sites and mobile camera hotspots from the state lists (refreshed on each state's schedule, weekly to quarterly), fuel prices where published, and RBT markers;
   - map tiles for places used often, and the active route with its map corridor.
4. **Online services the phone calls directly**, only outside city downloads or for online-only layers:

   | Service | Used for | Fallback when it fails or limits |
   | --- | --- | --- |
   | Photon (komoot public instance) | Online search layer | Stadia free plan |
   | FOSSGIS public Valhalla | Routes outside city downloads | Stadia free plan |
   | Stadia Maps free plan | Backup for online search and routes | Say so plainly ("Search unavailable offline here") and keep own places and on-phone results |
   | Esri World Imagery | Satellite base map | Switch back to the simple base map; EOX Sentinel-2 if Esri's terms rule it out |
   | RainViewer | Rain radar layer | Hide the layer with a short note |

   State camera lists and hazard feeds (NSW first) are also fetched directly from each publisher.
5. **Light-use policy for every online service.** Each one goes through a small client that:
   - **caches** answers (search results, reverse lookups, routes, tiles) on the phone and reuses them before asking again;
   - **rate-limits** requests, debouncing as-you-type search and never polling in the background beyond the once-a-day check for driving-data lists that are due (ADR 0008 decision 2);
   - **attributes** the source where its terms ask (map corner and the about screen), along with OpenStreetMap and each state's data;
   - **degrades gracefully**: a failing or rate-limited service falls through to the next one in the table, or the feature shows it's unavailable. It never blocks the map, own places or city downloads.
   Each client records its provider's limits and terms in one place, so a change is one edit.
6. **The one exception under consideration: a free cloud build of route files.** If building Valhalla route files on the Pixel proves too slow or too memory-hungry, a scheduled GitHub Actions job would build them and publish them for the phone to download. It costs nothing and runs nothing at home, so it fits decisions 1 and 2. **This is not decided**: it is the fallback pending the Melbourne experiment (Q11), and only route files would move. Map and search index stay built on the phone.

## Consequences

- **Battery and storage on the phone.** Building a city download is long, heavy work, so it only runs on Wi-Fi while charging. Pixels have no memory card; the download screen shows sizes before and after and the phone's free space. Real sizes are unknown until Melbourne and Chongqing are built.
- **Weaker online address search outside the home state.** Photon and Stadia have thinner address coverage than G-NAF. Addresses in other states and countries are only as good as the online services, or the open address data in a city download.
- **Nothing to run at home.** No server to deploy, update or keep online, and the app works the same away from home. In exchange there is no backup by sync: losing the phone loses places and lists unless they were exported.
- **Per-provider limits.** Each public service has its own fair-use rules, which can change without notice. Caching and rate limits keep usage light, but a provider can still throttle or close; the fallback order and graceful degradation decide what the user sees then.
- **Unknown until tested:** whether route files can be built on the phone at all (the Melbourne experiment), and the terms of G-NAF and Esri World Imagery, which must be confirmed before those parts are built.
