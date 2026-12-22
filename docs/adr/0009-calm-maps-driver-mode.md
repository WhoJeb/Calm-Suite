# ADR 0009: Calm Maps Driver mode grades corners from the course's shape, calls them a set time ahead, and runs only on closed courses from OpenStreetMap or a sighting lap

Status: accepted, 2026-12-19; amended 2026-12-19 (pace notes on navigation routes; see the end)
Context: Calm Maps (spec `Calm Maps/spec.md` "Later: Driver mode (rally-style calls)", ROADMAP "Later features"; terms as in GLOSSARY "Maps": Driver mode, Pace note, Sighting lap). Builds on ADR 0004 (`:core` / `:app`, drives in a foreground service), ADR 0007 decision 8 (voice timing is its own part, so Driver mode can replace it) and ADR 0008 (rules as pure `:core` functions tested without a phone).

## Context

The user asked for Driver mode: for track days, motorkhana and khanacross, the phone reads the road ahead like a rally co-driver. The approved concept says:

- **Pace-note calls**: "10 left in 200", "6 right into 3 left", "long 8 right, don't cut".
- **Each corner gets a number** for how sharp it is, from the road's shape. The scale is the user's choice: 1–6 or 1–10.
- **Calls come a set number of seconds ahead**, not a set distance, so they come sooner the faster you go. Corners close together are chained with "into" and "and".
- **Short fixed words, rounded distances, no filler.** The screen shows the next two calls large.
- **Circuits mapped in OpenStreetMap work straight away.** Elsewhere, a slow sighting lap records the line to build notes from.
- **Closed courses only**, confirmed before starting.

The constraints are the same as the rest of the app: no server and nothing paid (ADR 0003); rules must be testable without a phone, a car or a track; and the phone has to keep calling with the screen off, like navigation does. Pace notes also have two safety needs of their own. A call that comes after the corner is worse than no call. A call said twice reads as a second corner.

We need to decide:

- how sharp a corner is, and how that becomes a number;
- what the calls say and how corners are chained;
- when each call is spoken;
- where courses come from, and how a lap is counted;
- how "closed courses only" is enforced;
- how the screen, the voice and the service behave.

## Options considered

