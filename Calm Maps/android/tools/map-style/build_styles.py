#!/usr/bin/env python3
"""
Builds the Meridian map styles (ADR 0004 decision 2) from ONE template, so dark, light and satellite never drift:

    python3 tools/map-style/build_styles.py          # from "Calm Maps/android"

Writes app/src/main/assets/styles/meridian-dark.json, meridian-light.json and meridian-satellite.json, and Nitro's
(ADR 0011): nitro.json, nitro-underglow.json, nitro-volt.json and nitro-satellite.json.
Edit the palettes or `template()` here, never the JSON files.

The styles read the Protomaps basemap tile schema (layers earth, water, landuse, roads, buildings, places, pois;
https://docs.protomaps.com/basemaps/layers), the schema a city download's map.pmtiles uses (ADR 0005), so the
same style draws online tiles and an offline file. The app swaps the `protomaps` source URL at load time
(MapSources.kt); the URL written here is only the default. Colours, widths and type come from the map drawing in
Calm Maps/design/mockups.html: its --m-* variables and .m-* classes, measured at the Home screen's scale
(about zoom 16, where a mockup block is ~110 units and the drawing is shown at 0.65).

Glyphs are the app's own Inter (build_glyphs.py), served from assets. Icons named here (poi-*) are drawn by the
app at load time from styles/icons.json (MapIcons.kt); there is no sprite sheet.
"""
import json
import os

HERE = os.path.dirname(os.path.abspath(__file__))
ANDROID = os.path.dirname(os.path.dirname(HERE))
OUT = os.path.join(ANDROID, "app/src/main/assets/styles")

# The default online source. Same value as MapSources.BASEMAP_URL; the app overrides it either way.
BASEMAP_URL = "pmtiles://https://build.protomaps.com/20260811.pmtiles"
BASEMAP_ATTRIBUTION = '<a href="https://protomaps.com">Protomaps</a> © <a href="https://openstreetmap.org/copyright">OpenStreetMap</a>'
SATELLITE_TILES = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"
SATELLITE_ATTRIBUTION = "Powered by Esri. Source: Esri, Vantor, Earthstar Geographics, and the GIS User Community"
GLYPHS = "asset://glyphs/{fontstack}/{range}.pbf"

SEMIBOLD, BOLD, ITALIC = ["Inter-SemiBold"], ["Inter-Bold"], ["Inter-SemiBoldItalic"]

# --- Palettes: the mockup's --m-* variables (dark is :root, light is .light) -------------------------------
DARK = {
    "street": "#1B2A3B", "block": "#0F1A27", "main": "#2B3E54", "mainc": "#0F1A27", "sec": "#24364A",
    "park": "#10291F", "parkpath": "#173A2C", "water": "#0D2F3A", "rail": "#2E4055", "raildash": "#4A5D72",
    "lbl": "#7D8999", "halo": "#0F1A27", "sub": "#5F6E80", "parklbl": "#4E8A6E", "waterlbl": "#4C8C97",
    "poi": "#22344A", "poiic": "#8B96A4",
    # Not in the mockup (it has no buildings or borders): kept a step off the block so they stay quiet.
    "building": "#121F2E", "boundary": "#3A4D62",
}
LIGHT = {
    "street": "#FBF8F2", "block": "#E7E0D2", "main": "#FFFFFF", "mainc": "#D6CBB6", "sec": "#FFFFFF",
    "park": "#CDDABF", "parkpath": "#DDE6D1", "water": "#B4D0D4", "rail": "#C9BEAA", "raildash": "#F7F3EB",
    "lbl": "#6E675B", "halo": "#F3EEE5", "sub": "#8E8574", "parklbl": "#557A4E", "waterlbl": "#4F7F86",
    "poi": "#FFFFFF", "poiic": "#5E584D",
    "building": "#E1D9C9", "boundary": "#B9AD97",
}
# Meridian UI colours the app draws its own map images with (pins, markers, POI discs); see MapIcons.kt.
# "line" is the chosen route's colour and "danger" the racing line's braking colour.
UI_DARK = {"bg": "#0B1420", "surface": "#172435", "ink": "#F3F0EC", "ink2": "#8B96A4", "peach": "#FFB99F",
           "teal": "#9DDCDE", "terra": "#CF6A50", "line": "#FFB99F", "danger": "#E5484D"}
UI_LIGHT = {"bg": "#EFE9DF", "surface": "#F7F3EB", "ink": "#1A1A1A", "ink2": "#5E584D", "peach": "#F29B7A",
            "teal": "#2F8F93", "terra": "#CF6A50", "line": "#F29B7A", "danger": "#D93A3F"}

# --- Nitro (ADR 0011): the street-racing look, nitro/nitro-theme mockups ----------------------------------------
# An asphalt-black map; freeways get a faint glow and a dashed orange centre line; street names in spaced capitals.
NITRO = {
    "street": "#151821", "block": "#0A0C11", "main": "#232733", "mainc": "#05060A", "sec": "#1C1F29",
    "park": "#0B1712", "parkpath": "#122A1D", "water": "#07131E", "rail": "#1C2029", "raildash": "#343949",
    "lbl": "#6A7284", "halo": "#0A0C11", "sub": "#4E5566", "parklbl": "#3B7A57", "waterlbl": "#2D7A95",
    "poi": "#1A1D27", "poiic": "#868C9C", "building": "#0E1016", "boundary": "#343949",
    "hwline": "#FF6B1A", "caps": True,
}
UI_NITRO = {"bg": "#06070B", "surface": "#10121A", "ink": "#F4F5F8", "ink2": "#868C9C", "peach": "#FF6B1A",
            "teal": "#2BE6FF", "terra": "#FF4D2E", "line": "#2BE6FF", "danger": "#FF2B45", "glow": True}
