# Calm Notes: three UI concepts

Status: needs-triage (design exploration, no code)

Three different directions for Calm Notes. Each one is a complete answer, and each would make a different app. They all follow the suite's house rules from `design/tokens.json`:

- **One bright accent, used only for "now".** In Calendar that is today and the current time. In Time it is a running timer. Each concept below says what "now" means in Notes.
- **Shape before colour.** Every select option, database and tag can be told apart by a glyph (● ■ ▲ ◆ ○ □) and must still read in pure grayscale.
- **Selection is inverted ink.** Night follows the system's dark mode.
- **Paper stays available** in Settings as the alternative theme.

A shared word first. In this document a **block** is one unit of the page: a paragraph, heading, image, to-do and so on. A **database** is a collection of pages that share typed **properties**. A **view** is one saved way of looking at a database.

---

## Concept 1: Switchboard

*Dense, keyboard-first, a power tool. Sibling of Calm Time's Instrument theme.*

### Philosophy and feeling

Switchboard treats your notes like a well-labelled workshop. You can always see where you are, what is around you, and what the machine is doing. It uses Instrument's look (matte aluminium by day, black anodised by night, Geist Sans and Geist Mono) because Calm Time already showed that look can be precise without being cold. The aim is the feeling of a good code editor or a pilot's checklist: things are dense but never cluttered, because every element sits on a strict grid and every number is monospaced and never jumps. You should be able to run the whole app without touching the mouse, and the keyboard shortcuts should be visible so you learn them as you go.

### Mac main screen

```
┌────────────────────────────────────────────────────────────────────────────────────┐
│ ◂ ▸  Work / Projects / Calm Notes / Design review                ⌘K  ⟳ synced 14:02 │
├───────────────────┬──────────────────────────────────────────┬─────────────────────┤
│ FAVOURITES     ⌘1 │ ■ Design review                          │ PROPERTIES       ⌘I │
│  ★ Today          │ ─────────────────────────────────────────│ Status   ◆ Doing    │
│  ★ Inbox      12  │ ⋮⋮ ¶  We agreed the board should group by│ Due      2026-12-14 │
│                   │       status, not owner.                 │ Project  ■ Calm     │
│ PAGES          ⌘2 │ ⋮⋮ H2 Open questions                     │ Effort   3          │
│ ▾ ■ Work          │ ⋮⋮ ☐  Pick a code theme                  │                     │
│   ▾ ■ Projects    │ ⋮⋮ ☐  Mermaid in dark mode?              │ BACKLINKS     3  ⌘B │
│     ▸ ■ Calm Notes│ ⋮⋮ ▸  Notes from Tuesday (toggle, 4)     │  ← Weekly plan      │
│     ▸ ○ Garden    │ ⋮⋮ ⌗  Tasks · Board ▾  status ≠ Done     │  ← Calm roadmap     │
│ ▸ ○ Home          │      ┌ ○ Todo 4 ──┬ ◆ Doing 2 ┬ ● Done ┐ │  ← 2026-12-09       │
│ ▸ ▲ Reading       │      │ Icons      │ Board     │ …      │ │                     │
│                   │      │ Search     │ Sync UI   │        │ │ OUTLINE          ⌘O │
│ DATABASES      ⌘3 │      └────────────┴───────────┴────────┘ │  Open questions     │
│  ⌗ Tasks     148  │ ⋮⋮ ``` ts                                │  Notes from Tuesday │
│  ⌗ Reading    61  │      const x = 1                         │                     │
├───────────────────┴──────────────────────────────────────────┴─────────────────────┤
│ › /todo  ⏎ insert  ·  ⌘⇧↑↓ move block  ·  ⌘. collapse  ·  edited 2m ago · a: 1    │
└────────────────────────────────────────────────────────────────────────────────────┘
```

There are three panes plus a **command strip** along the bottom. Left is the tree. Middle is the editor, with a fixed width of 720px. Right is the **inspector**, which holds properties, backlinks and the outline, and closes with ⌘I. The command strip works like a status bar crossed with a command line. It shows the shortcuts that apply to whatever you are doing right now, and it is where ⌘K opens upward, so search results grow out of the bottom edge instead of covering the page.

### Database view (table)

```
 ⌗ Tasks   [Table] Board  Calendar  Timeline  List   + view          148 rows
 where  Status is not Done  and  Due before 2026-12-31   sort Due ↑, Effort ↓
 ─────┬──────────────────────────┬──────────┬────────────┬──────┬──────────────
  #   │ Name                     │ Status   │ Due        │ Eff. │ Project
 ─────┼──────────────────────────┼──────────┼────────────┼──────┼──────────────
  041 │ Sync indicator           │ ◆ Doing  │ 2026-12-12 │    3 │ ■ Calm
  042 │ Icon set                 │ ○ Todo   │ 2026-12-14 │    1 │ ■ Calm
  057 │ Prune roses              │ ○ Todo   │ 2026-12-20 │    2 │ ○ Garden
 ─────┴──────────────────────────┴──────────┴────────────┴──────┴──────────────
  Σ                                                       6
