# Quick add (⌘K)

Status: resolved

## What

A ⌘K command bar where typing natural text like "Lunch with Sam tomorrow 12:30" creates an event, with a live preview of the parsed date/time/calendar before pressing Return.

## Context

- Parsing must be local (no network). Decide whether parsing lives in Rust (shared with other platforms later) or TypeScript.
- Should also accept "every 2nd Tuesday" style repeat phrases mapping to the same RRULEs the repeat picker produces.

## Acceptance criteria

- [ ] ⌘K opens; Esc closes; Return creates.
- [ ] Preview shows exactly what will be saved.
- [ ] Unparseable input falls back to opening the full editor with the title filled in.

## Comments

## Answer

Parsing lives in TypeScript (`src/lib/quickAdd.ts`, pure, on-device; 72 vitest cases in `quickAdd.test.ts`); the bar is `src/lib/components/QuickAdd.svelte` (⌘K opens/closes, Esc closes, Return creates). The preview shows exactly what is saved (title, date/time, repeat, location, calendar, labels, unknown #tags).

Understands: today/tonight/tomorrow/day after tomorrow, weekdays (next one, today included), "next fri" (Friday of next week), next week/month, in N days/weeks/months, "23 Dec", "Dec 23rd 2027", "23/12" (day first), ISO; ranges "23 Dec - 2 Jan", "23-26 Dec", "fri - sun" (all-day, inclusive); times 1pm, 9:30, 18:00, noon, midnight, "at 3" (bare 1–6 = pm), ranges 9-11am / 2-4pm / 14:00-15:30 / from 9 to 5 / between 1pm and 2pm (overnight ends roll to the next day); durations for 45m / 1h30 / 1.5 hours / an hour / half an hour / 3 days; repeats daily, every N days, weekdays, weekend, weekly, every other week, fortnightly, every tuesday, every mon, wed and fri, monthly, every 2nd tuesday / last friday (FREQ=MONTHLY;BYDAY=2TU, same rules as the repeat picker), yearly, plus "until <date>" / "N times"; `@location` to the end; `#calendar` (exact, then prefix) else label. Commands: today, month/week/day/agenda, go to <date> / go to march 2027.

Input without any date/time opens the full editor with title, location, calendar and labels filled in (EventEditor got an optional `prefill` prop). Verified in the browser.
