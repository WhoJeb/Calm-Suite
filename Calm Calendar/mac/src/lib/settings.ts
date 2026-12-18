// Constants shared by the UI. Preferences the user can change live in prefs.svelte.ts.

import glyphs from "./glyphs.json";

/**
 * The glyphs a calendar can carry (kept for the other Calm apps, which use them
 * as the calendar's mark). New calendars get one that isn't taken yet.
 * Single source: glyphs.json, which the Rust side also reads (store.rs).
 */
export const GLYPHS: readonly string[] = glyphs;