| Option | Why not / why |
| --- | --- |
| Driver mode on the route to a destination (public roads) | **Rejected.** The spec says closed courses only. Calls on public roads would invite driving at the limit of grip among traffic. Routes keep their full shape, so this stays technically possible, but it isn't offered. |
| **A circuit from OpenStreetMap (`highway=raceway`, motor-sport `leisure=track`) within about 50 km, fetched from Overpass** | **Chosen** as the first source. Tracks are well mapped (Sandown's three named ways join into a 3.15 km loop), and the raceway's `oneway` gives the driving direction. |
| The same circuits read from a downloaded city's OpenStreetMap file | **Deferred.** The raw `.osm.pbf` is deleted once a city download is built (`data/offline`), so reading circuits from it needs a hook in the city build. Not worth it yet: Overpass is called once per course, and the course is then saved on the phone. |
| **A sighting lap: drive the course slowly once while the phone records the line** | **Chosen** for motorkhana and khanacross courses (cones in a paddock, never mapped) and for unmapped tracks. Recorded courses are saved and can be driven again. |
| Corner grade from the speed the car actually took it at | Rejected: grades would change with the driver and the car, and a sighting lap is driven slowly on purpose. |
| Corner grade from the turn angle alone | Rejected: a 90° corner can be a hairpin-tight square left or a fast sweeper. Angle decides "long", not the number. |
| **Grade from the corner's tightest radius (curvature over a window of the course's shape), with fixed radius thresholds** | **Chosen.** Same course, same notes, whatever the speed. Testable on synthetic arcs of known radius. |
| Calls at fixed distances before each corner (like navigation's 500 m and 200 m) | Rejected: the spec wants calls paced to speed. At 160 km/h a 100 m call comes 2 s before the corner, too late. |
| **Calls a set time ahead (speed × lead time), never closer than a minimum distance** | **Chosen.** |
| Show and say the full note list up front (as rally co-drivers read from a book) | Rejected: the screen shows two calls and the voice says each once, which is all a driver can take in. |

## Decision

1. **Corner severity from the shape.**
   - The course polyline is projected to flat metres around its middle (fine over a few kilometres), resampled every 2 m and its heading smoothed with a Gaussian of σ 6 m (10 m for a recorded sighting lap, whose GPS points are rougher). Curvature is the rate of change of the smoothed heading.
   - **A corner** is a stretch where curvature stays above 1/350 m⁻¹ (radius under 350 m) in one direction. Stretches in the same direction with less than about 30 m of straight between them are one corner. Corners turning less than 15° in total are dropped as noise.
   - **The corner's radius** is the tightest radius on it.
   - **The grade** comes from that radius alone, with fixed thresholds. It doesn't depend on speed, car or driver. **1 is the tightest**, and the top number is the fastest, as rally notes count:
     - **1–6:** under 20 m → 1, 35 → 2, 60 → 3, 100 → 4, 150 → 5, else 6.
     - **1–10:** under 12 m → 1, 20 → 2, 30 → 3, 45 → 4, 65 → 5, 90 → 6, 125 → 7, 175 → 8, 250 → 9, else 10.
   - The thresholds are constants in `:core`, to tune after the first track day.
   - **Modifiers**, also from the shape:
     - **long**: the corner turns 100° or more.
     - **tightens** or **opens**: the last third of the corner is at least 1.6 times as tight, or as open, as the first third.
     - **don't cut**: another part of the course lies within 15 m inside the apex, and is more than 60 m away along the course. Typical of a cone course folded into a paddock, where cutting the corner hits the next section.

2. **The call grammar.** A **pace note** is one call. It holds one corner, or up to three chained corners:
   - **The parts**, in order: `[long] <grade> <left|right> [tightens|opens] [don't cut]`.
   - **Chaining:** the next corner starts within 30 m of this one ending → "into". Within 80 m → "and". Further → a new note. Three corners at most per note. The gaps are measured between the smoothed corners, which reach about 10 m into each straight, so about 50 m and 100 m of real straight.
   - **The distance**, "in 200", is added only when the call is spoken. It is the distance to the note's first corner at that moment, rounded: under 100 m it isn't said, up to 250 m to the nearest 50, beyond that to the nearest 100. The note's text stays fixed for the screen; the live distance shows beside it.
   - **A point-to-point course** ends with a "finish" note.
   - **The word list is fixed:** the numbers, left, right, long, tightens, opens, don't cut, into, and, in, finish. No filler, no street names.

3. **Timing.**
   - **When a call is due:** its first corner is within `max(speed × 4 s, 40 m)` ahead. The 40 m minimum keeps calls in time at walking pace.
   - **Never late:** a note whose first corner the car has already reached is skipped, never said.
   - **Never twice:** the caller remembers the furthest note it has said. On a circuit, positions count laps as well (lap × length + distance along), so a corner is said once per lap.
   - **Merging:** a note that would fall due within 2 s of one being said is said in the same breath ("6 right into 3 left, and 4 left"), at most two notes per utterance. Each new utterance cuts off the last, as navigation's voice does.
   - **Where the car is on the course:** a course tracker projects each fix onto the course. It looks just behind and ahead of the last position first, so a course that crosses itself or passes close by doesn't jump. It searches the whole course again only after losing the car for 40 m to the side.
   - All of this is pure `:core` (`core/drivermode`), with position, speed and time passed in.

4. **Laps.**
   - **On a circuit** (a closed course), a lap is counted when the tracked position wraps past the start line going forward, after at least half a lap of travel. Lap times come from the fix times; the screen shows the lap number, the current lap time and the best lap.
   - **The start line** is the start of the OpenStreetMap way chain, or where the sighting lap began.
   - **A sighting lap closes on its own** when the car comes back within 25 m of where it started, heading within 45° of the start heading, after at least 300 m and 30 s. Otherwise the driver taps Finish, and the course is saved as point-to-point.
   - Recorded points closer than 3 m together are dropped, and so are fixes less accurate than 25 m.

5. **Where courses come from.**
   - **(a) No public-road courses.** Driver mode never runs on a navigation route.
   - **(b) OpenStreetMap circuits within 50 km.** One Overpass call when the course picker opens: `highway=raceway` and `leisure=track` with a motor sport (`motor`, `karting`, `motocross`), sent with the app's `CalmMaps/0.1` User-Agent. The only personal data in the call is the position, rounded to 0.01° (about 1 km).
     - Ways that are disused, pit lanes, or for other sports (bmx, rc_car, running, cycling) are left out.
     - The rest are joined end to end into courses. Joining prefers ways with the same name and follows `oneway` direction. Where three or more way ends meet, it takes the straightest way on. A chain that comes back to its start is a circuit.
     - Courses shorter than 200 m are dropped.
     - Parsing and joining are pure `:core`, tested on Sandown's real ways.
   - **(c) Recorded sighting laps,** saved as courses.
   - **Saving:** a picked OpenStreetMap course is saved too, so the track works later with no signal. Saved courses are small JSON files on the phone (`files/drivermode/courses/`), not Room tables: they are written once, read whole, and never queried.

6. **Closed courses only.**
   - Every start, whether driving a course or recording a sighting lap, goes through a confirmation sheet. The driver ticks "I'm on a closed course: a track day, motorkhana or khanacross, not a public road". Until it is ticked, Start stays disabled.
   - The tick is not remembered: it is asked every time.
   - The app can't verify where it is. The confirmation and the source rule (no public-road courses) are the safeguard.

7. **Screen, voice and service.**
   - **The screen** (mockup "10 · Driver mode") shows the next two calls large: the first on the peach card, with its live distance, and the second on the dark card under it. The course is drawn on the map, following the car. Small details sit in the bottom strip: speed, lap and lap time, and the best lap. The strip also has End and mute.
   - **The screen stays on** while Driver mode is in front.
   - **The voice** is navigation's (`VoiceGuide`: Android TextToSpeech in Australian English). It runs at 1.25× speed so short calls stay short, with the same `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE` attributes and transient, may-duck audio focus. Music dips under a call instead of stopping.
   - **The foreground service:** a separate `DriverModeService`, typed `location`, with an ongoing notification ("Lap 3 · 1:42.3") and an End action. It runs with the screen off, as `NavigationService` does for drives. It is its own service, not `NavigationService` reused, because that one is built around a trip's turn-by-turn frames.
   - **One at a time:** starting Driver mode ends any navigation drive, and the other way round.
   - **The entry point:** a "Driver mode" row in the Layers sheet's Driving group, under "Driving data". It is out of the way of everyday use, and beside the other driving settings.
   - **The 1–6 or 1–10 scale** is chosen on the course picker and remembered.

## Consequences

- **Grades come from mapped or recorded shapes, not the real road.**
  - A coarsely mapped corner (one sharp vertex) reads tighter than it is, because smoothing turns a kink into a radius of about σ / angle.
  - A sighting lap driven wide or tight shifts its grades.
  - The thresholds and σ will need tuning after the first real track day. They are named constants with tests round them.
- **Notes say nothing about crests, surface, cones or hazards.** "Don't cut" comes only from geometry. A driver who needs more should still walk the course.
- **Overpass is a free public service.** It was at capacity when this ADR was written. When it fails, the picker says so and offers recorded courses and "Record a sighting lap". Saved courses never need it again.
- **Lap times are only as good as 1 Hz GPS.** About ±0.5 s; good for "am I improving", not for timing a race.
- **The confirmation can't stop misuse on public roads.** It makes the intended use explicit every time, and no public-road course source exists.
- **Not yet tested:** the course tracker and caller run the same way on a phone as in tests, but the real lead time (4 s), speech rate and grade thresholds are untried in a car.

## Amendment 2026-12-19: pace notes on navigation routes

The user reversed decision 5(a): "driver mode should be able to determine directions from either a sighting lap or from a route that I have set to navigate. So if I set a route from a point to another point, it'll just pick the road route and give me rally directions based on that." So a navigation route is now a source of calls. The user chose this. The app notes the risk once and doesn't block it.

**What changes.**

1. **Calls from the route.**
   - **Bends** are found on the route's full Valhalla shape (online or offline), as on a course (decision 1). The one difference is smoothing: σ is 10 m, as for a recorded lap. Roads are mapped with sparser points than circuits; a Black Spur bend is a few points 20–40 m apart. At 6 m, one bend reads as a string of kinks ("4 left and 4 left and 4 left").
   - **Junction turns** come from the route's manoeuvres. They are called in the same short words, graded by how far the road turns rather than by a radius. The turn is measured on the shape, 30 m either side of the manoeuvre:
     - **keep:** under 40°. Forks and ramps are always keep, on the side the router gives.
     - **easy:** 40–75°.
     - **square:** 75–115°.
     - **acute:** 115–150°.
     - **hairpin:** 150° and over.
     - **roundabout, exit N** and **U-turn**, from the router.
     - Turning onto another road that carries straight on, or a road that only changes name, isn't called.
   - **A bend at a junction is the junction.** A bend whose tightest point is within 25 m of the turn is dropped. A keep takes the place only of a swerve under 40°, so a ramp's loop after it is still called.
   - **The rest is unchanged:** grammar, chaining, distances and timing (decisions 2 and 3). For example, "square left into 3 right", "roundabout in 200, exit 2", "keep right". There is no "finish": the drive says when you've arrived.
   - **Tested on two real routes.** On the Melbourne CBD fixture every turn is called where the router puts it. Five are square; Victoria St, at about 60°, is "easy left". On the Black Spur (Healesville to Narbethong, 22.7 km), the five town turns are junctions, and 30–60 graded bends follow, none tighter than 2 on 1–6.
2. **Alongside navigation, not instead of it.** On a road route the normal drive (`ActiveDrive`) keeps running: rerouting, the turn card, the speed ring, camera alerts, stops and arrival. Pace notes are an extra voice layer (`RoutePacing`), fed by the drive's fixes and its current route.
   - **On a reroute,** the notes are rebuilt from the new route, and the car is found on it from its last fix. A call already said for a corner still ahead isn't said again; the new route often shares the road just ahead. This is pure `:core` (`RoutePace.rerouted`).
   - **Decision 7's "one at a time" now applies to courses only.** Starting Driver mode on a course still ends a navigation drive, and starting a drive still ends Driver mode on a course. Pace notes on a road route ride along with the drive and end with it.
3. **One voice: the merge rule** (`:core` `VoiceMerge`).
   - **Pace calls replace the turn prompt at the turn.** A turn prompt is said only as a heads-up: while the turn is at least 10 s away, and at least 150 m. That keeps the 1 km and 500 m prompts on fast roads and the 200 m prompt in town. The last prompt (200 m on fast roads, 50 m in town) is dropped, because the pace call ("square left") says it about 4 s out. Street names stay on the turn card.
   - **A pace call is never late or cut off.** It cuts a turn heads-up short, but it waits for another call, or a stop or arrival line, to finish.
   - **Everything else waits its turn** behind whatever is being said. Lines are queued, not flushed, so nothing talks over anything.
   - **Rates:** pace calls go at Driver mode's 1.25×, and turn prompts at the normal rate, on the same voice.
   - With pace notes off, the drive speaks exactly as before.
4. **Turning it on** (mockup "13 · Pace notes on a route"):
   - **(a)** A wheel button beside Start on the route preview (driving only).
   - **(b)** A wheel button above mute on the navigation screen. While pace notes are on, a slim pill under the turn card shows the next call, its distance and the call after.
   - **(c)** In Driver mode's course picker, under "On the road": "Your route to X" when a drive is going or one is being planned. It turns pace notes on and opens navigation, which starts the drive if it isn't going yet.
   - Pace notes stay on until the drive ends. They use the scale chosen in Driver mode.
5. **Confirmation.** The closed-course tick (decision 6) stays for circuits and sighting laps. For road routes it is replaced by a one-time note, shown the first time pace notes are switched on: "Calls describe the road's shape, not a safe speed. Keep to the limits; the speed ring and camera alerts carry on as usual." Tapping "Got it" dismisses it, and pace notes are already on behind it.

**Consequences.**
- **The road grades are untested in a car.** The 10 m smoothing comes from comparing σ 6, 10, 15 and 20 m on the Black Spur shape, not from driving it. Junction angles come from mapped geometry, so a slip lane can read easier than the turn feels.
- **The 40 m and 4 s lead is short for a town junction you need to get into a lane for.** That's why the 200 m heads-up stays.
- **Long routes are measured flat round their middle.** Over a few hundred kilometres the flat projection drifts a few percent. Grades and distances are a little off, but matching stays consistent, because fixes use the same projection.
- **Restarting a drive** (adding a stop along the way, or the debug demo swap) builds the notes afresh, so a call just said may be said again.

## Amendment 2026-12-20: Back doesn't end a run

Back used to end a run on a course, and during a sighting lap it threw the lap away. A stray swipe on a mounted phone did either.

- **On a course**, Back asks "End the drive?", as navigation does (ADR 0007 amendment 2026-12-20). "Keep driving" is the default and the big button.
- **During a sighting lap**, Back asks "Stop the lap?". "Keep recording" is the default. "Stop" throws the lap away, as End does.
- The calls, the voice and the recording carry on while the question shows. Back again, or no answer in 10 seconds, keeps going. End and Finish on the screen work as before.

## Amendment 2026-12-20 (2): tracks near you, without a fix

The picker said "Allow location to find tracks near you." whenever no fix came within 8 s, even with location allowed, and it never tried again.

- **No permission:** the note says "Allow location to find tracks near you." with an **Allow** button, the same system prompt as elsewhere.
- **Allowed but no fix yet:** the note says "Finding where you are…". The picker keeps trying until a fix comes, then looks for tracks.
- Saved courses and "Record a sighting lap" work as before in both cases.

## Amendment 2026-12-20 (3): racing line

The user asked for a racing-game style racing line over Driver mode's courses, so the map looks like a racetrack.

- **Closed courses only.** The line is drawn on Driver mode courses: OpenStreetMap circuits and sighting laps. It is never drawn on a road route with pace notes, because the line crosses the road's centre line by design.
- **A 10 m track.** OpenStreetMap gives no track width, and a sighting lap records one line, so the track is assumed 5 m either side of the course. The line keeps 1.2 m inside each edge, for the car's half width.
- **What's drawn:** the line, the two track edges, and red and white kerbs on the inside edge 15 m either side of each corner's apex. A corner here is a stretch of line tighter than 150 m radius, turning at least 15°.
- **The colours** say what to do: red is brake, orange is corner (a lift, or balancing the throttle at the grip limit), cyan is throttle. They are a guide for an ordinary road car (7 m/s² of grip, 6 braking, 2.5 accelerating, top speed 55 m/s), not a speed to drive at.
- **Worked out on the phone** (pure `:core`, `RacingLines`):
  - The course is resampled every 4 m and its centreline smoothed (σ 3 m; 5 m for a sighting lap).
  - The line is the one that bends least within the track. Each point moves sideways to where it bends its neighbours least, coarse to fine, so the line runs wide, clips the apex and runs wide again. A point-to-point course starts and ends in the middle.
  - Speeds come from the line's curvature, then a backward pass for braking and a forward pass for acceleration. A circuit is worked over three laps, so the speed carries over the start line.
  - Phases shorter than 8 m join their neighbour, so the colours don't flicker.
  - A 6 km circuit takes about 10 ms on a laptop.

**Consequences.**
- **Real tracks vary in width,** and some corners are wider or narrower than 10 m. The line is right in shape, not to the metre.
- **Recorded laps are noisier.** Smoothing takes off most GPS jitter, but a lap driven off-line shifts the track with it.
- **A corner tighter than the half width** (a mapped kink, or a cone turn) makes the inside edge fold over itself on the map.
