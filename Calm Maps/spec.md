# Calm Maps spec

Local copy of the approved **Calm Maps concept** (Claude Doc, 2026-12-19, [link](https://claude.ai/artifact/Hhth1yBhAXzGiDt6YiXmXk)), for ADR and coding work. The concept text is kept as written, apart from layout. The [Decisions](#decisions) section at the end records the answers to the concept's questions and the decisions made in chat on 2026-12-19. **Where the concept and the Decisions disagree, the Decisions win.**

Contents:

1. [What it is](#what-it-is)
2. [How it fits together](#how-it-fits-together)
3. [Where the data comes from](#where-the-data-comes-from)
4. [Search](#search)
5. [Pins and saved places](#pins-and-saved-places)
6. [Directions](#directions)
7. [Driving: speed limits, cameras and breath tests](#driving-speed-limits-cameras-and-breath-tests)
8. [Offline cities and caching](#offline-cities-and-caching)
9. [Map views and layers](#map-views-and-layers)
10. [Look and feel](#look-and-feel)
11. [What to build it with](#what-to-build-it-with)
12. [More features to plan in from the start](#more-features-to-plan-in-from-the-start)
13. [What it won't do](#what-it-wont-do)
14. [Questions to settle before building](#questions-to-settle-before-building)
15. [Sources](#sources)
16. [Decisions](#decisions)
17. [Open questions](#open-questions)

---

## What it is

Calm Maps is a personal Android maps app built on open map data. It should beat Organic Maps at the everyday basics: finding a place or an address on the first try, keeping pins, and warning about the next turn before it arrives.

Any city can be downloaded so it works with no signal, anywhere in the world. Everything runs on the phone, with no server and nothing to pay for. Your pins and lists live on the phone and aren't synced like the other Calm apps.

| Problem today (Organic Maps) | What Calm Maps does instead |
|---|---|
| Searching for a business often finds nothing | Searches several place databases, not just OpenStreetMap |
| Typing a full address often finds nothing | Searches an official national address list, so any real address comes up |
| Results don't say where they are | Every result shows its street, house number, suburb and distance |
| Finding a place by hand and pinning it takes 20 minutes | Any result is one tap from directions or a saved pin |
| Pins are clumsy | Google-style pins: lists, labels, notes, drop-anywhere |
| A quick second turn comes as a surprise | A small "Then" card shows the next turn when it follows closely |

## How it fits together

The phone does all the work itself; the internet only supplies free data. There's no Calm server in the middle, so nothing breaks when the home server is off.

Diagram in the concept: "Everything runs on the phone; the internet only supplies data" (what runs where, no server). Its caption still reads "phone, Tower and free outside sources"; that is a leftover, since Tower is vetoed (see [Decisions](#decisions)).

| On the phone | ← from free internet sources | Source |
|---|---|---|
| **City downloads**: built on the phone from raw map data; map, search and routes, no signal needed | monthly | **Map data**: Protomaps map, OSM city extracts, G-NAF addresses |
| **Search and directions**: your pins, then downloaded cities, then online; same turn and Then cards either way | elsewhere | **Online search and routes**: Photon search, FOSSGIS routes, Stadia free plan as a backup |
| **Driving alerts**: speed ring, cameras, hazards; lists refreshed by the phone itself | daily | **Driving data**: state camera lists, hazards, fuel prices |
| **Map layers**: simple map works offline; satellite and rain radar need signal | when online | **Live layers**: satellite (Esri), rain radar (RainViewer) |

In a downloaded city, search and directions run entirely on the phone. Elsewhere, the phone uses free public services for search and routes. Directions come from the same routing engine either way, so the turn and "Then" cards look the same.

## Where the data comes from

OpenStreetMap supplies the map and the roads. Search adds three more sources, because OpenStreetMap alone is why Organic Maps misses places and addresses.

| Source | What it gives Calm Maps | Licence |
|---|---|---|
| [OpenStreetMap](https://www.openstreetmap.org/copyright) | The map you see, roads, paths, turn rules, some places | Free; show "© OpenStreetMap contributors" |
| [G-NAF](https://data.gov.au/data/dataset/geocoded-national-address-file-g-naf) (Australia's official address list) | About 15.9 million Australian addresses with their location (Feb 2026 release) | Free open licence with some use limits; to confirm before building |
| [Overture Maps places](https://docs.overturemaps.org/guides/places) | About 90 million businesses and places worldwide, refreshed monthly | Open |
| [Foursquare Open Source Places](https://docs.foursquare.com/data-products/docs/fsq-places-open-source) | 100M+ places with good categories ("cafe", "hardware store") | Apache 2.0 |

G-NAF fixes the address problem in Australia. OpenStreetMap only has house numbers where a volunteer has added them, which is why typed addresses often fail today. G-NAF lists every address in the country.

Overseas, address coverage depends on each country's open data. Overture's address data is still marked early-stage ([release notes](https://docs.overturemaps.org/guides/addresses/)).

## Search

One search box finds names, categories and full addresses. Every result shows where it is, and any result goes to directions in one tap.

### What you can type

| You type | What comes up |
|---|---|
| A name: `bunnings` | The nearest Bunnings stores, closest first |
| A category: `petrol`, `coffee`, `chemist` | Matching places near you, or along your route while navigating |
| A full address: `12 smith st newtown` | That exact house, even with no shop or pin there |
| A unit: `3/12 smith st` | The building, labelled with the unit |
| A partial or misspelt address: `12 smth newt` | Best guesses as you type, suburb shown on each |
| Coordinates or a shared link | That spot |

Search forgives typos, missing words like "street" and abbreviations (`st`, `rd`, `hwy`). Results update as you type.

### Australian words

Search understands how Australians actually talk, not just the official category names:

| You type | It finds |
|---|---|
| servo | Petrol stations |
| bottle-o, bottlo | Liquor stores |
| chemist | Pharmacies |
| Maccas | McDonald's |
| Woolies, Coles | Supermarkets by name |
| Hungry Jack's | Also matches Burger King data |
| op shop | Charity shops |
| the tip | Waste and recycling centres |
| pub, hotel | Pubs ("hotel" often means pub here) |
| RSL, bowlo, leagues club | Clubs |
| milk bar, deli | Corner shops |
| newsagent, newsy | Newsagents |
| GP, medical centre | Doctors |
| servo with a toilet | Petrol stations with toilets |

The list is built in and grows with your own words: if a search for a term finds nothing useful, you can tell the app which kind of place you meant, and it remembers.

### What each result shows

Every result has two lines, so similar names in different places never look the same:

- **Line 1:** the name, or the house number and street for an address.
- **Line 2:** street address, suburb, state and postcode, then distance and direction ("2.4 km NE"). Places also show the category and, when known, whether they're open now.

So `Smith St` lists Smith St Newtown, Smith St Fitzroy and Smith St Kensington as separate lines, and you pick the right suburb without opening the map.

### From result to directions

Tapping a result opens its place card with **Directions**, **Save**, **Share**, and **Call** or **Website** when known. Directions starts the route straight away; there's no hunting on the map first.

If an address really can't be matched, the app shows the closest match on that street. You can nudge the pin to the right house and route there. That takes seconds rather than 20 minutes.

### Where search runs

Search runs in three layers on the phone, and the results look the same from each:

1. **Your own places:** saved pins and address fixes, always searched first.
2. **Downloaded cities and your home state:** a search index stored on the phone. In Australia it holds every G-NAF address for your state, so any real address is found instantly, even offline. The phone builds the index itself from the raw data.
3. **Online, everywhere else:** free public search services ([Photon](https://photon.komoot.io), then Stadia Maps' free plan). Their address coverage is weaker, which is why your home state's addresses live on the phone.

## Pins and saved places

Pins work like Google Maps: drop one anywhere, see its address at once, and save it to a list.

- **Drop a pin:** long-press anywhere on the map. The pin's card shows the nearest address (house number, street, suburb), with Directions, Save and Share.
- **Move a pin:** drag it; the address updates as it moves.
- **Lists:** saved places go in lists you name (Home, Work, Favourites, Want to go, a trip). Each list has its own colour and icon on the map.
- **Labels and notes:** give a pin a name ("Mum's", "Side gate parking") and a note. Labelled pins come up first in search.
- **Show or hide lists:** switch each list's pins on or off on the map.
- **Look after lists:** rename a list, change its colour and icon, share it as text, or delete it (its places stay saved). Inside a list, a place can be removed from that list alone or deleted everywhere. Every removal can be undone. The Saved screen shows Home, Work, every list, and other saved places in no list.
- **Share:** send a pin as a link that opens in any maps app, or import a pin someone sends you.
- **Home and Work:** one-tap shortcuts at the top of search.

Saved places are stored on the phone. They can also be exported to a file, so they're never locked in.

## Directions

The big instruction card shows the next turn. When more turns follow close behind it, a smaller "Then" card underneath shows them, so a dog-leg never comes as a surprise.

### The "Then" card

Example, approaching a right turn followed straight away by a left:

> **→ Turn right onto King St** · 300 m
> *Then* ↰ left onto Church St · 40 m after

Rules for when it appears:

1. It shows when the following turn comes soon after this one: within about **150 m** in town, or about **10 seconds** at your current speed on faster roads. Both numbers get tuned on real drives.
2. If several quick turns come in a row, it lists **up to two** ("Then left, then right").
3. Lane arrows show under the main card where the map data has them, so you're in the right lane for the second turn.
4. The voice says both: "In 300 metres, turn right, then immediately turn left onto Church Street."

The routing service already returns every turn with the distance between them. The "Then" card only decides which ones to show together.

### The rest of navigation

- Route choices before starting, with time and distance for each, plus avoid tolls, motorways or ferries.
- Rerouting when you miss a turn.
- A full turn list you can scroll before or during the drive.
- Arrival time, and a warning when you're getting close.
- Driving, walking and cycling.

Navigation is built on [Ferrostar](https://stadiamaps.github.io/ferrostar/), an open-source navigation toolkit for Android that follows your GPS, reroutes and speaks directions. Routes come from the Valhalla routing engine: on the phone in a downloaded city ([valhalla-mobile](https://github.com/Rallista/valhalla-mobile)), so rerouting works with no signal, and from the free public Valhalla service run by FOSSGIS elsewhere. The turn card and "Then" card are drawn by Calm Maps itself, since Ferrostar's Android version is still in beta. **Linking Ferrostar to on-phone routing is the first thing to test.**

## Driving: speed limits, cameras and breath tests

While driving, the app shows your speed against the limit, warns before cameras, and marks where mobile cameras operate. It uses only lists the states publish and your own notes.

### Speed ring

- A circle in the corner of the navigation screen with the speed limit in the middle, like a road sign.
- A ring around it fills as your speed rises toward the limit, and is full at the limit. Your speed shows small underneath.
- The ring turns red when you're over the limit.
- It also works when you're just driving with no route set, so the app needs a "driving, no destination" mode from the start.
- The limit comes from OpenStreetMap. If a road has none, the ring shows "?" instead of guessing.
- School zones show the lower limit during that state's school-zone hours on school days. When unsure, it shows "School zone, check signs" rather than a wrong number.
- How many Australian roads have a limit in OpenStreetMap isn't known. Measure it for your usual areas early.

### Camera data, state by state

| State | Fixed, red-light, point-to-point | Mobile cameras | Updated | Open licence? |
|---|---|---|---|---|
| [NSW](https://data.nsw.gov.au/data/dataset/d1ee41dd-35ce-4ee6-8615-392a0074a83e) | GPS points, school-zone cameras flagged | Approved sites, by street and suburb | Irregular (last Feb 2025) | Yes (CC BY) |
| [VIC](https://www.vic.gov.au/mobile-road-safety-cameras) | Listed | About 2,000–2,500 approved sites | Monthly | Yes (data.gov.au copy) |
| [QLD](https://www.data.qld.gov.au/dataset/active-mobile-speed-camera-sites) | Listed | About 3,500 active sites, plus trailer sites | Quarterly | Yes (CC BY 4.0) |
| SA | Behind a bot check; read from OpenStreetMap instead | Approved sites (CC BY), and where cameras were used, from fines data | Weekly | Mobile sites and fines yes (CC BY); daily list and fixed cameras no |
| WA | Listed, incl. average-speed zones | Locations for the week | Weekly | No, web page only |
| TAS | Listed | Picked monthly from approved sites | Monthly | No, web page only |
| ACT | All cameras | Where the camera vans actually went | Regularly | Yes |
| NT | Listed | Not published | – | No |

OpenStreetMap also marks about 800 Australian cameras (2022 count), so it's a backup to the state lists. For SA it is the source of fixed and red-light cameras, because the police list can't be downloaded (ADR 0008, amendment 2026-12-20).

### On the navigation screen

- A small chip beside the speed ring, such as "Camera 400 m · 60", with a soft chime. Spoken warnings are optional.
- Point-to-point zones show your average speed since entering the zone.
- Most mobile camera lists name a street, not a point. Those stretches are lightly shaded on the map ("cameras may operate here"), not shown as fake exact spots.
- A hotspot layer you can switch on shows where mobile cameras turn up most. It uses real van visits in the ACT, saved weekly lists in SA and WA, and how many sites there are elsewhere.
- Each kind of warning can be switched on or off per state, without an app update.
- The phone fetches each state's list on its own schedule (weekly to quarterly) and matches named streets to the map itself.

### Breath tests (RBT)

No state publishes breath-test locations; police deliberately keep them random. The app offers a one-tap "RBT seen here" marker instead. It stays on your phone only and fades after a few hours.

Sharing reports with other people is left out. No Australian law against it was found, and Victoria Police have said posting them isn't illegal. But it needs other users and a server, and some countries are moving to ban it.

### Rules the app follows

- Only published lists and your own notes. It never tries to detect police or cameras; radar detectors are illegal across Australia (WA banned them in October 2020).
- Warnings are chimes or voice, with nothing to tap while driving. Phone-use laws are the real legal risk, so the phone should be mounted.
- Each state's data is credited on an about screen, as its licence requires.

## Offline cities and caching

Any city or region can be downloaded (Melbourne, Sydney, Chongqing, Dallas, Tennessee) and then works with no signal: map, search and directions. Places you use often are also kept on the phone.

### What a city download holds

| Part | What it does offline | Built from |
|---|---|---|
| Map | Draws the map at every zoom | OpenStreetMap, cut to the city ([Protomaps](https://docs.protomaps.com/guide/getting-started) format) |
| Search index | Finds addresses and places in that city | OpenStreetMap, plus G-NAF in Australia or open address lists elsewhere, plus Overture places |
| Routes | Directions and rerouting | OpenStreetMap roads, prepared for Valhalla |

The phone makes each download itself, on Wi-Fi and while charging:

1. It cuts the city's map out of the free Protomaps world map, downloading only the parts it needs.
2. It downloads the city's raw OpenStreetMap data ([BBBike](https://download.bbbike.org/osm/bbbike/) has 200+ ready-cut cities, [Geofabrik](https://download.geofabrik.de/australia-oceania.html) has states and countries) and, in Australia, the state's G-NAF addresses.
3. It builds the search index and route files from that data.

Step 3 for routes is the big unknown. Nobody publishes free, ready-made Valhalla route files, and the usual build tools run on computers. **The first experiment is building Melbourne on the Pixel and timing it.** If it's too slow or too memory-hungry, the fallback is a free cloud build (e.g. GitHub Actions). It would prepare route files on a schedule and publish them for the phone to download, with nothing running at home.

### Download screen

- Pick a city from a list, or draw an area on the map.
- See each download's size before and after, and the phone's free space. Pixels have no memory card.
- Update or delete a city; updates arrive monthly. Update downloads the map again only when there's one at least 30 days newer ("Map is up to date" otherwise), and refreshes search, addresses and camera lists when theirs are newer.
- Routes that wait for Wi-Fi and charging can be built now, on battery and any connection. A download waiting for Wi-Fi can use mobile data for just that one.
- Neighbouring downloads join up, so a route can cross from one to the next.
- Real sizes are still unknown. Building Melbourne and Chongqing first will show them; a city is expected to be tens to a few hundred MB. All of Australia's raw map data is 938 MB.

### Travel notes

- **China:** download before you go. Many foreign services are blocked there, so expect to be fully offline. Map data in China is thinner, with few house numbers. Chinese map apps and links use deliberately shifted coordinates; Calm Maps never imports them without converting.
- **Labels abroad:** English names where they exist, otherwise the local name.

### Kept on the phone without downloading

| What | Effect |
|---|---|
| Saved pins, lists, recent searches | Always there |
| Map tiles for places you go often | Those areas draw without signal |
| The active route and its map corridor | A started route keeps going through a dead zone |

## Map views and layers

A layers button switches the base map between a clean simple view and satellite, and toggles extra layers on top: weather, cameras, camera hotspots and hazards. Each layer can be turned on or off on its own. Satellite comes first; weather follows. Both come after the core app works.

| View or layer | What you see | Where it comes from | When |
|---|---|---|---|
| Simple map | Clean, low-clutter streets in the app's own colours; a dark version at night | OpenStreetMap, drawn by the app; works offline | First build |
| Satellite | Aerial photos, with road names and your route drawn on top. Online only. | [Esri World Imagery](https://wiki.openstreetmap.org/wiki/Esri), free for non-commercial use with a free account | After the core app |
| Rain radar | Rain and storms over the last 2 hours, with a play button to animate their movement | [RainViewer](https://rainviewer.com/api.html), free for personal use | After satellite |
| More weather (later) | Wind, temperature, cloud | To choose later | Long shot |
| Speed cameras | Fixed, red-light and point-to-point cameras as icons | State camera lists, plus OpenStreetMap; works offline | First build |
| Mobile camera hotspots | Shaded roads where mobile cameras may operate, darker where they turn up most | State mobile camera lists; works offline once fetched | First build |
| Road hazards | Crashes, roadworks, floods, fires and closures | State live traffic feeds (NSW first); online only | After the core app |
| Your RBT markers | Breath tests you've marked, fading after a few hours | Your own taps, on the phone | First build |

Free satellite photos are less sharp than Google's in places, and can't be downloaded for offline use. Esri's terms must be confirmed before building. The fallback, EOX Sentinel-2, is free but blurry (10 m per pixel): suburbs and paddocks, not houses.

RainViewer's free radar only zooms in to a regional level (zoom 7, about a city and its surroundings) since January 2026 ([details](https://rainviewer.com/api/transition-faq.html)). That's enough to see whether rain is heading your way, not which street it's on.

## Look and feel

The map fills the whole screen, with a few floating controls and sheets that slide up from the bottom. It uses the Meridian style shared by the Calm apps: deep navy, warm off-white text, a peach accent and the Inter font.

- **Map first:** no toolbars or menus around the map. Only a floating search bar, a layers button and a locate-me button.
- **Bottom sheets:** results, place cards and the route list slide up from the bottom. Each has three heights (peek, half, full), and a grab handle to drag between them.
- **One-handed:** the controls you use most sit within thumb reach.
- **The map is styled too:** a custom map style in matching colours, with fewer labels and calmer roads. It switches to dark at night or with the phone's dark mode.
- **Navigation screen:** a large, high-contrast turn card with the "Then" card under it, plus arrival time and distance in one strip at the bottom. The speed ring sits in a corner. Nothing else competes for attention.
- **Motion:** smooth zooms, sheets that follow your finger, and the camera tilting and following your heading while navigating.
- **Plain words:** "Turn right onto King St", not "Proceed to the route".

The approved mockups are the reference for the real app: it should match them as closely as possible. They live at [`Calm Maps/design/mockups.html`](design/mockups.html) (the concept names an older path, `.scratch/calm-maps/mockups/index.html`, which no longer exists).

## What to build it with

Recommendation: Kotlin with Jetpack Compose, Android's own toolkit. Flutter only wins if an iPhone version is wanted.

Both can produce a sleek, modern UI; the look comes from the design, not the toolkit. (Meridian itself is a Flutter app, and Compose can match it.) The difference is navigation, which is the hardest part of this app.

|  | Kotlin + Jetpack Compose | Flutter |
|---|---|---|
| Turn-by-turn navigation | Ferrostar's official Android library, built for Compose and MapLibre | Only a small unofficial bridge ([ferrostar_flutter](https://pub.dev/packages/ferrostar_flutter), v0.1); map drawing still to be built |
| Map display | MapLibre's Android library, fully featured | MapLibre's Flutter plugin, fewer features |
| GPS with the screen off, voice, Android Auto later | Built in | Needs Android code written alongside anyway |
| iPhone version | Separate app | Same code |
| Fits the Calm suite | Same toolkit as the Calm Calendar and Calm Notes Android apps | New toolkit for the suite |

With Flutter, the most important part (navigation) would rest on a young package from an unverified publisher. With Compose, it rests on the library the Ferrostar team builds and maintains.

## More features to plan in from the start

These features shape the data, the screens or the services, so they're designed in now even where they're built later. They come from Organic Maps' most-requested issues, open-map forums and complaints about Google and Apple Maps.

| Feature | What it does | Why plan it now | Effort |
|---|---|---|---|
| One kind of place record | Pins, results, recents, Home, parking and trip stops are all the same record. Your saved places and your own address fixes come first in search. | Everything else is built on it. A corrected address stays fixed for next time. | M |
| Trips (multi-stop routes) | Several stops, drag to reorder, reverse, see the distance between stops, save the route, and get it back after backing out by accident. A pin list can become a trip. | The top Organic Maps planning complaint. Routes must be stop lists from day one. | M |
| Search along the route | "Petrol", "toilets" or "coffee" on the road ahead, each with the minutes it adds; tap to add as a stop. Fuel prices where states publish them (NSW FuelCheck, VIC Servo Saver). | Needs its own way of searching along a road, not around a point. Result rows need room for prices. | M |
| Road hazards and closures | Crashes, roadworks, floods, fires and closures on a layer, with a warning when your route crosses one. NSW publishes a free live feed. | The closest free thing to live traffic. Shares one alerts system with cameras and later weather. | M |
| Open anything, share anything | Opens Google Maps links, geo: links and addresses shared from messages. Shared pins become links anyone can open. | Friends will keep sending Google links. The share-link format can't change later without breaking old links. | S–M |
| Public transport | Bus, train, tram and ferry trips with walking legs. [Transitous](https://transitous.org/sources) is free and covers all 8 states and territories. | A trip with several legs needs its own route model and screen. Bolting it onto a car-only design is hard. | M |
| Calm Calendar hand-off | Tap an event's address in Calm Calendar to get directions. Events with a place get a "leave by 2:40" notice. | Both apps need to store locations the same way (place plus address, not free text). | M |
| Report a problem to OpenStreetMap | "Something's wrong here" on any place, or while nudging a pin, files a note so OpenStreetMap gets fixed. Your own fix applies straight away. | Belongs in the place card and pin designs; needs an optional OpenStreetMap sign-in. | S |
| Remember where I parked | Saved when navigation ends or the phone leaves the car's Bluetooth. Add a note or photo ("Level 3, bay 35"); walk back to it; clears when you next drive. | Needs a "trip ended" hook and a permissions decision up front. | S |
| Places you go often | Counts only places you search, navigate to or save, with no background tracking. Feeds the "cache places I go often" wish. | Location history is the biggest privacy and battery decision; the light version keeps a full timeline possible later. | S |
| Map label language | Shows English names abroad where they exist, else the local name. Search matches English and pinyin. | Matters for trips like Chongqing, and affects how city downloads are built. | S |
| Navigation separate from the screens | Route, current turn, "Then" turn and alerts live apart from the screens that draw them. | Makes testing easier and keeps Android Auto possible later. | S |

### Good ideas for later

- Home-screen widgets (Home, Work, "leave in 12 min") and a quick tile for "save parking".
- Weather along the route: rain where you'll be when you get there.
- Sunrise and sunset on the trip card, for driving into the sun or arriving after dark.
- Record your own tracks; import and export GPX files.
- A hiking map style, quieter or flatter bike routes, and elevation profiles.
- Import saved places from Google (Takeout).
- Live location and arrival-time sharing without a big-tech account. Needs a small web service somewhere, so maybe never.
- Routing to the right entrance of large places, "closing soon" warnings, voice search, indoor maps.

### Driver mode (rally-style calls)

Driver mode reads the road ahead like a rally co-driver, so you can keep your eyes on the driving: on a track, motorkhana or khanacross course, or along a route you're navigating.

- **Calls like pace notes:** "10 left in 200", "6 right into 3 left", "long 8 right, don't cut". Each corner gets a number for how sharp it is, worked out from the road's shape. The scale is your choice (1–6 or 1–10).
- **Paced to your speed:** calls come a set number of seconds ahead rather than a set distance, so they speed up as you do. Corners close together are chained ("into", "and").
- **Short and sharp:** fixed short words, rounded distances, no filler. The screen shows the next two calls large.
- **Tracks:** circuits mapped in OpenStreetMap work straight away. For others, drive a slow sighting lap and the app records the line to build notes from.
- **On a course, it asks first:** for a track or a sighting lap, you confirm you're on a closed course before every start.
- **On a navigation route (added 2026-12-19, the user's request):** "driver mode should be able to determine directions from either a sighting lap or from a route that I have set to navigate." Switch on pace notes from the route preview, the navigation screen or Driver mode's "Your route to …".
  - The calls come from the route's road shape, plus its junctions in the same short words: "square left", "keep right", "roundabout, exit 2".
  - Navigation carries on as usual: rerouting, the turn card with street names, the speed ring, camera alerts and arrival. After a reroute, the notes follow the new route without repeating a call.
  - Turn prompts stay as early heads-ups. The pace call replaces the prompt at the turn, and the two never talk over each other.
  - A one-time note says the calls describe the road's shape, not a safe speed, so keep to the limits.

Built 2026-12-19: see ADR 0009 and its amendment for how corners and junctions are graded, the call wording, the timing and how the voices share.

## What it won't do

The gaps compared with Google Maps come from data Google owns:

- **No live traffic.** There's no free source, so routes use typical road speeds. Road hazard and closure feeds (see above) cover the worst cases.
- **No reviews, photos or "busy now".** Places show name, category, address, phone, website and opening hours when the open data has them.
- **Brand-new places may lag.** The open place data refreshes about monthly, so a shop that opened last week may be missing.
- **Satellite is online only, and less sharp than Google's.**
- **No Android Auto for now.** Low priority, since the car (a 2015 Forester) doesn't support it.

## Questions to settle before building

As in the concept: answer in the right-hand column; blanks fall back to the suggested default. The user's answers are quoted as written.

| # | Question | Suggested default | Your answer |
|---|---|---|---|
| Q1 | Which searches has Organic Maps failed on? (names, addresses, categories) | Used to test search services before choosing one | "I can't remember off the top of my head, but it has been a recurring issue and it's been driving me absolutely nuts. So I'll probably just test the app and if it works better, I'll let you know. If it works worse, I'll let you know." |
| Q2 | Which countries besides Australia do you use maps in most? | Australia first; check address coverage for the others | "You should be able to download maps for each city specifically. So I want to be able to download for Melbourne or for Sydney or for, you know, say I go to, I don't know, China, I should be able to download for like Chongqing or if I go to America I should be able to download for Texas or Dallas or Texas isn't a city why about but like for Dallas or for Tennessee or that sort of shit." |
| Q3 | Is a few dollars a month for hosted search and routing OK, if free tiers run out? | Start on free tiers | "I would prefer not to have to pay for anything because that's just extra overhead that I don't want to have to deal with." |
| Q4 | Look: the Meridian style like the other Calm apps? | Yes, with a matching map style | "Yeah, that seems fine." |
| Q5 | Phone only, or also a Mac app for planning trips and sending them to the phone? | Phone only at first | "Phone only." |
| Q6 | Would you ever want an iPhone version? (decides Kotlin/Compose vs Flutter) | No: Kotlin + Jetpack Compose | "No iPhone version would ever be required, at least for the foreseeable future." |
| Q7 | Weather layers beyond rain radar? | Rain radar only | "Y yes, but rain is the first thing we should get working and everything else is just extra for later." |
| Q8 | Breath tests: your own markers only, no shared reports? | Yes | (blank) |
| Q9 | Save the parking spot automatically when the phone disconnects from the car's Bluetooth? | Yes, if the Forester connects over Bluetooth | (blank) |
| Q10 | Places you go often: count only places you search, navigate to or save (no background tracking)? | Yes | (blank) |
| Q11 | Offline routes: try building them on the phone first, with a free cloud build (GitHub Actions) as the fallback? | Yes; test with Melbourne first | (blank) |
| Q12 | Which home state's addresses should always be on the phone? | The state you live in | (blank) |
| Q13 | Any other Aussie search words that fail for you? | Add as you think of them | (blank) |
| Q14 | Mockups: search bar at the bottom (thumb reach) or the top (like Google)? | Bottom, as in the mockups | (blank) |
| Q15 | Mockups: turn card in solid peach (bold in sunlight, same colour as the route) or navy with peach text? | Solid peach, as in the mockups | (blank) |
| Q16 | Mockups: show the "Then" card only when the next turn is close, and the third "after that" line only for quick runs of turns? | Yes; distances tuned on real drives | (blank) |
| Q17 | Mockups: keep the Home / Work / Coffee / Fuel chips above the search bar? | Yes | (blank) |
| Q18 | How important is Android Auto? | Later | "Yeah, I'd agree with later, but it is fairly not important because I drive a Subaru Forester from 2015 so it doesn't have any of those features." |
| Q19 | Name | Calm Maps | (blank) |

## Sources

- [Geoscape G-NAF February 2026 release](https://docs.geoscape.com.au/projects/gnaf_release/en/feb-2026/introduction.html)
- [G-NAF on data.gov.au](https://data.gov.au/data/dataset/geocoded-national-address-file-g-naf)
- [Overture Maps release notes](https://docs.overturemaps.org/blog)
- [Overture addresses guide](https://docs.overturemaps.org/guides/addresses/)
- [Foursquare Open Source Places](https://docs.foursquare.com/data-products/docs/fsq-places-open-source)
- [Ferrostar navigation SDK](https://stadiamaps.github.io/ferrostar/)
- [Stadia Maps pricing](https://stadiamaps.com/pricing/) and [Alidade Satellite](https://docs.stadiamaps.com/map-styles/alidade-satellite)
- [RainViewer API](https://rainviewer.com/api.html) and its [2026 transition notes](https://rainviewer.com/api/transition-faq.html)
- [ferrostar_flutter on pub.dev](https://pub.dev/packages/ferrostar_flutter)
- [NSW speed camera locations](https://data.nsw.gov.au/data/dataset/d1ee41dd-35ce-4ee6-8615-392a0074a83e), [Victoria mobile cameras](https://www.vic.gov.au/mobile-road-safety-cameras), [Queensland mobile camera sites](https://www.data.qld.gov.au/dataset/active-mobile-speed-camera-sites)
- [Organic Maps route-planning discussion](https://www.github.com/orgs/organicmaps/discussions/4178) and [most-requested issues](https://github.com/organicmaps/organicmaps/issues?q=is%3Aissue+is%3Aopen+sort%3Areactions-%2B1-desc)
- [Transitous coverage](https://transitous.org/sources)
- [valhalla-mobile](https://github.com/Rallista/valhalla-mobile) and [Ferrostar route providers](https://stadiamaps.github.io/ferrostar/route-providers.html)
- [Geofabrik extracts](https://download.geofabrik.de/australia-oceania.html), [Geocode.earth data sources](https://geocode.earth/data/)

---

## Decisions

These are settled. They override anything above that disagrees.

### From the questions table

| # | Decision |
|---|---|
| Q1 | No list of failed searches. The user will test the app against Organic Maps and report better or worse; search services are chosen on the concept's merits. |
| Q2 | Downloads are per city or region, anywhere in the world (e.g. Melbourne, Sydney, Chongqing, Dallas, Tennessee). Australia first for address quality; other countries get whatever open address data exists. |
| Q3 | Never pay for anything. Free sources and free plans only; no paid fallback when a free tier runs out. |
| Q4 | Meridian style, with a matching map style. |
| Q5 | Phone only. No Mac app. |
| Q6 | No iPhone version, ever (foreseeable future). Kotlin + Jetpack Compose. |
| Q7 | More weather layers are wanted eventually, but rain radar is the first weather layer and everything else is later. |
| Q18 | Android Auto is unimportant: the car is a 2015 Subaru Forester with no Android Auto. |

### From chat (2026-12-19)

1. **Phone-only, no server.** The Tower idea is vetoed: no Calm server or home server anywhere in Calm Maps. The phone builds city downloads (map, search index, route files) itself. Any Tower mention left in the concept (the diagram caption "phone, Tower and free outside sources") is void.
2. **Never pay for anything** (also Q3).
3. **Kotlin + Jetpack Compose; never an iPhone version** (also Q6).
4. **Android Auto unimportant** (2015 Subaru Forester) (also Q18).
5. **Rain radar is the first weather layer; satellite comes before weather.** Order after the core app: satellite, then rain radar, then other weather.
6. **Breath tests (RBT): personal markers only.** On the phone, fading after a few hours; no shared reports (also settles Q8).
7. **The UI must match the mockups in [`Calm Maps/design/mockups.html`](design/mockups.html) as closely as possible.** This file replaces the concept's `.scratch/calm-maps/mockups/index.html` path.
8. **All mockup defaults in the questions table stand unless the user's answer says otherwise.** So Q14–Q17 are decided: search bar at the bottom; turn card in solid peach; "Then" card only when the next turn is close, with the third "after that" line only for quick runs of turns (distances tuned on real drives); Home / Work / Coffee / Fuel chips above the search bar.
9. **Driver mode (rally-style calls) is a later feature.** Nothing built now; routes keep their full road shape and voice timing stays its own part, so it stays possible.

Also from chat, already in the concept: Australian search words ("servo", "bottle-o" and so on) must work; mobile camera hotspots are a layer that can be switched on and off.

## Open questions

Unanswered in the concept. Each is treated as decided on its suggested default until the user says otherwise.

| # | Question | Default in force |
|---|---|---|
| Q9 | Save the parking spot automatically when the phone leaves the car's Bluetooth? | Yes, if the Forester connects over Bluetooth (still to check whether it does). |
| Q10 | "Places you go often": count only places you search, navigate to or save? | Yes; no background location tracking. |
| Q11 | Offline routes: build on the phone first, free cloud build (GitHub Actions) as the fallback? | Yes; test with Melbourne on the Pixel first. A GitHub Actions build costs nothing and runs nothing at home, so it fits the phone-only and never-pay decisions, but it is only a fallback if the on-phone build fails. |
| Q12 | Which home state's addresses are always on the phone? | Victoria (assumed from the user's examples; confirm). G-NAF VIC is the always-on-phone address set (see the Addendum). |
| Q13 | Other Aussie search words that fail? | Add as the user thinks of them; the built-in list above is the start, and the app learns the user's own words. |
| Q19 | Name | Calm Maps. |

Still to confirm before building (from the concept body, not the questions table): G-NAF licence limits; Esri World Imagery terms (EOX Sentinel-2 as the fallback); how many usual-area roads have a speed limit in OpenStreetMap; real city download sizes (Melbourne and Chongqing first); whether Ferrostar links to on-phone Valhalla.

## Addendum 2026-12-19: time-of-day routing, home state

- **Time of day (user request):**
  - Every route is calculated for the departure time. Valhalla is always given `date_time`, so it uses its time-dependent A* search and applies OSM `:conditional` turn, oneway and access rules, e.g. Melbourne CBD "no right turn 7am–7pm" off Flinders St. Whether Valhalla honours time-limited *turn* restrictions is unconfirmed; test it in the first routing spike.
  - **Hook turns:** OSM has no settled tagging, so the app keeps its own list of signed Melbourne CBD hook-turn intersections. The turn card says "Hook turn: keep left, turn right when the lights change".
  - **Peak hour:** without free traffic data, use built-in time-of-week slowdowns by road type and area (CBD and arterials slower at peak), plus clearway hours from OSM conditional parking tags.
  - **Later:** learn typical speeds from the user's own drives, by time of week, and feed them into Valhalla's predicted-speed slots (2016 five-minute slots per road) when route files are built on the phone.
- **Home state:** Victoria, inferred from the user's Melbourne and Flinders St examples. Confirm when convenient; G-NAF VIC is the always-on-phone address set.
- **Update 2026-12-20:** no state is assumed now. The app works the home state out from your choice, Home's saved place, where the phone is, or your downloaded cities, and you can change it in Layers → Driving data (ADR 0005 amendment 2026-12-20 (3)).