NITRO_COLOURWAYS = {
    "nitro": (NITRO, UI_NITRO),
    "nitro-underglow": ({**NITRO, "block": "#0B0A12", "street": "#18141F", "main": "#262133", "sec": "#1E1A29",
                         "park": "#0F0E19", "water": "#0C0920", "halo": "#0B0A12", "hwline": "#FF2E93", "lbl": "#6E6580"},
                        {**UI_NITRO, "bg": "#07060C", "surface": "#110F1A", "peach": "#FF2E93", "teal": "#A66BFF",
                         "line": "#A66BFF"}),
    "nitro-volt": ({**NITRO, "block": "#090C0A", "street": "#141A16", "main": "#212924", "sec": "#1A201C",
                    "park": "#0C170F", "water": "#06131A", "halo": "#090C0A", "hwline": "#C6FF1A", "lbl": "#647064"},
                   {**UI_NITRO, "bg": "#060806", "surface": "#0F130F", "peach": "#C6FF1A"}),
}

# Labels over photos: ink on a dark halo, whatever the phone's theme.
SATELLITE = {"lbl": "#F3F0EC", "halo": "#0B1420", "sub": "#F3F0EC", "waterlbl": "#9DDCDE", "parklbl": "#B9E3C6"}

SRC = "protomaps"


# --- Helpers ---------------------------------------------------------------------------------------------------

def zoom(*stops, base=1.5):
    """Width/size by zoom: zoom(12, 1, 16, 5) -> exponential interpolation through those stops."""
    return ["interpolate", ["exponential", base], ["zoom"], *stops]


def widen(width, px):
    """A zoom() width with [px] added at every stop (a zoom curve can't be wrapped in "+")."""
    head, stops = width[:3], width[3:]
    return head + [v + px if i % 2 else v for i, v in enumerate(stops)]


def kind(*kinds):
    return ["in", ["get", "kind"], ["literal", list(kinds)]]


def detail(*details):
    return ["in", ["get", "kind_detail"], ["literal", list(details)]]


# Newer MapLibre releases report Multi* geometry types, older ones only the singular: accept both.
LINES = ["in", ["geometry-type"], ["literal", ["LineString", "MultiLineString"]]]
POINTS = ["in", ["geometry-type"], ["literal", ["Point", "MultiPoint"]]]
POLYGONS = ["in", ["geometry-type"], ["literal", ["Polygon", "MultiPolygon"]]]
NOT_TUNNEL_OR_BRIDGE = ["all", ["!", ["has", "is_tunnel"]], ["!", ["has", "is_bridge"]]]

# Label language (spec "Map label language"): the English name where OpenStreetMap has one, else the local name.
# Every label in every style reads its text through NAME. The Protomaps 4.x builds carry `name` (the local name)
# and `name:<lang>` for 41 languages including `name:en`; `pgf:name:*` exists only for Devanagari (Hindi, Marathi,
# Nepali) as pre-shaped glyphs for a special font stack, so it isn't used. Checked on build 20260811 (4.15.1):
#   - Chongqing: 41 of 65 places, 128 of 264 road names and both rivers have a different `name:en`
#     (重庆市 -> Chongqing, 长江一路 -> Changjiang 1st Road), so they read in English.
#   - Australia: in tiles over Melbourne, Sydney, Brisbane, Perth, Hobart, Darwin, Uluru and regional Victoria, no
#     feature's `name:en` differs from its `name`, so Australian labels are unchanged.
# A local name in a script Inter lacks (Chinese, with no `name:en`) is drawn by MapLibre's local CJK font.
NAME = ["coalesce", ["get", "name:en"], ["get", "name"]]

# Street types shortened as the mockup writes them ("King St", "Enmore Rd"): the common Australian forms from
# :core's StreetTypes, applied to the last word of a road's name only.
STREET_TYPES = [
    ("Street", "St"), ("Road", "Rd"), ("Avenue", "Ave"), ("Highway", "Hwy"), ("Parade", "Pde"),
    ("Crescent", "Cres"), ("Court", "Ct"), ("Drive", "Dr"), ("Place", "Pl"), ("Terrace", "Tce"), ("Close", "Cl"),
    ("Boulevard", "Bvd"), ("Lane", "La"), ("Esplanade", "Esp"), ("Circuit", "Cct"), ("Grove", "Gr"),
    ("Square", "Sq"), ("Freeway", "Fwy"), ("Motorway", "Mwy"), ("Parkway", "Pkwy"),
]


def road_name():
    n = ["var", "n"]
    cases = ["case"]
    for full, short in STREET_TYPES:
        cut = len(full) + 1  # with the space before it
        cases += [
            ["all", [">", ["length", n], cut], ["==", ["slice", n, ["-", ["length", n], cut]], " " + full]],
            ["concat", ["slice", n, 0, ["-", ["length", n], cut]], " " + short],
        ]
    cases.append(n)
    return ["let", "n", ["to-string", NAME], cases]


def mix(a, b, t):
    """Colour t of the way from a to b (hex)."""
    pa = [int(a[i:i + 2], 16) for i in (1, 3, 5)]
    pb = [int(b[i:i + 2], 16) for i in (1, 3, 5)]
    return "#" + "".join(f"{round(x + (y - x) * t):02X}" for x, y in zip(pa, pb))


