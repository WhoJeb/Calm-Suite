# ADR 0011: Calm Maps gets a second look, Nitro (street-racing), as the default, with Meridian one switch away

Status: accepted, 2026-12-20
Context: Calm Maps. Builds on ADR 0004 decision 2 (map styles built from one template by `tools/map-style/build_styles.py`) and ADR 0009 (Driver mode). Mockups: `.scratch/calm-maps/nitro-theme/index.html` (8 screens, rendered to `images/`).

## Context

Every Calm app uses Meridian (navy, peach, Inter). For Calm Maps the user asked for a street-racing look as well, inspired by racing games but copying no game's names, logos or art: "Nitro". They saw the mockups and asked for it as another theme, with a setting to switch, and said earlier that it should be the app's default.

## Decision

1. **Two looks, one switch.** Layers → Look offers Nitro (in three colourways: Nitro orange + cyan, Underglow pink + violet, Volt lime + cyan) and Meridian. Nitro is the default. Meridian still follows the phone's dark/light setting; Nitro is always dark. The choice is kept on the phone (`ThemeSettings`, like `LayerSettings`).
2. **Same screens, different skin.** Nothing moves; only colours, corners, type and the map change. The palette is the same `MeridianColors` shape with Nitro's values, plus `nitro`, `mapStyle`, `danger` and `glow`, so every screen picks it up through `M.colors`.
3. **Corners.** `CalmShape` replaces `RoundedCornerShape`: round in Meridian; in Nitro, cut at the top-left and bottom-right. Dots, rings and round icon buttons stay round.
4. **Type.** In Nitro, big titles and numbers (`Inter.display`, `M.type.title`, buttons) use the phone's condensed italic (Roboto Condensed, `sans-serif-condensed`). Labels and chips use upright condensed capitals. Reading text stays Inter. Nothing is bundled or downloaded.
5. **Map.** `build_styles.py` also writes `nitro.json`, `nitro-underglow.json`, `nitro-volt.json` and `nitro-satellite.json`. They are the same template: an asphalt-black map, street names in spaced capitals, freeways with a faint glow and a dashed centre line in the colourway's colour, and the chosen route as a glowing neon line with a white core. The style's `calm:colors` carries the look's colours for the app's own images (pins, the you-are-here marker).
6. **Driving.** The turn card, Then card and speed ring take the look's colours. The speed ring's road-sign face stays a sign. Nitro's "Chase-cam while driving" switch (on by default) tilts the map to MapLibre's 60° limit while navigating and in Driver mode. "Glow and speed lines" turns off the glow on lines.
7. **Racetrack.** Every style can draw Driver mode's track and racing line (ADR 0009 amendment 2026-12-20 (3)) in the look's colours.

## Consequences

- **The mockups' speed streaks and the turn card's diagonal stripes aren't in the app yet.** They are decoration; "Glow and speed lines" is ready for them.
- **Roboto Condensed is not the mockups' Saira Condensed.** It's close, and it's on every Android phone. Bundling Saira (open licence) would match the mockups exactly if wanted.
- **Some fixed colours stay Meridian's** in places not drawn in the Nitro mockups (a few previews and sheets with their own colours). They read fine on Nitro's dark ground and can be moved over as they come up.
- **Styles are generated.** Edit `build_styles.py`, never the JSON. `MeridianStyleTest` checks every style, Nitro's included.