```

### Typography

- **Geist Sans** for everything you read. **Geist Mono** for numbers, dates, IDs, code and the command strip.
- Page title: 26/32, weight 600, tracking −0.02em.
- H1 21/28 600. H2 17/24 600. H3 15/22 600.
- Body: 15/24, weight 400. It is deliberately smaller than Calendar's 17px, because density is the whole point.
- Table cells 13/20. Tree 13/22. Section labels in the sidebar and inspector are 11/16, weight 500, uppercase, tracking +0.06em.
- Mono is set at 0.92× the sans size so the two line up optically.

### Colour and material

Colour is mostly held back. Surfaces come straight from Instrument: background #E6E7E3, surface #F6F6F3, ink #111315, hairline #D2D3CE. At night those become #0D0E0F, #16181A and #ECEDEA. Panes are divided by 1px hairlines, not shadows. The only shadows in the app belong to floating things (the slash menu, the ⌘K panel, drag ghosts), and they use the theme's shadow token.

The one accent, **signal orange**, means "live" here, as it does in Calm Time. It marks the caret's block while you are editing (a 2px orange tick in the gutter) and a sync that is in progress. Select options get a glyph plus a 15% tint of their colour, per the token rules. Text colours and highlights come from a muted palette of 8, and each colour is tuned so it still has 4.5:1 contrast in both themes.

### Block editor feel

Every block has a permanent **gutter**, 28px wide, that shows a faint type mark (¶, H2, ☐, ⌗, ```) in mono at 40% ink. You always know what a block *is* without guessing from how it looks. On hover the mark turns into the ⋮⋮ drag handle. Click it to select the block; drag it to move. Selected blocks invert (ink background, surface text), which matches the suite rule.

Pressing Esc while typing selects the current block. After that, j/k move up and down, ⌘⇧↑↓ moves the block, Tab and ⇧Tab nest and un-nest, and ⏎ goes back into the text. Nesting is drawn as a 1px vertical rule, 20px indented, so deep toggles look like a file tree.

