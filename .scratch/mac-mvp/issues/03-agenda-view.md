# Agenda view

Status: resolved

## What

A scrolling list of upcoming occurrences grouped by date (date headings in Literata, hairline between days), starting from today.

## Context

Needs a range strategy: fetch e.g. 60 days at a time from `get_occurrences` and load more on scroll.

## Acceptance criteria

- [ ] "Agenda" in the header switcher works.
- [ ] Days without events are skipped; today's heading is marked with the accent ring style.
- [ ] Each row: glyph, time (or "All day"), title, location.

## Comments

## Answer

Built `src/lib/components/AgendaView.svelte`. Starts at the selected date (T = today), loads 60 days via `get_occurrences` and extends by 60 days each time the end of the list scrolls into view (IntersectionObserver), up to 3 years. Days come from `daySegments`, empty days are skipped. Sticky day band headings ("Friday 11 December", year added when not this year) in Literata; today's number gets the accent ring and today's list has an accent current-time marker between past and upcoming events. Rows: time (– end) · glyph · title · location (secondary); "All day" and ←/→ for multi-day/overnight. Verified in the browser (scrolled to August 2027).
