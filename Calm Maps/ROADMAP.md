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
  - SA's fixed and red-light cameras come from OpenStreetMap (165 on 2026-12-20, 134 of them in Adelaide), since SA Police's own list is behind a bot check. See ADR 0008's amendment of 2026-12-20.
  - Checked once a day, keeping the last good copy.
  - Drawn on the map layers; tap a camera for details.
- **Breath-test markers:** one tap to drop "RBT here"; fades over 4 hours and never leaves the phone.
- **Driving data settings:** each state on/off, last updated, Update now, and the source and licence.

## Built in the third round (the approved updates 1–10 and 12)
- **City downloads:**
  - The map is extracted on the phone; inner Melbourne to zoom 15 came to 3.7 MB, and Melbourne metro is about 98 MB.
  - Each download gets a search index of the city's places and street lines.
  - Victoria's addresses (G-NAF, 4.4 million) are an optional download of about 475 MB.
  - An Offline maps screen and a Credits page.
- **Offline routing:**
  - On-phone Valhalla 3.9.3: route files are built per city in a separate process, on Wi-Fi while charging, and used whenever every stop is inside one downloaded city.
  - Timed turn bans work offline.
- **Shared links:** Google, OSM, Apple and `geo:` links open in the app, and shared pins keep their name.
- **Multi-stop trips:** pick stops from search, drag to reorder, save, resume, and turn a list into a trip.
- **Remember where I parked:** saved at the end of a drive, or optionally when the car's Bluetooth disconnects, with a note and a photo.
- **Teach search new words:** "Tell me what you meant", plus a "Your words" list.
- **Search along the route:** servo, toilets, coffee or food ahead, with minutes added. No fuel prices: the free feeds need keys.
- **Accuracy fixes:**
  - Camera alerts know your direction of travel.
  - Hook-turn positions corrected, with three more sites.
  - Lane advice for chained turns.
  - School terms for NSW, QLD and WA, and Victoria 2028.
  - Peak-hour slowdowns on back streets, and holidays treated as quiet days.
- **Mobile camera sites drawn on the roads:** 97.6% of the Melbourne sites in a downloaded area are matched.
- **Rain radar:** RainViewer, the past 2 hours with playback, and a "Rain nearby" chip.
- **Small extras:** English labels abroad, and reporting map problems to OpenStreetMap as anonymous notes.

## Built in the fourth round (2026-12-19)
- **Driver mode:** rally-style pace notes ("6 right into 3 left") timed to your speed, for closed courses only.
  - Courses: OpenStreetMap circuits within 50 km, or a sighting lap you record.
  - Opened from Layers → Driving. See ADR 0009.
