// Telemetry: an instrument panel (.scratch/calm-dashboard/mockups/telemetry.html):
// a grid of hairline panels on light grey, Geist and Geist Mono, every panel
// stamped with its source. Signal orange for what runs, red for gaps and flags.
import "@fontsource/geist/400.css";
import "@fontsource/geist/500.css";
import "@fontsource/geist/600.css";
import "@fontsource/geist-mono/400.css";
import "@fontsource/geist-mono/500.css";
import "@fontsource/geist-mono/600.css";
import type { ThemeTokens } from "../types";

export const telemetryTokens: ThemeTokens = {
  scheme: "light",
  colours: {
    bg: "#F8F9F7",
    band: "#EDEFEE",
    ink: "#101214",
    ink2: "#565D63",
    ink3: "#8D949A",
    hair: "#CBD0D3",
    hair2: "#E3E6E7",
    accent: "#E8501A",
    "accent-dim": "#FFF1EA",
    "on-accent": "#F8F9F7",
    red: "#C2361B",
    night: "#EDEFEE",
  },
  fonts: {
    display: "'Geist', system-ui, sans-serif",
    body: "'Geist', system-ui, sans-serif",
    mono: "'Geist Mono', ui-monospace, monospace",
  },
};
