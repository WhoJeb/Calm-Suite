# Glossary

Domain words used across Project Calm (Calm Calendar first). Code, tests, issues and docs use these names.

## Calendar

**Calendar** — A named, coloured collection of events with a glyph (● ■ ▲ ◆ ○ □) that identifies it even in grayscale. Can be hidden from view.
_Avoid_: account, feed.

**Label** — A global tag any event in any calendar can carry.
_Avoid_: category, tag (in code).

**Event** — What the user creates: a one-off event or a series. Stored as one row in `events`.
_Avoid_: appointment, item, entry.

**Series** — An event with a repeat rule (RFC 5545 `RRULE`). Its start is the first occurrence.
_Avoid_: recurring event (in code), master.

**Occurrence** — One concrete appearance of an event in time. A one-off event has exactly one; a series has one per date its rule generates.
_Avoid_: instance (except `recurrence::Instance`), appearance.

**Recurrence id** — Names one occurrence of a series by its *nominal* original start (the wall-clock value the rule generated, even if a DST gap shifted the shown time), in the series' start format.
_Avoid_: occurrence date, original start (alone).

**Override** — A stored change to one occurrence ("this event"), keyed by its recurrence id. Holds only the changed fields; everything else is inherited from the series. An override whose recurrence id the rule no longer generates is an *orphan* and is removed (or ignored), unless *detached*.
_Avoid_: exception (for overrides), detached instance.

**Exdate** — A recurrence id the series skips (a deleted occurrence).
_Avoid_: exception (for exdates), skip date.

**Scope** — Which occurrences an edit or delete applies to: **this** (one occurrence: an override or exdate), **following** (this and later ones: the series is split here), **all** (the whole series).
_Avoid_: mode, range.

**Event time** — How a time is stored: a timed event uses local *wall-clock* time plus an IANA zone (`2027-03-22T09:00:00`, `Europe/London`); an all-day event uses dates only with an *exclusive* end. Durations are wall-clock.
_Avoid_: timestamp, local time (alone).

## Sync

**Mutation** — One change to one row (insert, update with a patch of changed fields, or delete) based on a known row version. Applied only by `mutation.rs`.
_Avoid_: operation, write, command.

**Outbox** — Table of local mutations waiting to be sent to the server, one row per changed row, holding the changed-field patch and base version.
_Avoid_: queue, journal.

**Origin** — Where a mutation came from: **local** (user, goes to the outbox), **remote** (server, no outbox), **seed** (sample data, no outbox, row marked `seeded`).
_Avoid_: source.

**Tombstone** — A row marked deleted (`deleted_at` set) instead of erased, so the deletion can sync. Deleting cascades: a calendar tombstones its events, an event its overrides.
_Avoid_: soft delete (in prose), trash (the 30-day UI view of tombstones).

## Notes

**Page** — The unit of Calm Notes: a title, an icon, a cover and a list of blocks. A database and each of its rows are pages too.
_Avoid_: document, note (for one page), doc.