# Road classes: (id, filter, fill colour key, fill width, casing width or None, min zoom)
# Widths in px at zoom 16 follow the mockup at the Home scale (0.65): street gap 8 -> ~5 px; secondary
# stroke 11 / casing 15 -> 7 / 10 px; main stroke 17 / casing 22 -> 11 / 14 px.
def road_classes():
    return [
        ("service", ["all", kind("minor_road"), detail("service", "parking_aisle")], "street",
         zoom(14, 0.5, 16, 2.6, 18, 9), None, 14),
        ("minor", ["any", ["all", kind("minor_road", "other"), ["!", detail("service", "parking_aisle")]],
                   ["all", kind("path"), detail("pedestrian")]], "street",
         zoom(12, 0.5, 14, 1.8, 16, 5.8, 18, 18), None, 12),
        ("link", ["has", "is_link"], "sec",
         zoom(13, 0.8, 16, 5.5, 18, 15), zoom(13, 1.4, 16, 8, 18, 19), 13),
        ("secondary", ["all", kind("major_road", "medium_road"), detail("tertiary", "tertiary_link"), ["!", ["has", "is_link"]]], "sec",
         zoom(10, 0.5, 12, 1.2, 14, 3.2, 16, 6.2, 18, 18), zoom(11, 1, 12, 2, 14, 4.6, 16, 8.6, 18, 23), 10),
        ("main", ["all", kind("major_road", "medium_road"), ["!", detail("tertiary", "tertiary_link")], ["!", ["has", "is_link"]]], "main",
         zoom(6, 0.4, 10, 1.2, 12, 2.4, 14, 4.8, 16, 9.4, 18, 27), zoom(9, 1.5, 12, 3.6, 14, 6.6, 16, 12.2, 18, 33), 6),
        ("highway", ["all", kind("highway"), ["!", ["has", "is_link"]]], "main",
         zoom(4, 0.4, 8, 1.2, 10, 2, 12, 3.2, 14, 6.4, 16, 13, 18, 34), zoom(8, 1.8, 10, 3, 12, 4.6, 14, 8.6, 16, 16.4, 18, 40), 4),
    ]


# --- The app's own layers ------------------------------------------------------------------------------------
# Empty GeoJSON sources the app fills (MapLibreController): routes, pins and the Driving layers. They live in the
# style so every style has them, in the right place, before any data arrives. Driving layers start hidden; a
# layer's style layers all start with its id (calm-layer-<name>) so one switch shows or hides them together.
# Icons named calm-* are drawn by the app (MapIcons.kt) when the map first asks for them.

EMPTY = {"type": "FeatureCollection", "features": []}
LAYER_IDS = {  # MapLayer -> id; MapLibreController.layerId() makes the same names
    "SPEED_CAMERAS": "calm-layer-speed-cameras",
    "MOBILE_CAMERA_HOTSPOTS": "calm-layer-mobile-camera-hotspots",
    "ROAD_HAZARDS": "calm-layer-road-hazards",
    "RBT_MARKERS": "calm-layer-rbt-markers",
}
# The rain radar's frames change every 10 minutes, so the app adds them at runtime (MapLibreController.applyRadar),
# each as a raster layer `calm-layer-rain-radar-<frame>` placed under this layer: over the roads, under the road
# shading, routes and every label. The style names it in metadata `calm:rain-radar-below`.
RAIN_RADAR_BELOW = LAYER_IDS["MOBILE_CAMERA_HOTSPOTS"]
HIDDEN = {"visibility": "none"}


def overlay_sources():
    sources = {"calm-routes": {"type": "geojson", "data": EMPTY},
               "calm-racing": {"type": "geojson", "data": EMPTY},
               "calm-pins": {"type": "geojson", "data": EMPTY}}
    for lid in LAYER_IDS.values():
        sources[lid] = {"type": "geojson", "data": EMPTY, "lineMetrics": True}
    return sources


def rgba(hex_color, alpha):
    r, g, b = (int(hex_color[i:i + 2], 16) for i in (1, 3, 5))
    return f"rgba({r},{g},{b},{alpha})"




# A width in metres on the ground as a zoom curve (512 px tiles, at about 38° of latitude: a guide, not a survey).
def metres(m):
    per_px = lambda z: 78271.5 * 0.79 / (2 ** z)
    return ["interpolate", ["exponential", 2], ["zoom"], 10, m / per_px(10), 22, m / per_px(22)]


TRACK_WIDTH_METRES = 10  # RacingLines.TRACK_HALF_WIDTH_METRES x 2
CAR_WIDTH_METRES = 2.4  # RacingLines.CAR_HALF_WIDTH_METRES x 2


def metres_at_least(m, px):
    """Like metres(m), but never thinner than [px], so it still shows zoomed out. A stop per zoom keeps it true."""
    per_px = lambda z: 78271.5 * 0.79 / (2 ** z)
    stops = []
    for z in range(10, 23):
        stops += [z, round(max(px, m / per_px(z)), 2)]
    return ["interpolate", ["exponential", 2], ["zoom"], *stops]


