#!/usr/bin/env python3
"""
Builds the map's label glyphs (SDF glyph PBFs, the format MapLibre's `glyphs` URL serves) from the app's own
Inter font, so labels draw in Inter with no network (ADR 0004 decision 2).

    python3 tools/map-style/build_glyphs.py          # from "Calm Maps/android"

Reads  app/src/main/res/font/inter.ttf   (Inter 4 variable font, SIL OFL; see docs/OFL-Inter.txt)
Writes app/src/main/assets/glyphs/<fontstack>/<start>-<end>.pbf for every 256-codepoint range 0-65535.
Ranges Inter has no glyphs for are written as empty stacks: MapLibre Native waits forever on a glyph range that
fails to load, which would hide every label in that tile. CJK is drawn by the phone's own font instead
(MapLibre's local ideograph font), so those ranges never get asked for.

Needs only Python 3 and FreeType (Homebrew's `freetype`). The SDF matches MapLibre's own TinySDF and
fontnik / build_pbf_glyphs: 24 px, buffer 3, radius 8, cutoff 0.25.
"""
import ctypes
import ctypes.util
import math
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ANDROID = os.path.dirname(os.path.dirname(HERE))
FONT = os.path.join(ANDROID, "app/src/main/res/font/inter.ttf")
OUT = os.path.join(ANDROID, "app/src/main/assets/glyphs")

SIZE, BUFFER, RADIUS, CUTOFF = 24, 3, 8, 0.25
INF = 1e20

# Fontstack name -> (named instance style in the variable font, synthetic slant as tan(angle)).
# Inter's own italic is a separate file; an 0.18 slant (about 10 degrees) is close to it.
FONTSTACKS = {
    "Inter-SemiBold": ("SemiBold", 0.0),
    "Inter-Bold": ("Bold", 0.0),
    "Inter-SemiBoldItalic": ("SemiBold", 0.18),
}

# --- FreeType through ctypes (64-bit layouts) ---------------------------------------------------------------
FT_Long = ctypes.c_long
FT_Pos = ctypes.c_long
FT_Fixed = ctypes.c_long


class FT_Generic(ctypes.Structure):
    _fields_ = [("data", ctypes.c_void_p), ("finalizer", ctypes.c_void_p)]


class FT_BBox(ctypes.Structure):
    _fields_ = [("xMin", FT_Pos), ("yMin", FT_Pos), ("xMax", FT_Pos), ("yMax", FT_Pos)]


class FT_Vector(ctypes.Structure):
    _fields_ = [("x", FT_Pos), ("y", FT_Pos)]


class FT_Matrix(ctypes.Structure):
    _fields_ = [("xx", FT_Fixed), ("xy", FT_Fixed), ("yx", FT_Fixed), ("yy", FT_Fixed)]


class FT_Glyph_Metrics(ctypes.Structure):
    _fields_ = [(n, FT_Pos) for n in (
        "width", "height", "horiBearingX", "horiBearingY", "horiAdvance", "vertBearingX", "vertBearingY", "vertAdvance")]


class FT_Bitmap(ctypes.Structure):
    _fields_ = [
        ("rows", ctypes.c_uint), ("width", ctypes.c_uint), ("pitch", ctypes.c_int),
        ("buffer", ctypes.POINTER(ctypes.c_ubyte)), ("num_grays", ctypes.c_ushort),
        ("pixel_mode", ctypes.c_ubyte), ("palette_mode", ctypes.c_ubyte), ("palette", ctypes.c_void_p),
    ]


class FT_GlyphSlotRec(ctypes.Structure):
    _fields_ = [
        ("library", ctypes.c_void_p), ("face", ctypes.c_void_p), ("next", ctypes.c_void_p),
        ("glyph_index", ctypes.c_uint), ("generic", FT_Generic), ("metrics", FT_Glyph_Metrics),
        ("linearHoriAdvance", FT_Fixed), ("linearVertAdvance", FT_Fixed), ("advance", FT_Vector),
        ("format", ctypes.c_uint), ("bitmap", FT_Bitmap), ("bitmap_left", ctypes.c_int), ("bitmap_top", ctypes.c_int),
    ]


class FT_Size_Metrics(ctypes.Structure):
    _fields_ = [
        ("x_ppem", ctypes.c_ushort), ("y_ppem", ctypes.c_ushort), ("x_scale", FT_Fixed), ("y_scale", FT_Fixed),
        ("ascender", FT_Pos), ("descender", FT_Pos), ("height", FT_Pos), ("max_advance", FT_Pos),
    ]