- **Pace notes on navigation routes** (the user's follow-up): the same calls along a route you're navigating, with junction turns ("square left", "keep right") and rerouting kept. Switch it on from the route preview, navigation, or Driver mode's "Your route to …". See ADR 0009's amendment.
- **Voice search:** the mic on Home and Search. It uses the phone's own recogniser if there is one, otherwise a free on-phone engine (Vosk, a 41 MB one-time download). Spoken addresses become typed ones ("3/12 smith st").
- **Offline maps:**
  - Suggested places from where you are and the places you use, replacing the fixed city list.
  - The search box has its own card.
  - Each download turns on its states' camera lists, and from 2026-12-20 fetches them as part of the download: every list, SA's fixed cameras and SA's camera use, on the download's own network rule.
  - From 2026-12-20, maps are cut from the newest Protomaps build. Update re-downloads the map only when a build at least 30 days newer is out; otherwise it refreshes just the parts with newer data. "Build routes now" and "Use mobile data for this one" sit on the city's row. See ADR 0005's second amendment of 2026-12-20.
- **Mobile camera alerts switch** in Driving data.
- **Compass button** on Home when the map is turned. The map library's own compass, hidden under the status bar, is gone.
- **Offline routing confirmed on the Pixel:** Melbourne's route files built on the phone, and trips are answered from them.

## Built 2026-12-20: the voice
- **Calm voice:** a natural British English voice made on the phone (Piper through sherpa-onnx), a one-time 67 MB download from Layers → Driving → Voice. Three voices: Cori, Alba, a Northern English man. The phone's voice stays as the other choice and the fallback. See ADR 0010.
- **Voice levels** instead of mute: All, Important, Off, on the voice button and in the Voice screen.

## Built 2026-12-20: Nitro look and the racetrack
- **Nitro**, a street-racing look, is now the default. It has a black map, a neon route, angled corners and condensed italic type, in three colourways: Nitro (orange + cyan), Underglow (pink + violet) and Volt (lime + cyan). Meridian is one tap away in Layers → Look. Nitro also has "Glow and speed lines" and "Chase-cam while driving" (the map tilts to 60°). See ADR 0011.
- **Racetrack in Driver mode:** a course shows as a 10 m track with white edges, kerbs on the inside of corners, apex dots and a racing line coloured brake / corner / throttle. It is worked out on the phone (minimum curvature, then a road-car speed guide). Closed courses only: never on road routes with pace notes. See ADR 0009 amendment (3).

## Built 2026-12-22: after the first real drives
- **Online or downloaded:** every Australian address is searchable online, so the state address download is only for no signal. The download card offers "Use online".
- **Avoid right turns** (and U-turns) by going around the block, on by default. See ADR 0007's amendment of 2026-12-22.
- **Pulled over:** stopping at a servo routes you on from the servo.
- **Speed ring** no longer jumps while parked.
- Not yet tried on the Pixel or on a drive.

## Known gaps
- **School zones aren't used by the speed ring yet,** though term dates are built in.
- **Peak-hour slowdowns use Victoria's holidays** in every state.
- **Voice search:** the on-phone engine doesn't know some Australian names (Chadstone, Bunnings, Toorak, Frankston, Glenelg, Maccas).
- **Driver mode:**
  - It can't delete a saved course or reverse a circuit.
  - It can't read circuits from a downloaded city.
  - The call timing (4 s ahead) and corner grades need trying on a track. So does the racing line: it assumes a 10 m wide track and a road car's grip, and OSM's centrelines on kart and motocross tracks can be rough.
  - On the road, the 10 m smoothing and the junction angles are untried in a car. So is how the turn prompts and pace calls share the voice.
- **Nitro:** the mockups' speed streaks and striped turn card aren't drawn yet. The type is the phone's Roboto Condensed rather than the mockups' Saira.
- **SA fixed cameras** are only as current as OpenStreetMap. The free Overpass service is sometimes busy, and then the last copy stays.
- **Road hazards:** waiting on a free API key, which only the user can register for. Left out for now.
- **Fuel prices:** VIC Servo Saver and NSW FuelCheck both need keys.
- **Hook turns:** there's no official list, and only 6 of about 49 are known.
- **Joined route areas:** neighbouring downloads aren't yet joined into one route area, so a trip between two cities goes online.
- **Not yet tried on a real drive:** live navigation, voice, parking, and Bluetooth.
- **Calm voice untried on the Pixel:** how quickly lines start, how it sounds over road noise, and that it runs under GrapheneOS's memory protections. If it crashes, the phone's voice takes over until the next app update.

## Not approved (2026-12-19)
- **Calm Calendar hand-off.**

## Later features
- **More weather,** and weather along the route.
- **Public transport:** bus, train, tram and ferry, through Transitous.
- **Learning speeds from your own drives** (depends on the Melbourne test).
- **Home-screen widgets** (Home, Work, "leave in 12 min") and a quick "save parking" tile.
- **Sunrise and sunset** on the trip card.
- **Tracks and outdoors:**
  - Record your own tracks; GPX import and export.
  - Hiking style, bike routes, elevation profiles.
- **Import saved places from Google** (Takeout).
- **Smaller extras:** right entrances to large places, "closing soon" warnings.
- **Android Auto:** low priority.

## Won't do
- Live traffic from big-tech sources, paid services, iPhone, or a server in the middle. Everything runs on the phone.
