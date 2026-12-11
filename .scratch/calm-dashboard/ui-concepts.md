# Calm Dashboard: three UI concepts

All three use the same data: Fri 12 Dec shift, now Sat 02:48. Mockups are in `mockups/` (HTML plus a 1440×900 @2x PNG each).

One data note: the brief says "daily goal met: Thu only", but Tue (8h15) also beats the 8h goal. The mockups show the goal as met on Tue and Thu, with a current streak of 1 (Wed broke it) and a best of 9. The brief also has a 9h12 Thursday timer that can't fit inside Thursday's 8h30 total. The mockups show it as "held out of totals until reviewed", so the numbers still add up.

---

## A. Logbook (`logbook.html`)

**Idea:** the shift as a printed report page. You read it top to bottom, like a ledger.

**Layout:** two typographic columns and no boxes. The left column (about 790px) is the report. It starts with a masthead ("Shift report · Friday 12 December", shift start and end, time left). Below that is the running timer, set large in Literata (0:50) next to its description, then a one-line "Next" cue. Then comes the ledger: a single chronological table that mixes entries, calendar events (◇) and untracked gaps, with $ and hours columns. A totals line follows, then a thin to-scale strip of the shift, then tomorrow. The right column is the margin: the week in figures and short bars, by-project today/week with estimates, Gaps as short factual sentences, Streaks, and Notes.

**Type/colour:** Literata for headings and all numbers, Atkinson Hyperlegible for body text. Sand #EFE9DF, ink #1A1A1A, secondary #5E584D, tertiary #8C8475, hairlines #D3C9B6. The one accent is #C2410C: the running dot and duration, the missed reading, the over-estimate %, and the stale label. Project colours appear only as small ■ glyphs.

**Gaps:** gaps are rows in the ledger, in italics with a dashed lead-in, so they sit in time order between real work. The context goes in the row ("48m YouTube on the Pixel", "longest" boxed). The margin repeats them as plain facts: "Reading planned 3h30 this week. Tracked 0h45."

**Stale panel:** the Notes heading gets an accent "stale" tag, and a dashed-rule strip reads "Couldn't reach Calm Notes · showing 02:31 · retrying each minute". The links stay usable, in secondary ink with dotted underlines.

**Optimises for:** reading and honesty. The ledger puts every minute of the shift on one list, so gaps can't hide behind totals. It is calm and closest to the suite's E-Ink look.

**Sacrifices:** you have to read it to see the shape of the night. The small strip helps, but there is no instant visual. The week shows little history (no hour-by-hour view), and phone time is text only. It is the least "glanceable from across the room".

---

## B. Lantern (`lantern.html`)

**Idea:** the night shift is the organising axis. Dim, warm and readable at 3 a.m. from across the room.

**Layout:** three bands.
1. Hero: a huge 0:50 (Manrope 300, ~196px, amber), what is running, and a "Next on the calendar" block (03:30 · in 42 min · Reading — 30 min).
2. The full-width shift timeline, 13:30 → 06:00 (not 00–24). It has four lanes: Calendar outlines, Tracked blocks in project colours, Untracked as hatched red spans with durations, and Pixel screen time as YouTube/Instagram ticks. Midnight is a marked line, and everything after midnight sits on a darker field. A now-line at 02:48 is followed by a faded future with the dashed 03:30 reading.
3. Four quiet columns divided by hairlines: Tonight by project with a stacked goal bar and A$383, Five nights (per-day bars with an 8h tick, week total, estimates), Gaps (number-first facts), and Streaks + Notes.

**Type/colour:** Manrope for display, Geist Mono for numbers, Atkinson for body. Background #0B0907, ink #C9B79C (no white anywhere), secondary #8C7C66, tertiary #5C5044, hairlines #241E18. Amber #CF8D45 is for the now and running state, and dim red #B0533A is for gaps. Project colours are dimmed: Fjord #5A6C9A, Calm #B8592F, Norwegian #4C8063, Reading #7C5C99.