class FT_SizeRec(ctypes.Structure):
    _fields_ = [("face", ctypes.c_void_p), ("generic", FT_Generic), ("metrics", FT_Size_Metrics)]


class FT_FaceRec(ctypes.Structure):
    _fields_ = [
        ("num_faces", FT_Long), ("face_index", FT_Long), ("face_flags", FT_Long), ("style_flags", FT_Long),
        ("num_glyphs", FT_Long), ("family_name", ctypes.c_char_p), ("style_name", ctypes.c_char_p),
        ("num_fixed_sizes", ctypes.c_int), ("available_sizes", ctypes.c_void_p),
        ("num_charmaps", ctypes.c_int), ("charmaps", ctypes.c_void_p), ("generic", FT_Generic), ("bbox", FT_BBox),
        ("units_per_EM", ctypes.c_ushort), ("ascender", ctypes.c_short), ("descender", ctypes.c_short),
        ("height", ctypes.c_short), ("max_advance_width", ctypes.c_short), ("max_advance_height", ctypes.c_short),
        ("underline_position", ctypes.c_short), ("underline_thickness", ctypes.c_short),
        ("glyph", ctypes.POINTER(FT_GlyphSlotRec)), ("size", ctypes.POINTER(FT_SizeRec)), ("charmap", ctypes.c_void_p),
    ]


FT_LOAD_RENDER = 1 << 2
FT_LOAD_NO_HINTING = 1 << 1


def load_freetype():
    for path in (ctypes.util.find_library("freetype"), "/opt/homebrew/opt/freetype/lib/libfreetype.dylib",
                 "/usr/local/opt/freetype/lib/libfreetype.dylib", "libfreetype.so.6"):
        if path:
            try:
                return ctypes.CDLL(path)
            except OSError:
                pass
    sys.exit("FreeType not found (brew install freetype)")


ft = load_freetype()
ft.FT_New_Face.argtypes = [ctypes.c_void_p, ctypes.c_char_p, FT_Long, ctypes.POINTER(ctypes.POINTER(FT_FaceRec))]
ft.FT_Set_Char_Size.argtypes = [ctypes.POINTER(FT_FaceRec), FT_Long, FT_Long, ctypes.c_uint, ctypes.c_uint]
ft.FT_Get_Char_Index.argtypes = [ctypes.POINTER(FT_FaceRec), ctypes.c_ulong]
ft.FT_Get_Char_Index.restype = ctypes.c_uint
ft.FT_Load_Glyph.argtypes = [ctypes.POINTER(FT_FaceRec), ctypes.c_uint, ctypes.c_int32]
ft.FT_Set_Transform.argtypes = [ctypes.POINTER(FT_FaceRec), ctypes.POINTER(FT_Matrix), ctypes.POINTER(FT_Vector)]
ft.FT_Done_Face.argtypes = [ctypes.POINTER(FT_FaceRec)]


def check(err, what):
    if err:
        sys.exit(f"FreeType error {err} in {what}")


library = ctypes.c_void_p()
check(ft.FT_Init_FreeType(ctypes.byref(library)), "FT_Init_FreeType")


def open_face(index):
    face = ctypes.POINTER(FT_FaceRec)()
    check(ft.FT_New_Face(library, FONT.encode(), index, ctypes.byref(face)), f"FT_New_Face({index})")
    return face


def open_instance(style):
    """Opens the variable font's named instance called [style] (FreeType: face index = instance << 16)."""
    base = open_face(0)
    count = base.contents.style_flags >> 16
    ft.FT_Done_Face(base)
    for i in range(1, count + 1):
        face = open_face(i << 16)
        if face.contents.style_name.decode() == style:
            return face
        ft.FT_Done_Face(face)
    sys.exit(f"No named instance {style!r} in {FONT}")


# --- SDF (a port of mapbox/tiny-sdf, which MapLibre uses for local glyphs) ---------------------------------

def edt1d(grid, offset, stride, length, f, v, z):
    v[0] = 0
    z[0] = -INF
    z[1] = INF
    f[0] = grid[offset]
    k = 0
    for q in range(1, length):
        f[q] = grid[offset + q * stride]
        q2 = q * q
        while True:
            r = v[k]
            s = (f[q] - f[r] + q2 - r * r) / (q - r) / 2
            if s <= z[k]:
                k -= 1
                if k > -1:
                    continue
            break
        k += 1
        v[k] = q
        z[k] = s
        z[k + 1] = INF
    k = 0
    for q in range(length):
        while z[k + 1] < q:
            k += 1
        r = v[k]
        qr = q - r
        grid[offset + q * stride] = f[r] + qr * qr


