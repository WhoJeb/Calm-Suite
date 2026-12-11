// Lantern: dim and warm, readable at 3 a.m. from across the room
// (.scratch/calm-dashboard/mockups/lantern.html). No white anywhere.
import "@fontsource/manrope/300.css";
import "@fontsource/manrope/400.css";
import "@fontsource/manrope/500.css";
import "@fontsource/manrope/600.css";
import "@fontsource/atkinson-hyperlegible/400.css";
import "@fontsource/atkinson-hyperlegible/700.css";
import "@fontsource/geist-mono/400.css";
import "@fontsource/geist-mono/500.css";
import type { ThemeTokens } from "../types";

export const lanternTokens: ThemeTokens = {
  scheme: "dark",
  colours: {
    bg: "#0B0907",
    band: "#110E0B",
    ink: "#C9B79C",
    ink2: "#8C7C66",
    ink3: "#5C5044",
    hair: "#241E18",
    hair2: "#1A1612",
    accent: "#CF8D45",
    "accent-dim": "#7A5530",
    "on-accent": "#0B0907",
    red: "#B0533A",
    night: "#070504",
  },
  fonts: {
    display: "'Manrope', system-ui, sans-serif",
    body: "'Atkinson Hyperlegible', system-ui, sans-serif",
    mono: "'Geist Mono', ui-monospace, monospace",
  },
};