The slash menu is a compact list grouped by kind. Every row has its shortcut on the right in mono (for example `## heading 2`, `[] to-do`, ````ts code`), so the menu teaches you the markdown shortcuts. Code blocks get a language picker in the block's top-right corner and a mono line-number column. Mermaid blocks show the source and the rendered diagram side by side, and ⌘⏎ toggles between them.

### Database views

- **Table:** shown above. Hairline rows, a mono ID column, right-aligned numbers, and an optional summary (Σ) row.
- **Board:** narrow 220px columns, with cards that show just the title plus at most 2 properties as mono chips. The column header shows its glyph and count.
- **Calendar:** a month grid in Calendar's layout but at Instrument density. Rows appear as single-line chips, and "+3" expands in place.
- **Timeline:** a Gantt with a mono date ruler. Bars are surface colour with an ink outline. Today is the single orange vertical line.
- **List:** one line per row, title on the left, properties right-aligned in mono, like a mail client.

Above every view sits the **query line**, which reads as a sentence: *where Status is not Done and Due before …, sort Due ↑*. Every underlined word is a token you can click to change. Typing `/` inside the query line lets you edit it as text, and AND/OR groups appear as indented sub-lines. Views are tabs. ⌘[ and ⌘] cycle through them.

### Mobile (Pixel 9a)

```
┌──────────────────────────┐
│ ‹ Projects    ⟳   ⋯      │
│ ■ Design review          │
│ ◆ Doing · Due 12-14 · ■  │ ← properties collapse to one line, tap to expand
│──────────────────────────│
│ We agreed the board      │
│ should group by status.  │
│ Open questions           │
│ ☐ Pick a code theme      │
│ ⌗ Tasks · Board          │
│ ┌ ○ Todo 4 ┐┌ ◆ Doing 2 ┐│ ← swipe sideways
│──────────────────────────│
│ ¶ H ☐ • ⌗ ⇥ ⇤ ↑ ↓  ⋯  ⌨  │ ← block toolbar above keyboard
└──────────────────────────┘
```

The three panes become three screens you move between with the back gesture, and the inspector becomes a bottom sheet. The command strip turns into a **block toolbar** that sits above the keyboard: type, indent, outdent, move up and move down, all reachable by thumb. A long press on a block selects it, and you drag with the same finger. Tables keep the Name column frozen and scroll sideways. Tapping a row opens it as a page, and its properties are a form at the top.

### Crafted touches

1. **Gutter type marks.** The structure of the page is always visible in the left margin. It is like seeing the paragraph marks in a manuscript, and it makes block editing feel exact instead of magical.
2. **The query sentence.** Filters read as plain English that you can click and edit word by word, so a complicated AND/OR view stays understandable a month later.

Agent provenance: blocks Ada wrote get a small mono `a` in the gutter until you edit them. The strip counts them ("a: 1"), and clicking the count takes you to each one.

### Trade-offs

It looks busy in screenshots and can feel like work when you only want to jot something down. Small text is a real cost on long writing sessions. The permanent gutter takes horizontal space on a phone. And it asks you to learn things. People who never use the keyboard get a cramped app with no upside.

---

## Concept 2: Margin

*Minimal and spacious, writing-first, the chrome disappears. Sibling of Paper.*

### Philosophy and feeling

Margin starts from the idea that most of the time you are just reading or writing one page, and everything else is a distraction you didn't ask for. You get a single centred column of text on a warm page, and nothing else. The sidebar, properties, views and sync are all still there, but they live *off the page*, in the margins and edges, and they only appear when your pointer or thumb goes looking for them. It should feel like a good notebook on a clean desk: unhurried and quiet, and a little bookish. Its default theme, **Folio**, is a lighter, airier cousin of Paper: warm white #FBF8F2 (not sand), ink #1F1D1A, hairline #E4DDD0. Its night is Paper's Warm Night.

### Mac main screen

```
┌────────────────────────────────────────────────────────────────────────────────────┐
│ ·                                                                                  │ ← left edge: tree slides out on hover
│                                                                                    │
│                         Projects  ›  Calm Notes                                    │ ← breadcrumb, 40% ink, fades while typing
│                                                                                    │
│                         Design review                                              │
│                         Doing · due Saturday · Calm                                │
│                                                                                    │
│                         We agreed the board should group by status,                │
│                         not owner. The owner is always me.                         │
│                                                                                    │
│                         Open questions                                             │
│                    ⠿    ○ Pick a code theme                                        │ ← handle appears only for the hovered block
│                         ○ Mermaid in dark mode?                                    │
│                                                                                    │
│                         Tasks — in progress                             Board  ⌄   │
│                         Todo            Doing           Done                       │
│                         Icon set        Sync UI         Search                     │
│                         Search filters  Board                                      │
│                                                                                    │
│                                                                                ·   │ ← sync dot, bottom-right corner
└────────────────────────────────────────────────────────────────────────────────────┘
```

There is no permanent chrome. Moving the pointer to the left edge, or pressing ⌘\, slides out the **shelf**: the page tree on the same warm paper, separated from the page only by a hairline. ⌘K opens a single centred search field, like the first line of a new page. Properties sit under the title as one quiet line of prose ("Doing · due Saturday · Calm"). Clicking it unfolds the full property list in place, pushing the text down rather than opening a panel.

### Database view (board)

```
   Reading list                                    Board · Table · Calendar · List
   unread, newest first                                                      ⌄ filter

   To read                    Reading                    Finished
                                                         
   The Overstory              Middlemarch                Piranesi
   Powers · novel             Eliot · novel              Clarke · novel
                                                         
   A Pattern Language         
   Alexander · architecture   
```

No card borders, no column backgrounds. Columns are defined by their whitespace and their headings alone. A card is a title plus one line of secondary ink. On hover, a card gets a barely-there surface (3% ink).

### Typography

- **Literata** for reading: body 19/31, weight 400. Literata has true optical sizes, so use the small-text optical size for body.
- Page title: Literata at its display optical size, 40/48, weight 400 (not bold). Size alone carries the hierarchy, as it does in Paper.
- H1 28/36 400. H2 22/30 italic 400. H3 19/31, weight 600 small caps.
- **Atkinson Hyperlegible** for UI only (shelf, menus, property lines, table cells): 14/20, and 12/16 for labels.
- The column measure is capped at 66 characters (about 640px), whatever the window size.
- Code: Geist Mono 15/24 on a 3% ink wash.

### Colour and material

Almost no colour. Paper rules apply: no shadows, no gradients, no cards. Structure comes from space first and a hairline only when space isn't enough. Floating menus are drawn as paper with a 1px hairline border and no shadow. The accent (Paper's #C2410C by day, #E0A458 by night) means "now": the caret line, today's date in a calendar view, and today's daily note in the shelf. Select options are glyph-and-word ("◆ Doing"), and colour appears only as a 15% wash on hover. Text highlight is a soft marker band 60% of the line height tall, placed low like a real highlighter, in four quiet hues.

### Block editor feel

Blocks are invisible as boxes. Writing feels like a normal document. A drag handle (⠿) fades in at 30% ink only beside the block under the pointer, and the "+" only appears on an empty line. Pressing "/" opens a short, word-only menu set in Atkinson, with the five most-used types first and everything else reached by typing. Dragging lifts the block as faint text, and the drop point is a 1px ink line that spans the full measure.

Nesting is shown by indentation alone (28px), with no rules. Toggles use a small ▸ in the margin, *outside* the text column, so the left edge of the text stays clean. When you select across several blocks, the selection is inverted ink with soft 2px corners, so it looks like one continuous sweep instead of stacked boxes.

After 2 seconds of typing, the breadcrumb, property line and sync dot fade to 0%. The next pointer movement brings them back.

### Database views

- **Table:** no vertical rules, and only a single hairline under the header. Rows are separated by 12px of space. It reads like a nicely set table in a book. Long databases fade out at the bottom edge rather than showing a scrollbar.
- **Board:** shown above.
- **Calendar:** a month as a quiet grid of day numbers in Literata, with entries as plain lines of small text. Today's number carries the accent ring, exactly like Calm Calendar's Paper theme.
- **Timeline:** thin 4px ink bars on a pale ruler, with the label set *beside* the bar instead of inside it.
- **List:** a list of titles with one line of secondary ink each, like a table of contents.

View switching is a row of plain words in the top-right ("Board · Table · Calendar · List"). The current one is in ink and the others are in secondary ink. "⌄ filter" opens a sheet *beneath* the database heading where you build filters as indented lines of prose. An active filter shows as a subtitle under the database name ("unread, newest first"), which you can rename. Linked views inside pages look exactly like this, so a database feels like part of the writing.

### Mobile (Pixel 9a)

```
┌──────────────────────────┐
│                          │
│  Design review           │
│  Doing · due Sat · Calm  │
│                          │
│  We agreed the board     │
│  should group by status, │
│  not owner.              │
│                          │
│  Open questions          │
│  ○ Pick a code theme     │
│                          │
│                       ·  │
│ ─────────────────────── │
│   Aa   ○   •   ⤒   ⤓   ⌄ │ ← appears only while the keyboard is up
└──────────────────────────┘
```

The phone is where Margin is strongest. There is no app bar. Swiping right from the page edge (inside the gesture inset, not the system back zone, so it starts 24dp in) opens the shelf. Pulling down from the title opens search. Long-press a block to pick it up, then drag. The accessory row above the keyboard offers only a turn-into menu (Aa), to-do, bullet, and move up/down. Boards become one column at a time, and you swipe horizontally between columns, with the column name as a large heading. Tables become a list of row titles, and tapping opens the row as a page. Full table grids are a deliberate "landscape only" view.

### Crafted touches

1. **Wet ink.** A block you have changed since the last sync shows a hairline-thin mark in the left margin, like ink that hasn't dried yet. When Tower confirms the sync, the mark fades out over 600ms. Offline, the marks simply stay, and nothing nags you. The only other sync signal is the single dot in the corner (ink means synced, hollow means offline, a gently pulsing accent means syncing now). Sync is visible if you look, and invisible if you don't.
2. **Full stop.** Every page ends with a tiny centred ◆ after the last block, like the end mark in a magazine. It is the click target for "add block at end", and it is where backlinks live: hover it and "Referenced in 3 pages" unfolds beneath.

Agent provenance: pages and blocks Ada made carry a dotted underline on their first line until you edit or acknowledge them, and the property line reads "added by Ada".

### Trade-offs

Hidden chrome means hidden features. New users won't discover views, filters or the tree without being told, and many actions take one extra move. Big type and lots of white space mean fewer rows on screen, so large databases feel slow to scan. Borderless boards get mushy once a column has more than about 20 cards. And wide tables fight the 66-character measure: they have to break out of the column, which is a design compromise you will see.

---

## Concept 3: Broadsheet

*Bold and editorial, with a strong typographic voice. Sibling of Daylight, but louder.*

### Philosophy and feeling

Broadsheet makes your notes look like a publication you are editing. Every page has a masthead, a running head and real typographic contrast, with big confident headlines against comfortable body text. Navigation is organised as **sections** across the top, like a newspaper's, instead of a deep tree down the side, because most people's notes really have 5 to 8 top-level areas (Work, Home, Reading…). The deep tree still exists, but it is something you open, not something you stare at. It should feel energetic and proud: an app you enjoy opening, where your own notes look *worth reading*. It borrows Daylight's warmth and Manrope, then adds a serif with real presence.

### Mac main screen

```
┌────────────────────────────────────────────────────────────────────────────────────┐
│ CALM NOTES   Today   Work   Home   Reading   Garden   +           ⌕ Search ⌘K   ● │
│━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━│
│ WORK — PROJECTS — CALM NOTES                                     Thursday 11 Dec   │ ← running head, small caps
│                                                                                    │
│  ┌──────────────────────────────────────────────────────┐   IN THIS SECTION        │
│  │            [ duotone cover image ]                   │   Design review   ◆      │
│  └──────────────────────────────────────────────────────┘   Sync protocol          │
│                                                             Icon brief             │
│  Design review                                              Roadmap                │
│  ◆ DOING  ·  DUE SAT 14 DEC  ·  ■ CALM                     ────────────           │
│                                                             CITED BY               │
│  We agreed the board should group by status, not owner.     Weekly plan            │
│                                                             Calm roadmap           │
│  Open questions                                                                    │
│  1  Pick a code theme                                       ────────────           │
│  2  Mermaid in dark mode?                                   OUTLINE                │
│                                                             Open questions         │
│  ─── TASKS — IN PROGRESS ─────────────── Table Board Cal ─  Tasks                  │
│  TODO 4             DOING 2             DONE 9                                     │
│  Icon set           Sync UI             Search                                     │
└────────────────────────────────────────────────────────────────────────────────────┘
```

The layout is a **masthead** with section tabs, then a two-column **spread**: the text column (about 680px), plus a 240px **rail** on the right holding sibling pages ("In this section"), backlinks ("Cited by") and the outline. The full page tree opens from the "CALM NOTES" wordmark as a large overlay index, laid out like a book's contents page in several columns, with drag-to-reparent inside it. Search (⌘K) is a full-width band that drops from the masthead.

### Database view (table)

```
 ═══════════════════════════════════════════════════════════════════════
  Reading                                          61 books · 14 unread
  ───────────────────────────────────────────────────────────────────────
  TABLE   board   calendar   timeline   list      filter: unread ▾
  ───────────────────────────────────────────────────────────────────────
  TITLE                       AUTHOR          SHELF        RATING   ADDED
  The Overstory               Richard Powers  ○ To read        —    3 Dec
  Middlemarch                 George Eliot    ◆ Reading    ★★★★☆   21 Nov
  A Pattern Language          C. Alexander    ○ To read        —    2 Nov
 ═══════════════════════════════════════════════════════════════════════
```

The heavy double rules above and below are the signature of a database here. They are the "box" the data lives in, the way a newspaper frames a stock table.

### Typography

- **Display: Fraunces** (OFL, variable, with "softness" and "wonk" axes). Page titles 48/52, weight 600, soft 50, tracking −0.015em.
- H1 32/38 Fraunces 600. H2 24/30 Fraunces 500.
- **Body: Literata 18/29**, weight 400, for the reading text, so a page reads as an article.
- **UI labels and property lines: Manrope** 12/16, weight 700, uppercase, tracking +0.08em. Running heads use the same style at 11px.
- Tables: Manrope 14/22 for text, Atkinson Hyperlegible's tabular figures for numbers.
- Section tabs in the masthead: Manrope 15, weight 600. The current tab gets a 3px ink underline.
- Fraunces is the only new font family. If one new family is one too many, Literata's display optical size can stand in, at the cost of some personality.

### Colour and material

Strong ink, warm paper and *one* colour per section. Backgrounds use Daylight's #F7F5F0 by day and #10131F by night. Each top-level section picks a **section colour** from a curated set of 6 (oxblood, ink blue, moss, ochre, plum, slate), and it is used sparingly: on the masthead tab underline, the drop-cap rule, and the cover duotone. This is the boldest use of colour in the suite, but it is still just one hue per screen. The sun-amber accent is kept for "now" only: today's tab, today in calendars and timelines, and active sync.

Surfaces are flat, structured by rules: 1px hairlines inside a database and 3px double rules around it. Floating menus use Daylight's frosted surface (background blur, 14px radius, soft shadow), so they feel like layers over the printed page. Dark mode stays editorial: deep blue-black paper, warm off-white ink (#E8E6F0), and section colours lifted 20% in lightness.

### Block editor feel

Blocks get a **numbered margin**. When hovered, a block shows a small handle in the left margin set as a section mark (§) in Manrope. Drag it to move the block. Numbered lists use hanging Fraunces numerals in the margin. Headings get generous space above them (1.5× line height) and none below, so they visibly belong to what follows.

The slash menu is a two-column frosted panel: on the left, categories in caps ("TEXT", "MEDIA", "DATA", "EMBED"); on the right, items with a one-line description and a tiny preview of how the block will look. Callouts are set like a pull-quote, between rules in Fraunces italic, instead of a coloured box. Quotes get a hanging opening quote mark in the section colour. Toggles look like collapsed "continued on…" sections: a caps label, then a ▸, then a line count ("4 lines"). Nesting indents 24px and adds a 2px section-colour rule at the deepest open level only. Code blocks are full-bleed to the text column, dark ink background in both modes, Geist Mono 14/22, with the language set as a caps label at the top-left.

### Database views

- **Table:** shown above. Caps column headers, no vertical rules, numbers right-aligned, and the active sort column's header underlined.
- **Board:** columns read as newspaper columns. Caps header with count, then cards as headline (Manrope 15/600) plus standfirst (a 2-line excerpt of the row's body in Literata 13), separated by hairlines rather than boxed. A card with a cover image shows it in duotone.
- **Calendar:** an **almanac**. The month name is huge in Fraunces, day numbers are in the corners of cells, and entries are short caps-headed lines. The current week is in ink and other weeks in secondary ink.
- **Timeline:** horizontal bars in the section colour at 30% with a solid 2px left edge, labelled in caps, with a ruled month header like a printed schedule.
- **List:** an index. Title in Literata, properties as small caps on the same baseline, with dot leaders between them, like a book's table of contents.

View names sit in a caps row, with the current one bolder and in ink. Filters live in a frosted dropdown ("filter: unread ▾"). The summary line in the database's header ("61 books · 14 unread") updates live with the filter, which tells you instantly what the filter is doing.

### Mobile (Pixel 9a)

```
┌──────────────────────────┐
│ Today Work Home Reading ›│ ← sections scroll sideways
│━━━━━━━━━━━━━━━━━━━━━━━━━━│
│ WORK — CALM NOTES        │
│ [ duotone cover ]        │
│ Design                   │
│ review                   │
│ ◆ DOING · SAT · ■ CALM   │
│                          │
│ We agreed the board      │
│ should group by status.  │
│ ─── TASKS ─── Board ▾ ── │
│ TODO 4 │ DOING 2 │ DONE  │
│ Icons  │ Sync UI │ …     │
│──────────────────────────│
│  ⌕        ＋        ≡    │ ← search · new · index
└──────────────────────────┘
```

Section tabs become a horizontally scrolling masthead. The right rail (siblings, backlinks, outline) moves to the bottom of the page as a "Further reading" section. A three-button bottom bar sits above the gesture area: search, new page, and the index overlay. Editing works by tapping a block to reveal a floating caps toolbar beside it. Drag-to-reorder is long-press. Page titles drop to 32/36 Fraunces and break across lines on purpose for impact. Boards show 2.5 columns so you can see that more exist off to the side.

### Crafted touches

1. **Duotone covers.** Every cover image, and every image in a board card, is shown in duotone, mapped from the theme's paper to the section's colour. It is done with a CSS filter on Mac and a colour-matrix filter in Compose. Your random screenshots and photos suddenly look like one designed publication, and colour stays under control. Clicking the image shows the original.
2. **Running head and dateline.** A small-caps running head at the top shows where you are, like the header of a book page. At the very bottom of each page there is a **dateline**: *"Filed 3 Dec · revised 11 Dec 14:02 · on Tower"*. That one line covers created/modified dates and sync state (it reads "on this Mac only" when offline), and for Ada's pages it says *"Filed by Ada"*. Provenance becomes a byline, which is exactly how a publication would do it.

### Trade-offs

It is the loudest member of a family called "Calm", and that is a real tension. Big titles and the right rail eat space: on a 13" screen you see fewer blocks than in either other concept. Section-based navigation breaks down if you have 15 top-level areas, or none. Duotone can hide important information in screenshots, such as a red error. And maintaining a new display font plus a section-colour system is ongoing design debt that the other two concepts don't carry.

---

## Side by side

| | Switchboard | Margin | Broadsheet |
|---|---|---|---|
| Layout | three panes + command strip | one column, chrome at the edges | masthead + text column + rail |
| Type | Geist Sans / Mono | Literata + Atkinson | Fraunces + Literata + Manrope |
| Theme | Instrument | Folio (new, Paper family) | Daylight-based, section colours |
| "Now" accent means | the live block, syncing | the caret line, today | today, syncing |
| Sync shown as | status in the strip | wet-ink marks + a dot | the dateline |
| Best at | big databases, keyboard use | writing and reading | making notes a pleasure to browse |
| Worst at | casual jotting | discovering features | screen space, calm |

A plausible blend, if none of these wins outright: Margin's editor and wet-ink sync, Switchboard's query sentence and gutter marks (shown only on hover), and Broadsheet's dateline for provenance.
