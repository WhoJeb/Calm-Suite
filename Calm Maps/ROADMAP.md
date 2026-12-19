# Calm Maps roadmap

What's built, what's being built now, and what comes after. Updated 2026-12-19.
The full design is in [spec.md](spec.md); the decisions are in `docs/adr/0003`–`0008`.

## Built (in the app on the Pixel now)

### Groundwork
- Concept, spec, glossary terms and six ADRs (runs on the phone, the Android stack, city downloads, search, routing, driving data).
- Mockups kept in the repo as the reference the app must match.

### Logic, all covered by tests (over 300)
- **Trips:** stops you can add, remove, reorder and reverse.
- **Then card:** shows the next turn when it comes soon after, chains up to two, and stays until you pass it.
- **Spoken lines:** "In 300 metres, turn right onto King Street, then immediately turn left…", with street names spelled out.
- **Hook turns:** three Melbourne CBD seed spots (positions not yet checked).
- **Peak hour:** slowdown factors for main roads and the CBD on weekday peaks.
- **Search:**
  - Reads addresses like "3/12 smith st" and "12 smth newt".
  - Australian words: servo, bottle-o, Maccas, op shop and more.
  - Typo tolerance, ranking, merging duplicates, and the result lines (street, suburb, state, postcode, distance, direction).
  - Closest house on the street when the exact number isn't listed.
  - Opening hours.
- **Links:** opens Google Maps, OpenStreetMap, Apple Maps and `geo:` links, coordinates, and addresses pasted from messages. Builds share links anyone can open.
- **Driving:**
  - Speed ring states.
  - School-zone hours: Victoria's with term dates and public holidays for 2026–27; NSW, QLD and WA hours.
  - Average-speed zone tracking.
  - "Camera 400 m · 60" alerts ahead on a route.
  - Camera list readers for NSW, QLD and ACT.
  - Breath-test markers that fade over 4 hours.
  - When each state's list is due for a refresh.

### Screens, matching the mockups, dark and light
- **Home:** search bar, quick chips, suburb pill, Layers and Locate (Locate moves the map to you).
- **Search:** results update on every keystroke; the group header notes when distances are from the map centre.
- **Place card:** Directions, Save (not wired yet), Share, Call, Web, opening hours, Suggest a fix (OpenStreetMap note).
- **Dropped pin:** long-press to drop, drag to fine-tune, address under the pin, coordinates copy.
- **Route preview:** stops, car/walk/bike, up to 3 routes, Avoid tolls and Avoid motorways, Leave later.
- **Navigation:** Turn card, Then card, lanes, speed ring, camera chip, arrival strip, mute, plus a demo drive.
- **Layers:** Simple or Satellite; driving layers; weather marked "later". Switches are remembered.
- **Saved lists:** coloured lists with places.

### Map
- **Meridian map style,** dark and light, with Inter labels, loaded online from the free Protomaps map file.
- **Satellite** from Esri (personal use).
- **Places on the map** ready for cameras, mobile camera hotspots, hazards and breath-test markers.
- **Pins** drawn like the mockups.

### Online routing
- Uses the free FOSSGIS routing service with the departure time. It is built but was not yet the default in the first install.

## Built in the second round (on the Pixel, not yet tried on a real drive)
- **Location and real directions:**
  - Your GPS position on the map.
  - Real online routes from where you are, using the time you leave.
  - Real speed limits for the ring on your route.
- **Live navigation:**
  - The map follows you, turned to face your direction and tilted.
  - Spoken directions in Australian English.
  - An ongoing notification so guidance keeps running with the screen off.
  - Rerouting when you go off route.
- **Saved places that stay:**
  - Saved on the phone; Save to a list, New list, labels and notes; rename, move and delete.
  - Set Home and Work.
  - Saved pins on the map; tapping one opens its card.
  - The app starts empty (no sample pins).
- **Real search:**
  - Online search (Photon) mixed with your own places, plus the address under a dropped pin.
  - Recents.
  - Saved places only when offline.