**Block** — One piece of a page's content (paragraph, heading, to-do, toggle, image…), stored as its own row with a type, rich text and settings. Blocks nest under list items, to-dos and toggles. The unit of editing and of conflict resolution.
_Avoid_: node (except ProseMirror's), element, line.

**Placement** — Where a page appears in the sidebar tree: a parent page (or the root) and a position. A page can have several placements (multi-homing); "Remove from here" deletes a placement, "Delete page" deletes the page.
_Avoid_: parent (for the row), link, shortcut, alias.

**Home placement** — The one placement per page marked `is_home`, used for the page's breadcrumb when you arrive from search or a link. The server keeps exactly one.
_Avoid_: primary parent, canonical location.

**Database** — A page with `is_database` set, holding a list of properties, saved views and rows.
_Avoid_: table (for the user-facing thing), collection.

**Row** — A page that belongs to a database (`database_id` set). It has property values, and can have blocks like any page.
_Avoid_: record, entry, item.

**Property** — A named, typed column of a database (text, number, select, status, date, relation, formula…). Rows store values by property id, so renaming never touches rows.
_Avoid_: field (that's a sync field), column (in code), attribute.

**View** — A saved way to look at a database: table, board, list, calendar or timeline, with its own filter, sorts, grouping and visible properties.
_Avoid_: layout, perspective, query.

**Linked view** — A block of type `linked_view` that shows a database inside another page, with its own view settings.
_Avoid_: embed, inline database, linked database.

**Conflict copy** — A block the server adds right after a block when two devices' edits to its text overlap: the block keeps the incoming text, the copy holds the other text and points back with `conflict_of`. Never deleted automatically. See ADR 0001.
_Avoid_: duplicate, conflict block, fork.

**Template** — A page flagged `is_template` whose blocks (and properties) are deep-copied, with fresh ids, into a new page. Global, or for one database (`template_of`).
_Avoid_: blueprint, preset.

**Journal** — An ordinary database, created on first use, with one row per day (`journal_date`). That row is the day's **daily note**.
_Avoid_: diary, daily page (in code).

**Position** — A fractional key string (`a0`, `a0V`, …) that orders siblings: blocks under one parent, placements under one page, properties, views, favourites. Moving or inserting changes only that row's position. Ties sort by id.
_Avoid_: index, order, sort_order (in Notes).

## Dashboard

**Rollover hour** — The local hour a day ends for the dashboard (`R`, default 6). Work at 02:00 belongs to the day before.
_Avoid_: day start, cutoff, midnight (for the boundary).

**Shift** — A shift day D: from D at R:00 to D+1 at R:00, local time. The **current shift** is the one containing *now*. Entries and events crossing a boundary are clipped to the shift.
_Avoid_: day (alone), session, workday.

**Active window** — From the earliest start of a tracked entry or timed calendar event in the shift to `min(now, shift end)`. No entries or events means no active window, and so no gaps.
_Avoid_: working hours, awake time.

**Gap** — A maximal stretch inside the active window covered by no entry (a running entry covers up to now), at least `gap_min_minutes` long (default 15). The sum of gaps is the shift's *untracked* time.
_Avoid_: idle time, break, hole.

**Flag** — A fact the user should see that isn't a gap. Phase 1 has one kind, `long_timer`: a stopped entry longer than `long_timer_hours`, *held out* of totals, goals and streaks until acknowledged (it still covers its time).
_Avoid_: warning, alert, error.

**Commitment** — Something the user means to do regularly, e.g. "Reading, 30 min a day": an *actual* side (a Calm Time project) and, from Phase 2, a *plan* side (calendar events whose title starts with a prefix).
_Avoid_: habit, goal (that's the daily/weekly tracked-hours target), routine.

**Source** — One upstream the dashboard reads: `time`, `calendar`, `notes`, `screen`. Not Calendar sync's *origin*, nor a Calm Time entry's `source` field.
_Avoid_: panel (a panel draws a source), feed, integration.

**Freshness** — A source's state: `live`, `stale` (showing the cached answer from `as_of`), `unavailable` (failed, nothing cached) or `not_connected` (endpoint missing or switched off).
_Avoid_: status, health, sync state.

**Shift snapshot** — The one JSON object the backend computes for the current shift (`GET /api/snapshot`) and every theme draws. All derived facts live here; themes only format. See ADR 0002.
_Avoid_: dashboard data, state, view model.

## Maps

**Place** — The one record for any spot the app knows: a dropped pin, a search result, a recent, Home and Work, a parking spot, a trip stop. Holds a location, an address and optional name, note, category and saved lists. Calm Calendar stores event locations the same way (place plus address, not free text).
_Avoid_: pin (for the record; a pin is how a place is drawn), POI, location, marker (except RBT marker).

**Saved list** — A named list of places with its own colour and icon, shown or hidden on the map as a whole (Home, Work, Favourites, Want to go, a trip). A place can be in several lists.
_Avoid_: collection, folder, bookmark list, label (that's a Calendar label).

**Saved place** — A place the user keeps: in a saved list, named or noted by them, Home or Work, or taken out of its last list without being deleted (then only Delete place un-saves it). Never pruned from recents. The Saved screen shows the ones in no list as "Other saved places".
_Avoid_: favourite (that's one list), bookmark.

**Address fix** — The user's own correction of where an address is, made by nudging a pin to the right house. Searched first and kept for next time; can also be reported to OpenStreetMap.
_Avoid_: override (that's a Calendar override), correction, edit.

**City download** — A city or region kept on the phone so it works with no signal, built by the phone itself on Wi-Fi while charging. Holds three parts: the **map** (Protomaps tiles), the **search index** (addresses and places) and the **route files** (Valhalla tiles). Downloading or updating one also fetches the driving data (camera lists and camera use) of the states it touches; that stays with the states, not the download. Updated monthly; an update downloads the map again only when Protomaps has a build at least 30 days newer, and otherwise rebuilds just the parts whose data is newer. Neighbouring downloads join up.
_Avoid_: offline map (for the whole thing), region pack, extract (that's the raw OpenStreetMap input), tile pack.

**Home state** — The Australian state whose street addresses the app offers to keep on the phone and whose cameras it turns on first. Worked out, never assumed: the user's choice, else Home's saved place, else the last one worked out, else where the phone first was, else the downloaded cities' state, else unknown (ADR 0005 amendment 2026-12-20 (3)).
_Avoid_: home region, default state, my state.

**Route area** — A group of city downloads that touch or overlap and share one set of route files, built from all their raw OpenStreetMap together, so a route can cross from one to the next. A download on its own is a route area of one.
_Avoid_: routing region, graph, tile set.

**Search layer** — One of three places search looks, in order: **own places** (saved places and address fixes), the **on-phone index** (city downloads and the home state's G-NAF addresses), and **online** (Photon, then Stadia's free plan). Results look the same from every layer.
_Avoid_: provider, backend, tier, source (that's a Dashboard source).

**Alias** — An Australian word the search maps to a category or brand ("servo" → petrol stations, "bottle-o" → liquor stores, "Maccas" → McDonald's). Built in, and the user can add their own. Together they are the **Australian vocabulary**.
_Avoid_: synonym, slang, keyword, tag.

**Result lines** — The lines every search result shows: line 1 the name (or house number and street), line 2 the address, suburb, state, postcode, then distance and direction. Places get a third line with category and open-now, and their distance and direction move there (as in mockup 02).
_Avoid_: subtitle, description, snippet.

**Trip** — An ordered list of stops to drive (or walk, cycle, ride) through; every route is a trip, even with one stop. Can be reordered, reversed, saved, and made from a saved list.
_Avoid_: route (that's the path the router returns for a trip), journey, itinerary.

**Stop** — One place in a trip, in order.
_Avoid_: waypoint, destination (except for the last stop), leg (the path between two stops).

**Turn card** — The large card on the navigation screen showing the next manoeuvre and the distance to it. Solid peach.
_Avoid_: banner, instruction panel, maneuver view.

**Then card** — The smaller card under the turn card showing up to two following turns, only when they come close (about 150 m in town or 10 s at speed).
_Avoid_: next-next turn, secondary instruction, upcoming card.

**Speed ring** — The round, sign-like badge in a corner of the driving screen: the speed limit in the middle, a ring that fills as speed nears the limit (full at the limit, red over it), current speed underneath, "?" when the limit is unknown. Shown with or without a route.
_Avoid_: speedometer, speed badge, limit sign.

**Alert** — A warning about something ahead on the road, shown as a chip beside the speed ring with a chime (voice optional): a **camera alert**, a **hazard alert** (crash, roadworks, flood, fire, closure) or the user's own **RBT marker**, and later weather. One alerts system serves all kinds; each kind can be switched on or off per state. Not a Dashboard flag.
_Avoid_: notification, warning (alone), flag (that's the Dashboard's).

**Camera site** — One published speed camera location: fixed, red-light or point-to-point, as a point; or a mobile camera site, usually a named street stretch, drawn shaded rather than as a fake exact spot. Where a state's own list can't be read (SA's fixed cameras), the points come from OpenStreetMap.
_Avoid_: speed trap, camera (alone, for a mobile site).

**Mobile camera hotspot** — A stretch of road where mobile cameras were actually used within the **hotspot window**, shaded in three steps by how many days they were used there (SA, from its camera offence reports). Where a state publishes only approved sites (VIC, NSW, QLD, ACT), those show faintly and only when zoomed in to street level.
_Avoid_: heatmap, speed trap zone, approved site (that's any site on a list, used or not).

**Hotspot window** — How far back hotspots look for camera use: 5 days to 24 months, 12 months by default. It counts back from the newest day in the data, not from today, because fines are published weeks late.
_Avoid_: range, period, time filter.

**RBT marker** — A one-tap "RBT seen here" mark for a breath test the user saw. Kept on the phone only, never shared, fades after a few hours.
_Avoid_: report, sighting, police alert.

**Base map** — The map drawn under everything else: **simple** (the app's own Meridian style, light or dark, works offline) or **satellite** (online only). Exactly one at a time.
_Avoid_: map style (that's the styling of the simple map), theme, map type.

**Layer** — Something drawn on top of the base map that can be switched on or off on its own: speed cameras, mobile camera hotspots, road hazards, RBT markers, rain radar, saved lists.
_Avoid_: overlay, view (that's a Notes view), filter.

**Driver mode** — Reads the road ahead as rally-style pace notes ("6 right into 3 left"), timed in seconds ahead so calls come sooner as the car speeds up. On closed courses (track days, motorkhana, khanacross) it runs alone, from an OpenStreetMap circuit or a sighting lap, and every start is confirmed. On a navigation route it rides along with the drive as pace notes on the road (ADR 0009 and its amendment).
_Avoid_: flow mode, rally mode, co-driver, pace notes (for the mode; pace notes are what it reads).

**Pace note** — One Driver mode call: a corner's grade and direction ("6 right"), with "long", "tightens", "opens" or "don't cut" when the shape says so, and up to three close corners chained with "into" or "and". The grade comes from the corner's tightest radius on the user's 1–6 or 1–10 scale, 1 the tightest. The distance ("in 200") is added as it is said. On a road route, a junction turn is a pace note too, worded by how far it turns ("keep right", "square left", "roundabout, exit 2"), not graded.
_Avoid_: call (alone, for the note; a call is saying it), instruction, cue (that's navigation's voice timing), corner (a note can hold several).

**Pace notes on the road** — Pace notes for a navigation route, switched on from the route preview, the navigation screen or Driver mode's "Your route to …". They are an extra voice layer: the drive keeps its turn card, rerouting, speed ring and alerts, and the pace call takes the place of the turn prompt at the turn. A one-time note says the calls describe the road's shape, not a safe speed (ADR 0009 amendment).
_Avoid_: road mode, Driver mode on the road (Driver mode on its own means a course), rally navigation.

**Calm voice** — Calm Maps' own spoken voice: a natural-sounding British English voice (Cori, Alba or a Northern English man) made on the phone by a small neural text-to-speech model, downloaded once (about 67 MB). The other choice is the **phone's voice** (the phone's own text-to-speech), which also takes over if Calm voice can't start (ADR 0010).
_Avoid_: AI voice, language model, natural voice (alone), TTS (for this one).

**Voice level** — How much the voice says while driving and in Driver mode: **All** (everything), **Important** (only the prompt close to each turn, stops, arrival, cameras and pace calls) or **Off** (silent, camera chime too). The voice button cycles through them; remembered across drives (ADR 0010 decision 10).
_Avoid_: mute (that's Off), volume (the phone's own), verbosity.

**Sighting lap** — One slow drive round a course that isn't mapped, while the phone records the line to build pace notes from. It closes by itself on returning to the start, or with Finish for a point-to-point course. Saved, so the course can be driven again.
_Avoid_: recon, practice lap, recording (alone), track (that's the GPX feature).