def racing_layers(u):
    """
    Driver mode's racetrack (ADR 0009 amendment (3)): the course as a 10 m track with white edges, red-and-white kerbs
    on the inside of corners, and the racing line coloured brake / corner / throttle, glowing in Nitro. Features in
    `calm-racing` carry `kind` (track, edge, kerb, line, apex) and, on the line, `phase` (BRAKE, CORNER, THROTTLE).
    """
    def is_kind(k):
        return ["==", ["get", "kind"], k]
    phase_colour = ["match", ["get", "phase"], "BRAKE", u["danger"], "CORNER", u["peach"], u["line"]]
    # One car wide on the ground, so the line visibly swings across the 10 m track; a hairline zoomed out.
    line_width = metres_at_least(CAR_WIDTH_METRES, 2)
    layers = [
        {"id": "calm-racing-track-casing", "type": "line", "source": "calm-racing", "filter": is_kind("track"),
         "layout": {"line-cap": "round", "line-join": "round"},
         "paint": {"line-color": "#000000", "line-opacity": 0.55, "line-width": widen(metres(TRACK_WIDTH_METRES + 3), 0)}},
        {"id": "calm-racing-track", "type": "line", "source": "calm-racing", "filter": is_kind("track"),
         "layout": {"line-cap": "round", "line-join": "round"},
         "paint": {"line-color": "#1D2029" if u.get("glow") else ("#2B3E54" if u is UI_DARK else "#FFFFFF"),
                   "line-width": metres(TRACK_WIDTH_METRES)}},
        {"id": "calm-racing-edge", "type": "line", "source": "calm-racing", "filter": is_kind("edge"),
         "layout": {"line-join": "round"},
         "paint": {"line-color": "#E9ECF2" if u is not UI_LIGHT else "#8E8574", "line-opacity": 0.75,
                   "line-width": zoom(12, 0.6, 16, 1.4, 19, 3)}},
        {"id": "calm-racing-kerb-base", "type": "line", "source": "calm-racing", "filter": is_kind("kerb"),
         "layout": {"line-join": "round"},
         "paint": {"line-color": "#F4F5F8", "line-width": metres_at_least(1.5, 1.5)}},
        {"id": "calm-racing-kerb", "type": "line", "source": "calm-racing", "filter": is_kind("kerb"),
         "layout": {"line-join": "round"},
         "paint": {"line-color": u["danger"], "line-width": metres_at_least(1.5, 1.5), "line-dasharray": [1.2, 1.2]}},
    ]
    if u.get("glow"):
        layers.append({"id": "calm-racing-line-glow", "type": "line", "source": "calm-racing", "filter": is_kind("line"),
                       "layout": {"line-cap": "round", "line-join": "round"},
                       "paint": {"line-color": phase_colour, "line-opacity": 0.35, "line-blur": zoom(12, 3, 16, 7, 19, 12),
                                 "line-width": widen(line_width, 6)}})
    layers += [
        {"id": "calm-racing-line-casing", "type": "line", "source": "calm-racing", "filter": is_kind("line"),
         "layout": {"line-cap": "round", "line-join": "round"},
         "paint": {"line-color": u["bg"], "line-width": widen(line_width, 2)}},
        {"id": "calm-racing-line", "type": "line", "source": "calm-racing", "filter": is_kind("line"),
         "layout": {"line-cap": "round", "line-join": "round"},
         "paint": {"line-color": phase_colour, "line-width": line_width}},
        {"id": "calm-racing-apex", "type": "circle", "source": "calm-racing", "filter": is_kind("apex"),
         "paint": {"circle-color": u["peach"], "circle-radius": zoom(13, 2, 16, 4.5, 19, 8),
                   "circle-stroke-color": u["bg"], "circle-stroke-width": 1.5}},
    ]
    return layers


def overlays_under_labels(u):
    """Road shading and route lines: on the roads, under street names (mockups 05 and 07)."""
    dark = u is not UI_LIGHT
    hot, cam, haz = LAYER_IDS["MOBILE_CAMERA_HOTSPOTS"], LAYER_IDS["SPEED_CAMERAS"], LAYER_IDS["ROAD_HAZARDS"]
    # Mockup 07's hotspot shading: 30 px soft peach along the road, deepening to terracotta where it's busiest.
    # Each mobile site has a `shade` (HotspotShade): where cameras were used (SA), LIGHT, MEDIUM or STRONG by how many
    # days in the user's window, UNUSED (faint) only with "Show all approved sites"; APPROVED_ONLY for lists with no
    # usage data (VIC, NSW, QLD, ACT), drawn only from street-level zoom so a whole city isn't shaded.
    shade = ["coalesce", ["get", "shade"], "APPROVED_ONLY"]
    used = ["!=", shade, "APPROVED_ONLY"]
    approved = ["==", shade, "APPROVED_ONLY"]
    strength = ["match", shade, "STRONG", 1, "MEDIUM", 0.7, "LIGHT", 0.42, "UNUSED", 0.22, 0.42]
    line_layout = {**HIDDEN, "line-cap": "round", "line-join": "round"}
    line_width = zoom(11, 6, 14, 14, 16, 30, 18, 60)
    gradient = ["interpolate", ["linear"], ["line-progress"],
                0, rgba(u["peach"], 0.16), 0.3, rgba(u["terra"], 0.5),
                0.7, rgba(u["terra"], 0.5), 1, rgba(u["peach"], 0.16)]
    circle = {"circle-color": u["terra"], "circle-blur": 0.4, "circle-radius": zoom(11, 4, 16, 15, 18, 26)}
    return [
        {"id": hot, "type": "line", "source": hot, "filter": ["all", LINES, used], "layout": line_layout,
         "paint": {"line-width": line_width, "line-gradient": gradient, "line-opacity": strength}},
        {"id": hot + "-approved", "type": "line", "source": hot, "minzoom": 14, "filter": ["all", LINES, approved],
         "layout": line_layout, "paint": {"line-width": line_width, "line-gradient": gradient, "line-opacity": 0.55}},
        {"id": hot + "-sites", "type": "circle", "source": hot, "filter": ["all", POINTS, used], "layout": HIDDEN,
         "paint": {**circle, "circle-opacity": ["*", 0.45, strength]}},
        {"id": hot + "-sites-approved", "type": "circle", "source": hot, "minzoom": 14, "filter": ["all", POINTS, approved],
         "layout": HIDDEN, "paint": {**circle, "circle-opacity": 0.3}},
        {"id": cam + "-zones", "type": "line", "source": cam, "filter": LINES,
         "layout": {**HIDDEN, "line-cap": "round", "line-join": "round"},
         "paint": {"line-color": u["peach"], "line-opacity": 0.3, "line-width": zoom(11, 4, 16, 14, 18, 30)}},
        {"id": haz + "-sections", "type": "line", "source": haz, "filter": LINES, "layout": {**HIDDEN, "line-join": "round"},
         "paint": {"line-color": u["terra"], "line-opacity": 0.8, "line-width": zoom(11, 2, 16, 5, 18, 8),
                   "line-dasharray": [1.5, 1.2]}},
        # Routes (mockup 05's routeLine()): alternates muted under the chosen one, each with a casing.
        {"id": "calm-route-alt-casing", "type": "line", "source": "calm-routes", "filter": ["!", ["get", "selected"]],
         "layout": {"line-cap": "round", "line-join": "round"},
         "paint": {"line-color": u["bg"] if dark else "#F7F3EB", "line-width": zoom(10, 5, 14, 8, 16, 10, 18, 14)}},
        {"id": "calm-route-alt", "type": "line", "source": "calm-routes", "filter": ["!", ["get", "selected"]],
         "layout": {"line-cap": "round", "line-join": "round"},
         "paint": {"line-color": "#5C6D82" if dark else "#A79C88", "line-width": zoom(10, 3, 14, 5.5, 16, 7, 18, 10)}},
        *([{"id": "calm-route-glow", "type": "line", "source": "calm-routes", "filter": ["get", "selected"],
             "layout": {"line-cap": "round", "line-join": "round"},
             "paint": {"line-color": u["line"], "line-opacity": 0.35, "line-blur": zoom(10, 4, 16, 9, 18, 14),
                       "line-width": zoom(10, 12, 14, 20, 16, 26, 18, 36)}}] if u.get("glow") else []),
        {"id": "calm-route-casing", "type": "line", "source": "calm-routes", "filter": ["get", "selected"],
         "layout": {"line-cap": "round", "line-join": "round"},
         "paint": {"line-color": u["bg"] if dark else "#B5664A", "line-width": zoom(10, 6, 14, 10.5, 16, 13, 18, 18)}},
        {"id": "calm-route", "type": "line", "source": "calm-routes", "filter": ["get", "selected"],
         "layout": {"line-cap": "round", "line-join": "round"},
         "paint": {"line-color": u["line"], "line-width": zoom(10, 4, 14, 7, 16, 9, 18, 13)}},
        # Nitro's white core down the middle of the neon line.
        *([{"id": "calm-route-core", "type": "line", "source": "calm-routes", "filter": ["get", "selected"],
            "layout": {"line-cap": "round", "line-join": "round"},
            "paint": {"line-color": "#FFFFFF", "line-opacity": 0.55, "line-width": zoom(10, 1, 14, 1.6, 16, 2, 18, 3)}}]
          if u.get("glow") else []),
    ] + racing_layers(u)