- **Rough edges:**
  - Opening a place moves the map to it and highlights its pin.
  - Search no longer fills in "12 smith st".
  - The demo drive's numbers agree with each other.
  - Duplicate icons are tidied into one set.
- **Live camera lists:**
  - VIC, NSW, SA, WA (personal use) and ACT. QLD's server refused downloads on 2026-12-19. TAS and NT block automated downloads.
  - Checked once a day, keeping the last good copy.
  - Drawn on the map layers; tap a camera for details.
- **Breath-test markers:** one tap to drop "RBT here"; fades over 4 hours and never leaves the phone.
- **Driving data settings:** each state on/off, last updated, Update now, and the source and licence.

## Known gaps found on the phone
- **Address search is thin online:** "12 smith st fitzroy" found only "8-12 Little Smith St". OpenStreetMap is missing many house numbers. Victoria's official address list (G-NAF) in the next update is the fix.
- **"Servo" and other categories find few results online:** after a fix they stay local, but only places named like the category match. The on-phone search index from city downloads is the fix.
- **The map opens on Newtown, Sydney** until location is allowed.
- **Road hazards:** waiting on a free API key, which only the user can register for.

## Next updates
- **Offline city downloads:** Melbourne, Sydney, Chongqing, Dallas and Tennessee (or any area).
  - Map, search index, places and route files, built on the phone.
  - Victoria's official address list (G-NAF) on the phone for exact address search.
  - A downloads screen with sizes and updates.
- **The Melbourne test (PASSED 2026-12-19: 91 s on the Pixel; in-app offline routing now being built):**
  - Building route files on the Pixel. It decides whether routing works offline; the fallback is a free GitHub build.
  - Checks for time-limited turn bans (e.g. no right turn off Flinders St by day).
- **Mobile camera sites:** matching the street-and-suburb sites to actual roads, so they draw on the map. Needs city downloads.
- **Caching:** keeping places and areas you use often on the phone.
- **Teaching search new words:** when a search fails, teach it the word ("servo with a toilet" style).
- **Opening shared links:** shared Google Maps links and addresses open in Calm Maps. The parsing is done; it needs to be wired into the app.
- **Sharing pins with their name.**
- **Trips:**
  - Polishing multi-stop trips: drag to reorder, distance between stops, save the trip, get it back after backing out.
  - Turning a saved list into a trip.
- **Search along the route:** petrol, toilets or coffee ahead, with minutes added; fuel prices where states publish them.
- **Road hazards and closures layer,** depending on a free feed.
- **Remember where I parked:** when navigation ends, or the phone leaves the car's Bluetooth.
- **Calm Calendar hand-off:** tap an event's address to get directions, plus "leave by" notices.
- **Report a problem to OpenStreetMap** from any place or pin.
- **Label language:** English names abroad (useful for Chongqing).
- **Accuracy fixes:**
  - Check the hook-turn positions.
  - Camera alerts that know your direction of travel.
  - Lane advice that suits the next turn too.
  - School term dates for NSW, QLD and WA, and Victoria 2028.
  - Peak-hour slowdowns on back streets and holidays.

## Later features
- **Rain radar** (RainViewer), then more weather, and weather along the route.
- **Public transport:** bus, train, tram and ferry, through Transitous.
- **Driver mode:** rally-style calls ("10 left in 200") paced to your speed, for track days, motorkhana and khanacross.
- **Learning speeds from your own drives** (depends on the Melbourne test).
- **Home-screen widgets** (Home, Work, "leave in 12 min") and a quick "save parking" tile.
- **Sunrise and sunset** on the trip card.
- **Tracks and outdoors:**
  - Record your own tracks; GPX import and export.
  - Hiking style, bike routes, elevation profiles.
- **Import saved places from Google** (Takeout).
- **Smaller extras:** right entrances to large places, "closing soon" warnings, voice search.
- **Android Auto:** low priority.

## Won't do
- Live traffic from big-tech sources, paid services, iPhone, or a server in the middle. Everything runs on the phone.
