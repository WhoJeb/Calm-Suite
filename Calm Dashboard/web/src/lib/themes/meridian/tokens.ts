// Meridian: the suite's look (Calm Calendar v2), dark by night and light by day
// following the system preference. Colours are design/tokens.json →
// themes.meridian (night = dark, day = light); Inter is bundled, nothing is fetched.
import "@fontsource-variable/inter";
import type { ThemeTokens } from "../types";

const fonts = {
  display: "'Inter Variable', 'Inter', system-ui, sans-serif",
  body: "'Inter Variable', 'Inter', system-ui, sans-serif",
  mono: "'Inter Variable', 'Inter', system-ui, sans-serif",
};

export const meridianDark: ThemeTokens = {
  scheme: "dark",
  colours: {
    bg: "#0B1420",
    band: "#0E1826",
    ink: "#F3F0EC",
    ink2: "#8B96A4",
    ink3: "#5C6878",
    hair: "#293A4B",
    hair2: "#1A2737",
    accent: "#FFB99F",
    "accent-dim": "#473D3F",
    "on-accent": "#2A1A14",
    red: "#D9607F",
    night: "#0E1826",
  },
  fonts,
};

export const meridianLight: ThemeTokens = {
  scheme: "light",
  colours: {
    bg: "#F6F3EE",
    band: "#EDE8E0",
    ink: "#0B1420",
    ink2: "#556171",
    ink3: "#8A93A0",
    hair: "#DCD5CA",
    hair2: "#E8E2D8",
    accent: "#FFB99F",
    "accent-dim": "#FBE3D9",
    "on-accent": "#2A1A14",
    red: "#C24A69",
    night: "#EDE8E0",
  },
  fonts,
};
