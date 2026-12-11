// Logbook: the Paper look by daylight (.scratch/calm-dashboard/mockups/logbook.html):
// sand paper, ink, hairlines, Literata for numbers and headings. One accent, for
// what is running now.
import "@fontsource/literata/300.css";
import "@fontsource/literata/400.css";
import "@fontsource/literata/400-italic.css";
import "@fontsource/literata/500.css";
import "@fontsource/atkinson-hyperlegible/400.css";
import "@fontsource/atkinson-hyperlegible/700.css";
import type { ThemeTokens } from "../types";

export const logbookTokens: ThemeTokens = {
  scheme: "light",
  colours: {
    bg: "#EFE9DF",
    band: "#E5DDD0",
    ink: "#1A1A1A",
    ink2: "#5E584D",
    ink3: "#8C8475",
    hair: "#D3C9B6",
    hair2: "#E0D8CA",
    accent: "#C2410C",
    "accent-dim": "#D9A285",
    "on-accent": "#EFE9DF",
    red: "#C2410C",
    night: "#E5DDD0",
  },
  fonts: {
    display: "'Literata', Georgia, serif",
    body: "'Atkinson Hyperlegible', system-ui, sans-serif",
    mono: "'Literata', Georgia, serif",
  },
};
