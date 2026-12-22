# ADR 0006: Calm Maps keeps one Place record and searches three layers, own places first, with an index on the phone

Status: accepted, 2026-12-19
Context: Calm Maps (spec `Calm Maps/spec.md` "Search", "Pins and saved places", "More features to plan in from the start" (one kind of place record, open anything, Calm Calendar hand-off), "Decisions", Open questions Q12–Q13; mockups `Calm Maps/design/mockups.html` screens 02–04 and 08; terms as in GLOSSARY "Maps")

## Context

Search is the user's number-one complaint about Organic Maps. Typed addresses find nothing, businesses are missing, results don't say which suburb they're in, and pinning a place by hand takes 20 minutes. Organic Maps searches only OpenStreetMap, and OpenStreetMap only has a house number where a volunteer added one.

Calm Maps runs only on the phone, with nothing paid for (ADR 0003). The phone builds each city download's `search.sqlite` and the home state's `gnaf.sqlite` itself (ADR 0005). Ranking and formatting rules live in `:core`, and storage lives in `:app` (ADR 0004). ADR 0005 leaves the index's table layout and the ranking to this ADR. We need to decide:

- **what a place is**: one record for pins, results, recents, Home and Work, parking and trip stops, or a separate type for each;
- **where search looks**, how answers from different layers are merged into one list without duplicates, and in what order;
- **how a query is understood**: addresses with units, typos and abbreviations, categories, and the Australian vocabulary ("servo", "bottle-o", "Maccas");
- **what each result row says** (result lines);
- **what happens when an address has no exact match**;
- **which SQLite full-text engine** to use on the phone;
- **how links and shared text are read** (Google links, `geo:` links, addresses pasted from messages).

The user will test against Organic Maps and report back (Q1), so the rules below are written to be tested one by one.

## Options considered