def edt(data, x0, y0, width, height, grid_size):
    n = max(width, height)
    f, v, z = [0.0] * n, [0] * n, [0.0] * (n + 1)
    for x in range(x0, x0 + width):
        edt1d(data, y0 * grid_size + x, grid_size, height, f, v, z)
    for y in range(y0, y0 + height):
        edt1d(data, y * grid_size + x0, 1, width, f, v, z)


def sdf(alpha, gw, gh):
    w, h = gw + 2 * BUFFER, gh + 2 * BUFFER
    outer = [INF] * (w * h)
    inner = [0.0] * (w * h)
    for y in range(gh):
        for x in range(gw):
            a = alpha[y * gw + x] / 255
            if a == 0:
                continue
            j = (y + BUFFER) * w + x + BUFFER
            if a == 1:
                outer[j] = 0.0
                inner[j] = INF
            else:
                d = 0.5 - a
                outer[j] = d * d if d > 0 else 0.0
                inner[j] = d * d if d < 0 else 0.0
    edt(outer, 0, 0, w, h, w)
    edt(inner, BUFFER, BUFFER, gw, gh, w)
    out = bytearray(w * h)
    for i in range(w * h):
        d = math.sqrt(outer[i]) - math.sqrt(inner[i])
        out[i] = max(0, min(255, round(255 - 255 * (d / RADIUS + CUTOFF))))
    return bytes(out)


# --- Protobuf (glyphs.proto: glyphs > fontstack > glyph) ---------------------------------------------------

def varint(n):
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        if n:
            out.append(b | 0x80)
        else:
            out.append(b)
            return bytes(out)


def field_varint(num, value):
    return varint(num << 3) + varint(value)


def field_bytes(num, data):
    return varint((num << 3) | 2) + varint(len(data)) + data


def zigzag(n):
    return (n << 1) ^ (n >> 63)


def glyph_message(code, bitmap, width, height, left, top, advance):
    msg = field_varint(1, code)
    if bitmap:
        msg += field_bytes(2, bitmap)
    msg += field_varint(3, width) + field_varint(4, height)
    msg += field_varint(5, zigzag(left)) + field_varint(6, zigzag(top)) + field_varint(7, advance)
    return msg


def render(face, code, ascender):
    index = ft.FT_Get_Char_Index(face, code)
    if index == 0:
        return None
    check(ft.FT_Load_Glyph(face, index, FT_LOAD_RENDER | FT_LOAD_NO_HINTING), f"FT_Load_Glyph({code})")
    slot = face.contents.glyph.contents
    bm = slot.bitmap
    gw, gh = bm.width, bm.rows
    alpha = bytearray(gw * gh)
    for y in range(gh):
        row = y * bm.pitch
        for x in range(gw):
            alpha[y * gw + x] = bm.buffer[row + x]
    bitmap = sdf(alpha, gw, gh) if gw and gh else b""
    return glyph_message(code, bitmap, gw, gh, slot.bitmap_left, slot.bitmap_top - ascender, slot.metrics.horiAdvance >> 6)


def main():
    for name, (style, slant) in FONTSTACKS.items():
        face = open_instance(style)
        check(ft.FT_Set_Char_Size(face, 0, SIZE << 6, 0, 0), "FT_Set_Char_Size")
        if slant:
            matrix = FT_Matrix(0x10000, int(slant * 0x10000), 0, 0x10000)
            ft.FT_Set_Transform(face, ctypes.byref(matrix), None)
        ascender = face.contents.size.contents.metrics.ascender >> 6
        folder = os.path.join(OUT, name)
        os.makedirs(folder, exist_ok=True)
        drawn = 0
        for start in range(0, 65536, 256):
            end = start + 255
            stack = field_bytes(1, name.encode()) + field_bytes(2, f"{start}-{end}".encode())
            for code in range(start, end + 1):
                g = render(face, code, ascender)
                if g is not None:
                    stack += field_bytes(3, g)
                    drawn += 1
            with open(os.path.join(folder, f"{start}-{end}.pbf"), "wb") as fh:
                fh.write(field_bytes(1, stack))
        ft.FT_Done_Face(face)
        print(f"{name}: {drawn} glyphs")


if __name__ == "__main__":
    main()