**Gaps:** you see them as shape. The hatched red spans line up under the empty space in the Tracked lane, and the YouTube tick sits right inside the 2:03 gap. No sentence is needed to make that link. The Gaps column then gives the numbers: 2:03, 0:00 reading, 9:12 long timer, 1:12 YouTube, +32%.

**Stale panel:** the Notes header shows "stale" in amber. A dashed outline box reads "Couldn't reach Calm Notes · showing 02:31. Retrying." The list stays in dim ink, and the oldest item is dimmer still.

**Optimises for:** the user's real rhythm and real lighting. It answers "where did tonight go" in about one second, and the timer reads from across the room. Midnight as a visible line makes after-midnight phone use hard to ignore.

**Sacrifices:** density and history. There is no hour-by-hour week view and the per-day bars are coarse. Estimate details are squeezed into one line. Low contrast is deliberate, so it is weaker in daylight or on a poor screen. The hero takes about a quarter of the screen for a single number.

---

## C. Telemetry (`telemetry.html`)

**Idea:** a cool, light instrument panel. Every source is on screen at once, each with its own freshness readout.

**Layout:** a 12-column grid of panels split by 1px rules (no cards, no shadows). Each panel has a mono header with a source dot on the right ("● time · live", "● pixel 02:40").
- Row 1: Now (timer with seconds, description, Next T−42m) and the Shift strip (compact four-lane timeline plus a stats column: tracked, untracked, longest gap, billable, goal left, shift left).
- Row 2: Today log (entries and gap rows interleaved, $ and duration, totals), Projects (today/week, Mon–Fri spark bars, A$, then estimate-vs-actual bullet bars on a shared scale), and Week heatmap (Mon–Sun × 12:00–06:00 by hour, midnight line, the held-out Thu timer outlined, weekly meter).
- Row 3: Gaps/flags (ranked gap bars, LONG flag, reading plan meter), Pixel (YouTube by day stacked with the after-midnight part, week vs last week), Goals/streaks (meters, M–S met grid, 30-day Norwegian dots), Calendar (today with outcomes, tomorrow), and Notes.
- A status bar shows each source's freshness.

**Type/colour:** Geist and Geist Mono throughout, 12.5px body and 9.5–10px mono labels. Panels #F8F9F7, rules #CBD0D3 and #E3E6E7, ink #101214, secondary #565D63, tertiary #8D949A, top bar #101214. Running/now is #E8501A, alerts and gaps #C2361B. Project colours are used at full strength.

**Gaps:** gaps show three ways. They are red hatched rows in the log, red labelled spans in the shift strip, and a ranked bar list in Gaps · Flags. Flags use tags ("LONG", "PLAN"). The heatmap also shows the week-level gaps: empty afternoon cells, and the after-midnight cluster.

**Stale panel:** the Notes header turns to an ochre hatch with "● stale · 17m". A boxed banner reads "Couldn't reach Calm Notes · showing 02:31 · retry 02:49". The list drops to about 60% opacity, and the status bar repeats "NOTES ○ stale since 02:31". Every other panel shows its own freshness, so stale is one state of a system everyone can see rather than a special error.

**Optimises for:** completeness and comparison. Everything is visible with no scrolling, the week has real history (heatmap, sparks, YouTube by day), and every number can be traced to a source and a time.

**Sacrifices:** calm. It is the busiest of the three and needs a moment to scan, and red appears in many places, so it loses some weight. The light theme is wrong for 3 a.m. eyes; it would need a dark variant. The timer is big for a panel but small compared with Lantern.

---

## Ideas worth borrowing across concepts

1. **Gaps as rows in the timeline or ledger, not a separate list** (Logbook, Telemetry log). Untracked time sits in time order between the work, with its context inline ("YouTube 0:48 inside").
2. **The shift axis with a visible midnight line** (Lantern). Use 13:30 → 06:00 everywhere, including Telemetry's heatmap and Logbook's strip. Darken or mark after-midnight time so night phone use and night work read as one story.
3. **Per-source freshness on every panel** (Telemetry). A small "● cal 02:47" in each header makes the stale Notes panel one ordinary state, not an alarm. Pair it with Logbook's quiet dashed strip for the wording.