| Option | Why not / why |
| --- | --- |
| OSM-only offline search (what Organic Maps does) | Rejected: this causes the complaint. House numbers exist only where volunteers added them, and many businesses are missing. |
| Hosted Pelias as the main search (Stadia's free plan, or geocode.earth) | Rejected as the main search. Geocode.earth's published data sources don't list G-NAF, so Australian addresses are no better than OSM's. Stadia's free plan limits storing results, so they couldn't become recents or a cache. It is online only, so it fails in dead zones and abroad. Its quota is a free tier we must never pay to exceed (Q3). Stadia stays as the last online fallback. |
| Self-hosted Pelias on Tower, loaded with G-NAF | Rejected: Tower is vetoed (ADR 0003). It would also need an Elasticsearch server at home, and it doesn't work when the phone can't reach home. |
| **On-phone index (home-state G-NAF plus city downloads), with own places in front and online services behind** | **Chosen.** Every real address in the home state is found offline. Downloaded cities work with no signal. Online services only cover what isn't on the phone. |
| A different record type per feature (pins table, recents table, parking slot, stop rows with their own coordinates) | Rejected: an address fix or a label on one wouldn't reach the others. Trips, Calendar hand-off and sharing would each convert between types. |
| **One Place record for all of them** | **Chosen** (spec "One kind of place record"). |
| Let SQLite rank (FTS5 `bm25`, FTS4 `matchinfo`) | Rejected: the ranking puts exact address matches and distance before text score. It must be a pure, testable `:core` function (ADR 0004 decision 4). SQLite only finds candidates. |
| FTS5 through the bundled SQLite driver (`androidx.sqlite:sqlite-bundled`) | Not now. Android's built-in SQLite is built without FTS5, so FTS5 would mean shipping our own SQLite build. Google's docs don't list the bundled build's compile options. FTS5's extras (`bm25`, the trigram tokenizer) do jobs that `:core` already does here: ranking and typo tolerance. We can switch later without changing a rule, because `:core` never sees the engine. |
| **FTS4 on Android's built-in SQLite** | **Chosen.** It is available on every Android version we target, Room supports it (`@Fts4`), and it does everything we use: external-content tables, prefix indexes and `MATCH` with `AND`/`OR`/prefix `*`. |

## Decision

1. **One Place record.** Every spot the app knows is a `Place` (`:core` data class; stored in Room in `:app`). This includes a dropped pin, a search result, a recent, Home and Work, the parking spot, a trip stop and a Calendar event's location.

   | Field | Type | Notes |
   | --- | --- | --- |
   | `id` | UUID | Set only when the place is stored (see below). A result that is only shown has no id. |
   | `lat`, `lon` | Double | WGS 84, always. Chinese GCJ-02 / BD-09 coordinates are converted before they get here. |
   | `unit` | String? | `3`, `G01`; with `unitType` (`unit`, `shop`, `suite`, `lot`…) when known |
   | `houseNumber` | String? | `12`, `12a`, `12-14` (a range is kept as typed) |
   | `street` | String? | Display form with the abbreviated type: `Smith St`, `St Kilda Rd` |
   | `locality` | String? | Suburb, town or city: `Newtown` |
   | `state` | String? | Short code in Australia (`NSW`, `VIC`); the region name elsewhere |
   | `postcode` | String? | |
   | `country` | String | ISO 3166-1 alpha-2 (`AU`, `CN`, `US`) |
   | `name` | String? | The place's own name: `Marlowe & Finch`, `Bunnings Alexandria` |
   | `category` | String? | A Calm category key (`fuel`, `pharmacy`, `cafe`, `liquor`…). Each source's categories (OSM tags, Overture, later Foursquare) map to one shared list. |
   | `source` | enum | `USER` (dropped pin), `OSM`, `GNAF`, `OVERTURE`, `FOURSQUARE`, `STADIA`, `GOOGLE_LINK`. Photon answers are OSM objects, so they get `OSM`. |
   | `sourceId` | String? | OSM `node/123` / `way/45`, G-NAF `ADDRESS_DETAIL_PID`, Overture GERS id, `fsq_place_id`, Stadia `gid`, Google `ftid`/`cid` |
   | `label` | String? | The user's own name for it: `Mum's`, `Side gate parking` |
   | `note` | String? | |
   | `lists` | Set of list ids | Its **saved lists**, kept in a `place_list(placeId, listId, position)` table |
   | `icon` | String? | Icon key; null means the list's icon, then the category's |
   | `correctedByUser` | Boolean | True for an **address fix** (decision 7) |
   | `lastUsed` | Instant? | |
   | `useCount` | Int | |
   | `phone`, `website`, `openingHours`, `brand` | String? | Details for the place card. Hours are in OSM `opening_hours` syntax. |
   | `addressKey` | String | Derived and indexed: the normalised `unit|number|street|locality|postcode|country` (decision 3). Used to remove duplicates and to look up fixes. |
   | `createdAt`, `updatedAt` | Instant | |

   - **Stored only once used.** A result becomes a stored Place when the user opens its card, starts directions to it, saves it, or opens it from a link. A dropped pin is stored once it's saved or routed to. Each use sets `lastUsed` and adds 1 to `useCount`. Nothing else counts, and there is no background location tracking (Q10). Results that are only shown are never written.
   - **The roles are references, not copies.** Home and Work are built-in saved lists that hold one place each. The parking spot is one place id. A trip's **stops** are `(tripId, placeId, position)`. Calm Calendar stores an event's place the same way (place plus address, not free text).
   - **Recents** are stored places ordered by `lastUsed`. A place is pruned once it is past the 200 most recent and has nothing else keeping it: no list, no label or note, not an address fix, and not used by a trip, Home, Work or parking.
   - **A stored place is a snapshot.** A monthly index update never moves it or changes its address. If a newer index has the same `source`/`sourceId`, only `name`, `category` and the details are refreshed. Address fixes are never overwritten.

2. **Three search layers, merged into one list.** Every query runs against all layers that apply. Each layer returns Places; `:core` merges them, removes duplicates and ranks them.

   1. **Own places:** stored places that are in a saved list, have a label or note, or are address fixes, plus recents. There are a few thousand at most, so they are loaded into memory and matched in `:core` with the same matcher as the index. No FTS is needed. These results show at once.
   2. **On-phone index:** the home state's `gnaf.sqlite` plus every city download's `search.sqlite` whose area contains or is near the search point. Each file is queried in turn (decision 8), giving up to 50 candidates per file. Target: own places plus index results on screen within 100 ms of a keystroke on the Pixel.
   3. **Online:** Photon first, then Stadia's free plan if Photon fails or limits us (ADR 0003 decision 4). It is only asked when all of these hold: there is signal; the query has at least 3 characters; typing has paused for 400 ms; and either the search point is outside every on-phone index, or the local layers found no exact address match and fewer than 5 results that pass the gate (decision 5). The user can also tap "Search online" at the end of the list. Photon answers are cached on the phone (ADR 0003 decision 5). Stadia answers are held for the current search session only, because the free plan limits storing them. A Stadia result the user opens or saves becomes a stored Place like any other (still to check against Stadia's terms). Online results are merged in when they arrive. Rows already on screen for more than half a second keep their places, and new rows go below them unless they are exact address matches.

   **Removing duplicates** (one `:core` function, also used when the index is built to merge OSM and Overture places):
   - **Same `source` + `sourceId`** in two layers: one row. An own place beats the index, and the index beats online. The own place keeps its label, lists and fix.
   - **An address fix wins over its address.** An index or online row with the same `source`/`sourceId`, or the same `addressKey`, as an address fix is dropped. The fix is shown in its place.
   - **Addresses** with the same `addressKey`, or the same unit, number and street within 30 m, are one address. The best source is kept, in this order: own place, G-NAF, OSM, Overture, Photon (OSM), Stadia.
   - **Places** are one place when all three hold: their normalised names match, or one contains the other, or they share a brand; they are within 75 m; and their categories are in the same top-level group. The merged row keeps OSM's name, coordinates and hours, because those can be fixed in OSM. Overture (later Foursquare) fills in phone, website and category where OSM has none. The row's `source`/`sourceId` is the record it was built on.

3. **Normalisation.** The index is built from normalised text and queries are normalised the same way, by one `:core` function:
   - Lower-case. Fold accents (`é`→`e`). `&`→`and`. Drop apostrophes (`hungry jack's`→`hungry jacks`, `mcdonald's`→`mcdonalds`). Other punctuation becomes a space, so `bottle-o` gives both `bottle o` and `bottleo`. Collapse spaces.
   - **Street types** become one short form, taken from G-NAF's `STREET_TYPE_AUT` table: `street`/`st`→`st`, `road`/`rd`→`rd`, `avenue`/`ave`/`av`→`ave`, `highway`/`hwy`→`hwy`, `parade`/`pde`→`pde`, `crescent`/`cres`/`cr`→`cres`, `court`/`ct`→`ct`, `drive`/`dr`→`dr`, `place`/`pl`→`pl`, `terrace`/`tce`→`tce`, `close`/`cl`→`cl`, `boulevard`/`blvd`/`bvd`→`bvd`, `lane`/`ln`→`la`, `esplanade`/`esp`→`esp`, `circuit`/`cct`→`cct`, and the rest of that table. Street suffixes (`n`/`north`…) come from `STREET_SUFFIX_AUT`. `mt`/`mount` are treated as the same word.
   - **`st` at the start of a name means Saint** (`St Kilda Rd`, `St Georges Rd`), and after a name it means Street. When the position doesn't decide it, both readings are tried.
   - Localities are indexed with their G-NAF aliases (`LOCALITY_ALIAS`, `STREET_LOCALITY_ALIAS`). Places are indexed with their English and local names and, in China, pinyin (spec "Map label language").

4. **Understanding the query.** `:core` turns the typed text into one parsed query, in this order:
   1. **Links and coordinates first** (decision 9). If the text is one, the search runs on that.
   2. **Aliases.** The longest run of words that matches an alias is replaced by what the alias means: one or more categories, a brand, or a category plus attributes. The user's own aliases are checked before the built-in ones, so the user can override one. Words left over stay as free words (a suburb, a name).
   3. **Address parts.** Only the parts that can't be confused are taken out; the rest stay as free words:
      - unit: `3/12` (unit 3, number 12), `u3 12`, `unit 3 12`, `apt 3`, `flat 3`, `shop 3`, `suite 3`; `level 2` is kept for display but not used to find the spot;
      - house number: `12`, `12a`, `12-14` (either end matches), `lot 5`;
      - state words (`vic`, `victoria`, `nsw`…) and a 4-digit Australian postcode at the end;
      - street-type words (decision 3).
      The parser does **not** decide where the street name ends and the suburb starts (`12 smith newtown`). Free words are matched against the street's name and its locality together, and the matcher notes which field each word hit.
   4. **Matching each word, with typo tolerance:**
      - an exact word matches;
      - the **last word** matches as a prefix while typing (`newt`→`newtown`);
      - otherwise a word is looked up in the index's word list with **typo tolerance**. Words of 3 letters or fewer must be exact (or a prefix, if last). Words of 4–7 letters may have 1 edit. Words of 8 or more may have 2. Edits are insertions, deletions, substitutions and swaps of neighbours (Damerau–Levenshtein). The lookup uses symmetric deletes: the word list stores every one-letter deletion of each word, and each query word's deletions are looked up the same way, then checked by true edit distance. Each word expands to at most 5 candidates, picked by edit distance and then by how common the word is. So `12 smth newt` becomes number `12`, `smth`→{`smith`, `smyth`}, `newt*`, and finds 12 Smith St Newtown.
      - Missing words don't matter: `12 smith newtown` matches without `st`. A typed street type, state or postcode must match.
   5. **Category queries.** If the query, after aliases, is a category with or without modifiers, the search finds places of that category near the search point. If navigating, it searches along the route ahead (search along the route has its own geometry, but uses this parser). Modifiers come from a small table: `with a toilet`/`toilets`, `open now`, `24 hour`/`24/7`, `ev charging`. A free word that names a locality moves the search point there (`servo newtown`). Category words that also match place names (`pharmacy` in "Smith's Pharmacy") return those places too. For the online layer, a category becomes the service's own filter (Photon `osm_tag=amenity:fuel`, Stadia `categories`), never the slang word.
   6. **The Australian vocabulary.** The built-in aliases ship as a versioned asset, starting with the spec's table:

      | Typed | Means |
      | --- | --- |
      | servo | category `fuel` |
      | bottle-o, bottlo, bottleo | `liquor` |
      | chemist | `pharmacy` |
      | Maccas | brand McDonald's |
      | Woolies | brand Woolworths |
      | Coles | brand Coles (supermarkets by name) |
      | Hungry Jack's | brands Hungry Jack's and Burger King |
      | op shop | `charity_shop` |
      | the tip | `waste_transfer` + `recycling` |
      | pub, hotel | `pub` (+ `hotel` for "hotel") |
      | RSL, bowlo, leagues club | `club` (RSL also matches the name) |
      | milk bar, deli | `convenience` (+ `deli` for "deli") |
      | newsagent, newsy | `newsagent` |
      | GP, medical centre | `doctors` |
      | servo with a toilet | `fuel` + attribute `toilets=yes` |

      **The user teaches new ones.** When a search finds nothing useful, the bottom of the list offers "Didn't find it? Tell me what you meant". The user picks a category (or a brand from the results) and the word is saved as a user alias, `alias(term, targetKind, target, createdAt)`, in the Room database. The search then runs again. User aliases can be edited or deleted in settings and go into the saved-places export. More built-in words are added as the user reports them (Q13).

5. **Ranking.** `rank(query, candidates, searchPoint)` in `:core` is pure, with `now` passed in for open-now.
   - **The search point** is the user's location when it's on the visible map. Otherwise, after the user has moved the map, it is the map's centre.
   - **The gate.** A candidate is dropped unless every query word matched something in it (decision 4). Optional words (stop words such as `the`, `in`, `near`, and a street type the candidate's street doesn't have when none was typed) don't count. A typed house number must match the candidate's number or range, apart from the closest-house row (decision 7).
   - **Sort order** of what passes the gate:
     1. **Own places first:** saved places, labelled places and address fixes. A labelled pin comes up before anything else that matches.
     2. **Exact address matches:** every typed address part equals the candidate's part after normalisation, with no typo correction. The last word may be a prefix of the locality. A place that stands at an exactly matched address counts too.
     3. **Distance, in bands** from the search point: under 0.5 km, 2 km, 5 km, 15 km, 50 km, 200 km, then beyond. Within a band, a much better text match isn't beaten by being 30 m closer.
     4. **Text score** (0–1): each query word scores 1.0 for an exact match, 0.8 for a prefix and 0.6 for a typo fix. It is weighted by the field it hit: label or name 1.0, street 0.9, locality 0.7, category or brand 0.6, other 0.5. A small bonus is added when the words hit in the order typed.
     5. Ties: exact distance, then `useCount`, then id.
   - **On screen** (mockup 02), rows are grouped as **Your places**, **Places** and **Addresses**. Each group is ordered by the rules above. The groups themselves are ordered by their best row. The chips filter the list: **All**, **Addresses**, **Places**, **Near me** (within 5 km of the user). The list shows about 8 rows, then "Show all N results on the map". An empty box shows Home, Work and recents by `lastUsed`.

6. **Result lines.** `:core` formats every row; composables only draw what it returns.
   - **Line 1:** the label, else the name, else unit, number and street: `3/12 Smith St`, `12 Smith St`, `Smith St` (a street with no number).
   - **Line 2:** street address, suburb, state and postcode, then ` · `, distance and direction. For places, category and open-now go on a third row, followed by the distance and direction there instead. Nothing already on line 1 is repeated:
     - address: `**Marrickville** NSW 2204 · 2.3 km SW` (suburb bold, as in the mockup);
     - place: `**12 Smith St**, Newtown NSW 2042`. Its tail `Cafe · Open now · 1.1 km W` wraps onto a third row, as mockup 02 draws it.
   - **Distance:** under 1 km, to the nearest 10 m (`850 m`); under 10 km, one decimal (`2.4 km`); otherwise whole km (`37 km`). It is measured from the user's location. If that's unknown, it is measured from the map centre, and the list header says "Distances from map centre".
   - **Direction:** the 8-point compass bearing from there to the place (`N`, `NE`… `NW`), left out under 50 m.
   - **Category** is the Calm category's display name (`Petrol station`, `Cafe`). **Open now** is worked out from `openingHours` in the place's time zone: `Open now` (teal), `Closed`, or `Closes 3 pm` on the place card. It is left out when hours are unknown or can't be parsed. Never guessed.
   - Missing parts are skipped, along with their separators. Abroad, line 2 shows locality, region and postcode in that country's usual order, plus the country when it isn't the one the user is in. When space runs out, the address part is cut with an ellipsis first; the distance and direction always show.

7. **No exact match: the closest house, then an address fix.**
   - Sometimes the query has a house number and its street is found, but no address on that street has that number. Then one row is shown for the typed address, ranked below exact matches: line 1 `12 Smith St`, line 2 `Nearest listed: 10 Smith St · Newtown NSW 2042 · 2.4 km NE`. The pin goes, in order of preference: between the nearest numbers on the same side of the street (same odd/even), placed by number; or at the nearest house on the same side; or at the nearest house on the street.
   - Tapping it opens the place card with the pin ready to drag ("Drag to the right house"). Directions work straight away, to wherever the pin is. If the user moves the pin and then taps Directions, Save or Done, it is saved as an **address fix**: a stored Place with the typed address parts, the user's coordinates, `correctedByUser = true`, and `source`/`sourceId` of the record it corrects. If the pin isn't moved, nothing is saved.
   - Every place card also has "Wrong spot? Move the pin", which makes the same kind of fix for an address that did match but sits in the wrong place.
   - Fixes are in the own-places layer. Next time the same address is the top, exact result, and it replaces the index row (decision 2). After saving, the app offers to report the problem to OpenStreetMap; that feature is decided separately.
   - If the street isn't found either, the online layer is tried. If that finds nothing, the list says "No match for '12 smth st'" and offers **Drop a pin instead**. Non-address queries also get "Tell me what you meant" (decision 4.6).

8. **Storage: FTS4 on Android's built-in SQLite; ranking in `:core`.**
   - **App data** (places, `place_list`, saved lists, aliases, recents) is in the Room database (ADR 0004 decision 7). Own places are matched in memory, so the Room database needs no FTS table for search.
   - **Index files** (`cities/<id>/search.sqlite`, `addresses/<state>/gnaf.sqlite`, ADR 0005) are opened read-only with the same SQLite. They are built and replaced whole by the download job, so Room doesn't manage their schema. Each has a `schema` number in `meta`. Every file has the same tables, so the same queries work on all of them:

     | Table | Holds |
     | --- | --- |
     | `meta` | Schema version, area bounding box and polygon, source dates |
     | `locality` | id, name, aliases, state, postcode, centre |
     | `street` | id, name, type, suffix, locality id, centre, `cell` |
     | `street_fts` (FTS4, external content) | Per street-in-locality: normalised street name, type, suffix, locality name and aliases, state, postcode |
     | `address` | id, street id, unit type, unit, level, `number_first`, `number_last`, number suffix, lot, lat, lon, `cell`, source, source id. Indexed on `(street_id, number_first)`. |
     | `place` | id, name, alt names, brand, category, attributes, address parts, lat, lon, `cell`, phone, website, hours, source, source id |
     | `place_fts` (FTS4, external content) | Normalised name, alt names, brand, category words |
     | `place_cat` | `(category, cell, place_id)` for category searches by area |
     | `term`, `term_del` | Word list with counts, and its one-letter deletions, for typo tolerance (decision 4.4) |

   - **Where the index's places come from:** OpenStreetMap plus Overture places, read for the download's bounding box from Overture's GeoParquet releases (ADR 0005 decision 3), merged by the duplicate rule in decision 2. Addresses come from G-NAF in Australia, else OSM `addr:*` and Overture addresses. Foursquare Open Source Places isn't used yet, online or offline; `FOURSQUARE` in the `source` enum keeps room for it as a later source for the same build step.
   - **Addresses are found through streets, not by putting millions of address rows in full-text.** Free words are matched against `street_fts` to get candidate streets. The house number and unit are then looked up in `address` by `(street_id, number_first)`. This keeps the full-text table to streets (about 200,000 in a big state) instead of every address.
   - **Nearby without an R-tree:** `cell` is a zoom-14 Web-Mercator tile number with an ordinary index. Nearby searches read the search point's cell and its neighbours, widening ring by ring until there are enough candidates.
   - FTS4 tables use `tokenize=simple` on text that is already normalised (decision 3), with `prefix="1,2,3"` for fast typing. G-NAF rows use the default geocode (`ADDRESS_DEFAULT_GEOCODE`), skip retired addresses, and keep principal and alias addresses.
   - **About FTS5:** Android's built-in SQLite has FTS3/FTS4 but not FTS5 (`no such module: fts5`). FTS5 would need `androidx.sqlite:sqlite-bundled` (Room's `setDriver`). Community reports say FTS5 works there, but Google's docs don't list that build's compile options. Because ranking and typo tolerance live in `:core`, FTS5 would add nothing we need now. If FTS4 proves too slow on a state-sized file, switching to the bundled driver is a storage change only.

9. **One parser for links and shared text.** Every way in goes through `:core`'s `LinkParser.parse(text)`: the search box (typed or pasted), Android share intents (`ACTION_SEND` text), `ACTION_VIEW` for `geo:` and map URLs, and the Calm Calendar hand-off. It returns coordinates (with an optional name), a link that needs resolving, or a text query. All three then go through the normal search above. There is no second path.
   - **`geo:` (RFC 5870 and Android's form):** `geo:-37.81,144.96`, `geo:0,0?q=-37.81,144.96(Label)`, `geo:0,0?q=12+Smith+St+Newtown` (a text query).
   - **Google Maps links:** `/maps/place/<name>/@lat,lon,zoom/data=…!3d<lat>!4d<lon>`. The `!3d!4d` pair is the place itself and wins over `@`, which is only the map view. Also `?q=lat,lon`, `?q=<text>`, `/maps/search/<text>`, `?ll=`, and `/maps/dir/…` (its last stop). The name comes from the URL segment, decoded. `source = GOOGLE_LINK`, with `sourceId` set from `ftid` or `cid` when present. Short links (`maps.app.goo.gl/…`, `goo.gl/maps/…`) need one online request to follow the redirect, with no cookies and without loading the page. With no signal they are kept and opened when online.
   - **Other links:** Apple Maps (`?ll=`, `?q=`), OpenStreetMap (`#map=z/lat/lon`, `?mlat=&mlon=`, `/node/123`), Organic Maps (`omaps.app`), and Calm Maps' own share links (their format is decided with sharing). Links from Chinese map apps are converted from GCJ-02 (Amap) or BD-09 (Baidu) to WGS 84 first.
   - **Plain coordinates in text:** decimal with or without N/S/E/W (`-37.8136, 144.9631`), and degrees-minutes-seconds. If the two numbers only make sense the other way round, they are swapped.
   - **Shared text from messages:** signature lines and URLs are stripped and the rest is searched as a query. If it has exactly one exact address match, that place card opens directly.
   - **Coordinates become a full Place:** a reverse lookup finds the nearest address in the on-phone index (within 30 m), or asks Photon or Stadia when online. If the link carried a name, the app looks for a place of that name within 100 m to merge with. A Google link to a café becomes the café's record, with its address, hours and phone.

## Consequences

- **Typed addresses in the home state always resolve offline,** with the unit, suburb and distance on every row. This is the main fix over Organic Maps. Elsewhere, addresses are only as good as the open data in a city download, or Photon and Stadia.
- **Every rule is a `:core` unit test, written first:** the parser, normalisation, typo expansion, alias lookup, the gate, ranking, duplicate removal, result lines, the closest-house choice and `LinkParser.parse`. They run against candidate lists and small fixture index files, with `now` and the search point passed in. Fixtures include the spec's examples: `bunnings`, `petrol`, `12 smith st newtown`, `3/12 smith st`, `12 smth newt`, the five "12 Smith St" rows from mockup 02, every alias in the table, and a set of real Google, `geo:`, Apple and OSM links.
- **Changing ranking is a code change in one place.** SQLite only finds candidates, so a ranking fix doesn't need the index rebuilt. A normalisation or table change does: it bumps the index `schema`, and the download job rebuilds older files.
- **Places are snapshots.** A saved place doesn't move when OSM or G-NAF changes. A shop that moved shows its new spot only in fresh search results, and the user re-saves it.
- **The index is the biggest unknown in a city download's size.** Building the Victorian G-NAF index and Melbourne (ADR 0005) will show the real size, and whether FTS4's speed meets the 100 ms target.
- **Still to confirm:** G-NAF's licence limits; whether Stadia's free-plan terms allow keeping a result the user saved; Photon's fair-use limits for as-you-type search (the 400 ms debounce and 3-character minimum may need tuning).

## Amendment 2026-12-20: where search looks before there is a fix

A review found that every cold start put the map on Newtown, Sydney, the suburb in the mockups. Until a fix came, search ranked results around Newtown: "servo" in Adelaide gave Sydney servos. Decision 6's search point is unchanged; what changes is where the map opens, since the map's centre is the search point until a fix comes.

- **The map opens where it was left.** Its centre and zoom are saved when the camera settles (at most every 5 s) and when the app goes to the background.
- **Or where the phone was last seen, if that is newer.** The phone's last known position counts here at any age, if it is newer than the saved view. The map then opens on it at zoom 14. An old fix is only used for this first view, never as "you" for distances, and never to route from (ADR 0007 amendment 2026-12-20 (3)).
- **A fresh install with neither opens on the whole of Australia**, not on Newtown.
- **The first fix of a run still moves the map to you**, once, if Home is still on top.
- **Location is asked for once, on first launch**, with the same system prompt as the locate button. If it is refused, the app doesn't ask again on its own. The locate button still asks, as before.
- `:core` `MapStart` makes the choice and the save throttle, and is tested.

Sources: [Android SQLite driver docs](https://developer.android.com/kotlin/multiplatform/sqlite), [androidx.sqlite releases](https://developer.android.com/jetpack/androidx/releases/sqlite), [Room 3 with FTS5 (Kotlin Slack)](https://slack-chats.kotlinlang.org/t/34195444/room-3-with-fts5), [Geocode.earth data sources](https://geocode.earth/data/), [G-NAF](https://data.gov.au/data/dataset/geocoded-national-address-file-g-naf).

## Amendment 2026-12-20: looking after saved lists

A driver's review found that lists could be made but not looked after, and that "Delete" on a place inside a list removed it from everywhere, Home included. What changes:

- **Remove from a list is not delete.** Inside a list, a long-press offers "Remove from this list". The place leaves that list only. It stays in its other lists and keeps its label, note, and Home or Work. "Delete place" stays as a separate choice. It still removes the place from every list, clears Home or Work, and forgets words taught for it, and the menu says when it will un-set Home or Work.
- **A place can stay saved in no list.** `Place` gains `kept` (Boolean, `place.kept` in Room, database version 5). It is set when a place is taken out of its last list, or its list is deleted, and nothing else keeps it (no other list, label, note, address fix, Home or Work). A kept place is a saved place: it is in the own-places layer and is never pruned. Because the user kept it on purpose, saving from the list picker never clears it: Done with nothing ticked leaves a kept place saved, and only Delete place lets it go. A place that was never kept still goes back to being a recent when saved with nothing ticked and nothing written. The 4 to 5 migration only adds the column, as false. Nothing is dropped.
- **Lists can be renamed, recoloured, shared and deleted.** A list's ⋮ menu adds Rename, Colour and icon (the same five colours and icons as New list), Share, and Delete list. Deleting a list keeps its places saved. Share sends plain text through Android's share sheet: the list's name, then each place's name, address and map link (decision 9's `ShareLink`). Nothing is uploaded.
- **Undo for every removal.** Removing a place from a list, deleting a place and deleting a list each show one Meridian snackbar with Undo for a few seconds. The repository hands back exactly what it took (rows, list positions, Home or Work, taught words), and Undo puts it all back. The same snackbar is for other deletes later (saved trips, the parked car).
- **The Saved screen shows every saved place.** Home and Work come first, then the lists, then "Other saved places" for saved places in no list.
- **Map pins need nothing new.** Pins are drawn from the lists and places as stored, so a rename, recolour, removal, delete or undo redraws them, split or with dots.

## Amendment 2026-12-20: the home state is worked out

"The home state" in this ADR is no longer Victoria by assumption. It is worked out from the user's choice, Home's saved place, where the phone is, or the downloaded cities (ADR 0005 amendment 2026-12-20 (3)). Search reads every `addresses/<state>/gnaf.sqlite` on the phone, so a file for an earlier home state keeps working until the user deletes it.

## Amendment 2026-12-20 (2): Home and Work in one tap

The same review found that going home took three taps and setting Home took about five. What changes:

- **Tapping Home or Work goes.** The chip opens the route preview for a trip to that place, from your location (the route preview's usual start). Holding the chip opens the place card. A small hint above the chips says "Hold Home or Work for its card" until a chip is tapped or held, or the hint is closed. It shows once.
- **Setting Home or Work is a pick.** "Set Home" opens search in a pick mode, like "+ Stop": the header says "Choose your Home", and tapping a result makes it Home and goes back to Home. A snackbar says "Home is now 12 Smith St", with Undo, which gives Home back to the place that had it (or no place). When there is a location fix, "Use where I am" sits at the top: the spot where you are, with the address standing there if one is within 30 m. The place keeps its lists, label and note; the old Home loses only the role. There is no "Drop a pin instead" in pick mode. A pin's own Save still offers Home and Work.
- **A list chip on Home opens its list.** The Saved screen opens with that list expanded and its pins framed.
- **Replacing Home or Work says so.** In the list picker, when another place is Home, the Home row's subtitle names it: "Replaces 12 Smith St". The same for Work. A place is named by its name, else its street address.

## Amendment 2026-12-22: every address, online

- The state address download (about 475 MB for Victoria) is now only for searching with no signal. Online, exact addresses come from the Digital Atlas of Australia's **National Address Points** (G-NAF, CC BY 4.0, free, no key), asked at the same time as Photon (`NationalAddressSource`, `OnlineLayers`). If one can't answer, the other's results show.
- It is asked only for a house number and a street, always by exact number and street name. That takes about 0.2 s; looser queries took 10 s or timed out. With a suburb or postcode an address is found anywhere in Australia; without one, within about 65 km of the search point. Misspelt streets and "closest house" still need the download.
- The typed address is sent to that service, as it already was to Photon.