def overlays_on_top(u):
    """Markers and pins, above every label (mockups 01, 03, 04, 07)."""
    cam, haz, rbt = LAYER_IDS["SPEED_CAMERAS"], LAYER_IDS["ROAD_HAZARDS"], LAYER_IDS["RBT_MARKERS"]
    marker = {"icon-anchor": "bottom", "icon-offset": [0, 1], "icon-allow-overlap": True, "icon-ignore-placement": True}
    pin_text = {"text-field": ["coalesce", ["get", "label"], ""], "text-font": BOLD, "text-size": 12,
                "text-anchor": "left", "text-offset": [1.5, -1.85], "text-optional": True, "text-max-width": 12}
    pin_text_paint = {"text-color": u["ink"], "text-halo-color": u["bg"], "text-halo-width": 1.75}
    # Pin images have their tip 5 px above the bottom edge (room for the shadow), hence the offset.
    pin_icon = {"icon-image": ["get", "icon"], "icon-anchor": "bottom", "icon-offset": [0, 5],
                "icon-allow-overlap": True}
    return [
        {"id": haz, "type": "symbol", "source": haz, "filter": POINTS,
         "layout": {**HIDDEN, **marker, "icon-image": "calm-hazard"}},
        {"id": cam, "type": "symbol", "source": cam, "filter": POINTS,
         "layout": {**HIDDEN, **marker, "icon-image": "calm-camera"}},
        {"id": rbt, "type": "symbol", "source": rbt, "filter": POINTS,
         "layout": {**HIDDEN, **pin_icon, **pin_text, "text-field": "RBT"},
         "paint": {**pin_text_paint, "icon-opacity": ["coalesce", ["get", "opacity"], 1],
                   "text-opacity": ["coalesce", ["get", "opacity"], 1]}},
        # The chosen place: a soft peach disc and dot under its big pin (mockup 03).
        {"id": "calm-pins-halo", "type": "circle", "source": "calm-pins", "filter": ["==", ["get", "group"], "selected"],
         "paint": {"circle-color": u["peach"], "circle-opacity": 0.16, "circle-radius": 27}},
        {"id": "calm-pins-dot", "type": "circle", "source": "calm-pins",
         "filter": ["in", ["get", "group"], ["literal", ["selected", "dropped"]]],
         "paint": {"circle-color": u["peach"], "circle-radius": 4, "circle-opacity": 0.8}},
        {"id": "calm-pins", "type": "symbol", "source": "calm-pins",
         "layout": {**pin_icon, **pin_text, "icon-size": ["case", ["==", ["get", "group"], "selected"], 1.35, 1],
                    "symbol-sort-key": ["coalesce", ["get", "z"], 0], "symbol-z-order": "source"},
         "paint": pin_text_paint},
    ]


# --- The template ----------------------------------------------------------------------------------------------

