import type { Component } from "svelte";
import type { Snapshot } from "../snapshot";

/**
 * A theme's colours and fonts. Every key becomes a CSS custom property on the
 * page root (`bg` → `--bg`), so shared pieces (the settings page, the switcher,
 * freshness dots) draw in the current theme without knowing which it is.
 */
export interface ThemeTokens {
  scheme: "dark" | "light";
  colours: {
    bg: string; // page
    band: string; // raised areas (inputs, the settings page's rows)
    ink: string; // main text, never pure white
    ink2: string; // secondary
    ink3: string; // tertiary, captions
    hair: string; // rules
    hair2: string; // fainter rules
    accent: string; // now / running / stale
    "accent-dim": string;
    "on-accent": string; // text on an accent fill
    red: string; // gaps, overruns, flags
    night: string; // after-midnight field on the timeline
  };
  fonts: { display: string; body: string; mono: string };
}

export interface Theme {
  id: string;
  name: string;
  /** Draws the whole page; `snapshot` is its only prop (spec §10). */
  component: Component<{ snapshot: Snapshot }>;
  /** Dark (or only) tokens. */
  tokens: ThemeTokens;
  /** Light tokens, for a theme that follows the system's light/dark preference (spec §10). */
  light?: ThemeTokens;
}

/** The tokens to paint with: a theme's light set when it has one and the system prefers light. */
export function tokensFor(theme: Theme, prefersLight: boolean): ThemeTokens {
  return prefersLight && theme.light ? theme.light : theme.tokens;
}

/** The CSS custom properties for a theme, as a style string for the page root. */
export function tokenStyle(t: ThemeTokens): string {
  const vars = Object.entries(t.colours).map(([k, v]) => `--${k}:${v}`);
  vars.push(`--font-display:${t.fonts.display}`, `--font-body:${t.fonts.body}`, `--font-mono:${t.fonts.mono}`);
  vars.push(`color-scheme:${t.scheme}`);
  return vars.join(";");
}