def template(c, u, name, theme, satellite=False):
    """One style: map palette [c], UI colours [u], its [name] and `calm:theme` [theme]."""
    layers = []
    add = layers.append

    if satellite:
        add({"id": "background", "type": "background", "paint": {"background-color": u["bg"]}})
        add({"id": "satellite", "type": "raster", "source": "satellite", "paint": {"raster-fade-duration": 150}})
    else:
        # The land is the mockup's "block" and the sea its water; streets are drawn on top in "street".
        add({"id": "background", "type": "background", "paint": {"background-color": c["water"]}})
        add({"id": "earth", "type": "fill", "source": SRC, "source-layer": "earth",
             "paint": {"fill-color": c["block"]}})
        add({"id": "landuse-park", "type": "fill", "source": SRC, "source-layer": "landuse",
             "filter": kind("park", "national_park", "nature_reserve", "protected_area", "garden", "cemetery",
                            "golf_course", "forest", "wood", "grass", "grassland", "scrub", "playground",
                            "village_green", "recreation_ground", "pitch", "allotments", "dog_park"),
             "paint": {"fill-color": c["park"], "fill-opacity": zoom(6, 0, 10, 1, base=1)}})
        add({"id": "landuse-paved", "type": "fill", "source": SRC, "source-layer": "landuse", "minzoom": 13,
             "filter": kind("pedestrian", "runway", "taxiway", "pier", "platform"),
             "paint": {"fill-color": c["street"]}})
        add({"id": "water", "type": "fill", "source": SRC, "source-layer": "water",
             "filter": POLYGONS, "paint": {"fill-color": c["water"]}})
        add({"id": "water-line", "type": "line", "source": SRC, "source-layer": "water", "minzoom": 9,
             "filter": ["all", LINES, kind("river", "canal", "stream", "drain", "ditch")],
             "layout": {"line-cap": "round", "line-join": "round"},
             "paint": {"line-color": c["water"],
                       "line-width": zoom(*[x for z, big, small in ((9, 0.6, 0), (13, 2, 0.3), (16, 8, 2), (18, 24, 5))
                                            for x in (z, ["match", ["get", "kind"], ["river", "canal"], big, small])])}})
        add({"id": "buildings", "type": "fill", "source": SRC, "source-layer": "buildings", "minzoom": 16.5,
             "filter": kind("building", "building_part"),
             "paint": {"fill-color": c["building"], "fill-opacity": zoom(16.5, 0, 17.5, 1, base=1)}})

        classes = road_classes()
        # Tunnels: fills only, faded, under everything else.
        for rid, flt, col, width, _, minz in classes:
            add({"id": f"road-tunnel-{rid}", "type": "line", "source": SRC, "source-layer": "roads", "minzoom": minz,
                 "filter": ["all", ["has", "is_tunnel"], flt],
                 "layout": {"line-cap": "butt", "line-join": "round"},
                 "paint": {"line-color": c[col], "line-width": width, "line-opacity": 0.45}})
        # Paths (footways, cycleways): the mockup's thin park paths.
        add({"id": "road-path", "type": "line", "source": SRC, "source-layer": "roads", "minzoom": 15.5,
             "filter": ["all", NOT_TUNNEL_OR_BRIDGE, kind("path"),
                        detail("footway", "path", "cycleway", "track", "bridleway", "steps")],
             "layout": {"line-cap": "round", "line-join": "round"},
             "paint": {"line-color": c["parkpath"], "line-width": zoom(15.5, 0.8, 18, 2.6),
                       "line-opacity": zoom(15.5, 0, 16.5, 1, base=1)}})
        # Railway: a solid band with a dashed centre (.m-rail, .m-raild). Trams and subways are left out.
        rail = ["all", ["!", ["has", "is_tunnel"]], kind("rail"),
                ["any", ["!", ["has", "kind_detail"]], detail("rail", "light_rail", "narrow_gauge", "preserved")]]
        add({"id": "rail", "type": "line", "source": SRC, "source-layer": "roads", "minzoom": 10, "filter": rail,
             "paint": {"line-color": c["rail"], "line-width": zoom(10, 0.8, 14, 2, 16, 4, 18, 7)}})
        add({"id": "rail-dash", "type": "line", "source": SRC, "source-layer": "roads", "minzoom": 14, "filter": rail,
             "paint": {"line-color": c["raildash"], "line-width": zoom(14, 0.6, 16, 1.3, 18, 2.2),
                       "line-dasharray": [6, 7.5]}})
        if c.get("hwline"):
            # Nitro: a soft glow under freeways, in the colourway's action colour.
            add({"id": "road-highway-glow", "type": "line", "source": SRC, "source-layer": "roads", "minzoom": 8,
                 "filter": ["all", ["!", ["has", "is_tunnel"]], kind("highway"), ["!", ["has", "is_link"]]],
                 "layout": {"line-cap": "round", "line-join": "round"},
                 "paint": {"line-color": c["hwline"], "line-opacity": 0.16, "line-blur": zoom(10, 3, 16, 10),
                           "line-width": zoom(8, 4, 12, 9, 16, 30, 18, 60)}})
        # Roads: every casing, then every fill (.m-mainc under .m-sec / .m-main), then bridges on top.
        for suffix, flt_extra in (("", NOT_TUNNEL_OR_BRIDGE), ("-bridge", ["has", "is_bridge"])):
            for rid, flt, col, width, casing, minz in classes:
                if casing is None and not suffix:
                    continue
                cw = casing if casing is not None else widen(width, 2)  # bridges always get a casing
                add({"id": f"road{suffix}-{rid}-casing", "type": "line", "source": SRC, "source-layer": "roads",
                     "minzoom": max(minz, 12) if suffix else minz, "filter": ["all", flt_extra, flt],
                     "layout": {"line-cap": "butt" if suffix else "round", "line-join": "round"},
                     "paint": {"line-color": c["mainc"], "line-width": cw}})
            for rid, flt, col, width, casing, minz in classes:
                add({"id": f"road{suffix}-{rid}", "type": "line", "source": SRC, "source-layer": "roads",
                     "minzoom": max(minz, 12) if suffix else minz, "filter": ["all", flt_extra, flt],
                     "layout": {"line-cap": "butt" if suffix else "round", "line-join": "round"},
                     "paint": {"line-color": c[col], "line-width": width}})
        if c.get("hwline"):
            add({"id": "road-highway-centre", "type": "line", "source": SRC, "source-layer": "roads", "minzoom": 12,
                 "filter": ["all", ["!", ["has", "is_tunnel"]], kind("highway"), ["!", ["has", "is_link"]]],
                 "paint": {"line-color": c["hwline"], "line-opacity": 0.7, "line-width": zoom(12, 0.6, 16, 1.4, 18, 2.4),
                           "line-dasharray": [5, 4]}})
        add({"id": "boundary-state", "type": "line", "source": SRC, "source-layer": "boundaries",
             "filter": ["all", [">", ["get", "kind_detail"], 2], ["<=", ["get", "kind_detail"], 4]],
             "paint": {"line-color": c["boundary"], "line-width": zoom(3, 0.6, 10, 1.2), "line-dasharray": [3, 2]}})
        add({"id": "boundary-country", "type": "line", "source": SRC, "source-layer": "boundaries",
             "filter": ["<=", ["get", "kind_detail"], 2],
             "paint": {"line-color": c["boundary"], "line-width": zoom(2, 0.8, 10, 1.6)}})

    under = overlays_under_labels(u)
    assert under[0]["id"] == RAIN_RADAR_BELOW, "the rain radar goes under the first of the app's under-label layers"
    layers += under

    # --- Labels (.m-lbl, .m-sub, .m-parklbl, .m-waterlbl, .m-poi) ---
    lbl_paint = {"text-color": c["lbl"], "text-halo-color": c["halo"], "text-halo-width": 1.5}
    # Nitro writes street names in spaced capitals (.m-lbl in the Nitro mockups).
    caps = {"text-transform": "uppercase", "text-letter-spacing": 0.12, "text-font": BOLD} if c.get("caps") else {}
    # Water: italic, spaced capitals, no halo (the halo is the water's own colour).
    water_halo = c["halo"] if satellite else c["water"]
    add({"id": "label-waterway", "type": "symbol", "source": SRC, "source-layer": "water", "minzoom": 13,
         "filter": ["all", LINES, kind("river", "canal", "stream")],
         "layout": {"symbol-placement": "line", "text-field": NAME, "text-font": ITALIC,
                    "text-size": zoom(13, 10.5, 16, 11.5, 18, 13), "text-letter-spacing": 0.12,
                    "text-transform": "uppercase", "symbol-spacing": 400, "text-max-angle": 30},
         "paint": {"text-color": c["waterlbl"], "text-halo-color": water_halo, "text-halo-width": 1.5 if satellite else 1}})
    add({"id": "label-water", "type": "symbol", "source": SRC, "source-layer": "water",
         "filter": ["all", ["has", "name"], ["!", LINES],
                    ["any", kind("ocean", "sea", "bay", "strait", "fjord", "lake", "reservoir", "lagoon"),
                     detail("lake", "reservoir", "lagoon", "basin")]],
         "layout": {"text-field": NAME, "text-font": ITALIC, "text-size": zoom(3, 10, 10, 11.5, 16, 12.5),
                    "text-letter-spacing": 0.12, "text-transform": "uppercase", "text-max-width": 9},
         "paint": {"text-color": c["waterlbl"], "text-halo-color": water_halo, "text-halo-width": 1.5 if satellite else 1}})
    # Parks: italic green names from the park points.
    add({"id": "label-park", "type": "symbol", "source": SRC, "source-layer": "pois", "minzoom": 13,
         "filter": ["all", kind("park", "garden", "national_park", "nature_reserve", "forest", "golf_course", "cemetery"),
                    [">=", ["zoom"], ["+", ["coalesce", ["get", "min_zoom"], 0], 1]]],
         "layout": {"text-field": NAME, "text-font": ITALIC, "text-size": zoom(13, 10.5, 16, 11.5, 18, 13),
                    "text-max-width": 8, "symbol-sort-key": ["coalesce", ["get", "min_zoom"], 99]},
         "paint": {"text-color": c["parklbl"], "text-halo-color": c["halo"] if satellite else c["park"],
                   "text-halo-width": 1.5 if satellite else 1}})
    # Streets: Inter SemiBold 11.5, shortened types, along the road.
    add({"id": "label-road-minor", "type": "symbol", "source": SRC, "source-layer": "roads", "minzoom": 15,
         "filter": ["any", ["all", kind("minor_road", "other"), ["!", detail("service", "parking_aisle")]],
                    ["all", kind("path"), detail("pedestrian")]],
         "layout": {"symbol-placement": "line", "text-field": road_name(), "text-font": SEMIBOLD,
                    "text-size": zoom(15, 10.5, 16, 11.5, 18, 13), "text-letter-spacing": 0.02,
                    "symbol-spacing": 320, "text-max-angle": 30, "text-padding": 4,
                    "symbol-sort-key": ["coalesce", ["get", "min_zoom"], 99], **caps},
         "paint": lbl_paint})
    add({"id": "label-road-major", "type": "symbol", "source": SRC, "source-layer": "roads", "minzoom": 12,
         "filter": kind("highway", "major_road", "medium_road"),
         "layout": {"symbol-placement": "line", "text-field": road_name(), "text-font": SEMIBOLD,
                    "text-size": zoom(12, 10.5, 16, 11.5, 18, 13), "text-letter-spacing": 0.02,
                    "symbol-spacing": 360, "text-max-angle": 30, "text-padding": 4,
                    "symbol-sort-key": ["coalesce", ["get", "min_zoom"], 99], **caps},
         "paint": lbl_paint})
    if not satellite:
        # Points of interest: a small disc with a line icon (.m-poi, .m-poiic); names only for stations, or
        # close in. Fewer than a usual map: food, shops, fuel, stations, health.
        icon = ["match", ["get", "kind"],
                "cafe", "poi-cup",
                ["restaurant", "fast_food", "food_court", "ice_cream", "bakery"], "poi-food",
                ["bar", "pub", "biergarten"], "poi-glass",
                ["supermarket", "convenience", "greengrocer", "marketplace"], "poi-basket",
                ["fuel", "charging_station"], "poi-fuel",
                ["station", "train_station", "halt"], "poi-train",
                ["hospital", "pharmacy", "clinic", "doctors"], "poi-plus",
                ""]
        station = kind("station", "train_station", "halt")
        add({"id": "poi", "type": "symbol", "source": SRC, "source-layer": "pois", "minzoom": 14,
             "filter": ["all", ["!=", icon, ""],
                        [">=", ["zoom"], ["case", station, 14, ["max", 16, ["+", ["coalesce", ["get", "min_zoom"], 16], 1]]]]],
             "layout": {"icon-image": icon, "icon-size": 1, "icon-padding": 4,
                        "text-field": ["step", ["zoom"], ["case", station, NAME, ""], 17, NAME],
                        "text-font": SEMIBOLD, "text-size": 11, "text-max-width": 8, "text-optional": True,
                        "text-variable-anchor": ["left", "right"], "text-radial-offset": 1.25, "text-justify": "auto",
                        "symbol-sort-key": ["case", station, 0, ["coalesce", ["get", "min_zoom"], 99]]},
             "paint": {"text-color": c["poiic"], "text-halo-color": c["halo"], "text-halo-width": 1.5}})
    # Suburbs: spaced bold capitals (.m-sub "NEWTOWN").
    sub = {"text-color": c["sub"], "text-halo-color": c["halo"], "text-halo-width": 1.5}
    add({"id": "label-suburb", "type": "symbol", "source": SRC, "source-layer": "places", "minzoom": 11, "maxzoom": 18,
         "filter": ["any", kind("macrohood"), ["all", kind("neighbourhood"), detail("suburb", "quarter", "borough")],
                    ["all", kind("neighbourhood"), [">=", ["zoom"], 15]]],
         "layout": {"text-field": NAME, "text-font": BOLD, "text-transform": "uppercase",
                    "text-size": zoom(11, 10, 14, 11.5, 16, 12.5, 18, 14), "text-letter-spacing": 0.32,
                    "text-max-width": 10, "text-padding": 12,
                    "symbol-sort-key": ["coalesce", ["get", "sort_key"], ["get", "min_zoom"], 99]},
         "paint": sub})
    # Towns and cities: the same capitals once zoomed in, plain bold names further out.
    add({"id": "label-locality", "type": "symbol", "source": SRC, "source-layer": "places", "maxzoom": 17,
         # A city's own name gives way to its suburbs once they show (the CBD is the suburb "Melbourne").
         "filter": ["all", kind("locality"), ["any", ["<", ["zoom"], 12], ["!=", ["get", "kind_detail"], "city"]]],
         "layout": {"text-field": NAME, "text-font": BOLD,
                    "text-transform": ["step", ["zoom"], "none", 11, "uppercase"],
                    "text-letter-spacing": ["step", ["zoom"], 0.02, 11, 0.32],
                    "text-size": ["interpolate", ["linear"], ["zoom"], 4, ["case", ["<=", ["coalesce", ["get", "min_zoom"], 9], 5], 13, 11],
                                  10, ["case", ["<=", ["coalesce", ["get", "min_zoom"], 9], 8], 16, 12.5], 14, 13],
                    "text-max-width": 9, "text-padding": 8,
                    "symbol-sort-key": ["coalesce", ["get", "sort_key"], ["get", "min_zoom"], 99]},
         "paint": {"text-color": ["step", ["zoom"], c["lbl"], 11, c["sub"]], "text-halo-color": c["halo"],
                   "text-halo-width": 1.5}})
    add({"id": "label-region", "type": "symbol", "source": SRC, "source-layer": "places", "minzoom": 4, "maxzoom": 8,
         "filter": kind("region"),
         "layout": {"text-field": NAME, "text-font": BOLD, "text-transform": "uppercase",
                    "text-size": zoom(4, 10, 7, 12), "text-letter-spacing": 0.32, "text-max-width": 8},
         "paint": sub})
    add({"id": "label-country", "type": "symbol", "source": SRC, "source-layer": "places", "maxzoom": 7,
         "filter": kind("country"),
         "layout": {"text-field": NAME, "text-font": BOLD, "text-transform": "uppercase",
                    "text-size": zoom(2, 10, 6, 14), "text-letter-spacing": 0.32, "text-max-width": 8},
         "paint": sub})

    layers += overlays_on_top(u)

    sources = {SRC: {"type": "vector", "url": BASEMAP_URL, "attribution": BASEMAP_ATTRIBUTION}}
    sources.update(overlay_sources())
    if satellite:
        sources = {
            "satellite": {"type": "raster", "tiles": [SATELLITE_TILES], "tileSize": 256, "maxzoom": 19,
                          "attribution": SATELLITE_ATTRIBUTION},
            **sources,
        }
    colors = {k: v for k, v in u.items() if isinstance(v, str)}
    colors.update({"poi": c["poi"], "poiic": c["poiic"]})
    return {
        "version": 8,
        "name": name,
        "metadata": {"calm:generated-by": "tools/map-style/build_styles.py; edit that, not this file",
                     "calm:theme": theme,
                     "calm:colors": colors,
                     "calm:rain-radar-below": RAIN_RADAR_BELOW},
        "center": [144.9631, -37.8136],
        "zoom": 13,
        "glyphs": GLYPHS,
        "sources": sources,
        "layers": layers,
    }


def main():
    sat = {**DARK, **SATELLITE}
    styles = [("meridian-dark.json", template(DARK, UI_DARK, "Meridian dark", "dark")),
              ("meridian-light.json", template(LIGHT, UI_LIGHT, "Meridian light", "light")),
              ("meridian-satellite.json", template(sat, UI_DARK, "Meridian satellite", "satellite", satellite=True))]
    for file, (c, u) in NITRO_COLOURWAYS.items():
        styles.append((file + ".json", template(c, u, file.replace("-", " ").title(), "nitro")))
    styles.append(("nitro-satellite.json", template({**DARK, **SATELLITE}, UI_NITRO, "Nitro satellite", "satellite", satellite=True)))
    for file, style in styles:
        path = os.path.join(OUT, file)
        with open(path, "w") as fh:
            json.dump(style, fh, indent=1, ensure_ascii=False)
            fh.write("\n")
        print(f"{file}: {len(style['layers'])} layers")


if __name__ == "__main__":
    main()
