#!/bin/bash
# Builds libcalmvalhalla.so: Calm Maps' one native library, Valhalla 3.9.3 with its route-file builder (mjolnir) and
# its router (loki/thor/odin/meili), for Android arm64-v8a only, behind the small JNI surface in jni/.
# ADR 0005 decision 6 and ADR 0007 decision 1: the route files and the router come from one pinned Valhalla, so
# tiles built on the phone are always read by the same version that wrote them.
#
# Usage: build.sh <work-dir>
#   <work-dir> gets src/valhalla (3.9.3), src/vcpkg (pinned to Valhalla's own vcpkg baseline), vcpkg_installed/ and
#   build/android-arm64-jni/. Reusing the Melbourne spike's work dir skips the ~15 minute vcpkg build.
# Output: app/src/main/jniLibs/arm64-v8a/libcalmvalhalla.so (stripped; libc++ linked in statically, so it's the only
#   .so the app adds). The prebuilt library is committed; run this again only to change Valhalla or the JNI code.
# Needs on the Mac: Homebrew cmake, ninja, pkgconf, autoconf, autoconf-archive, automake, libtool; the Android NDK.
#
# The fixes it applies are the spike's (Calm Maps/spikes/melbourne-routing.md, "How it was done"): LuaJIT's
# TARGET_SYS for Android, one NDK libc++ cast in graphtilebuilder.cc, GEOSMakeValid instead of RTTOPO's
# ST_MakeValid in adminbuilder.cc, and no spatialite command-line tools when cross-compiling.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
APP="$(cd "$HERE/../../app" && pwd)"
WORK="${1:?usage: build.sh <work-dir>}"
mkdir -p "$WORK" && WORK="$(cd "$WORK" && pwd)"
NDK="${ANDROID_NDK_HOME:-$HOME/Library/Android/sdk/ndk/28.2.13676358}"
VALHALLA_TAG=3.9.3
VCPKG_BASELINE=66c0373dc7fca549e5803087b9487edfe3aca0a1   # from valhalla 3.9.3 vcpkg-configuration.json
HOST_TAG=darwin-x86_64                                   # the NDK's prebuilt folder name on macOS (arm64 too)

mkdir -p "$WORK/src"
cd "$WORK/src"
[ -d valhalla ] || git clone -q --depth 1 --branch "$VALHALLA_TAG" --recurse-submodules --shallow-submodules \
  https://github.com/valhalla/valhalla.git valhalla
if [ ! -d vcpkg ]; then
  git clone -q https://github.com/microsoft/vcpkg.git vcpkg
  git -C vcpkg checkout -q "$VCPKG_BASELINE"
  vcpkg/bootstrap-vcpkg.sh -disableMetrics
fi
[ "$(git -C valhalla describe --tags)" = "$VALHALLA_TAG" ] || { echo "src/valhalla is not $VALHALLA_TAG" >&2; exit 1; }

# 1. No spatialite command-line tools when cross-compiling (they only make tz.sqlite, which the app bundles).
# 2. GEOSMakeValid instead of ST_MakeValid (librttopo doesn't cross-compile under vcpkg for Android).
# 3. NDK libc++: streampos - int64_t is ambiguous.
# 4. The JNI library target, appended once.
# 5. LuaJIT's compiler turned off (below).
python3 - "$WORK/src/valhalla" "$HERE/jni/CMakeLists.calm.txt" <<'PY'
import sys, pathlib
root, calm = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2]).read_text()
def patch(rel, pairs):
    p = root / rel
    s = p.read_text()
    for old, new in pairs:
        s = s.replace(old, new)
    p.write_text(s)
patch("CMakeLists.txt", [("if(NOT SPATIALITE_TOOL_EXECUTABLE OR NOT SPATIALITE_EXECUTABLE)", "if(FALSE)")])
patch("src/mjolnir/adminbuilder.cc", [
    ("ST_MakeValid(CastToMulti(GeomFromText(?, 4326)))", "CastToMulti(GEOSMakeValid(GeomFromText(?, 4326)))"),
    ("GEOSMakeValid(CastToMulti(GeomFromText(?, 4326)))", "CastToMulti(GEOSMakeValid(GeomFromText(?, 4326)))"),
])
# 5. LuaJIT's compiler off: Android (Advanced Protection's TSEC_FLAG_DENY_EXECMEM) refuses an app executable memory,
#    and LuaJIT then panics and exit(1)s the route build part-way. The interpreter runs the tag scripts fine.
patch("src/mjolnir/luatagtransform.cc", [
    ("#include <lualib.h>\n}", "#include <lualib.h>\n#include <luajit.h>\n}"),
    ("  luaL_openlibs(state_);\n  luaL_dostring", "  luaL_openlibs(state_);\n  luaJIT_setmode(state_, 0, LUAJIT_MODE_ENGINE | LUAJIT_MODE_OFF);\n  luaL_dostring"),
])
patch("src/mjolnir/graphtilebuilder.cc", [(
    "int64_t edge_info_size = in_mem.tellp() - current_size;",
    "int64_t edge_info_size = static_cast<int64_t>(in_mem.tellp()) - current_size;",
)])
cm = root / "CMakeLists.txt"
s = cm.read_text()
marker = "# ---- Calm Maps"
if marker in s:
    s = s[: s.index(marker)].rstrip("\n") + "\n"
cm.write_text(s + calm)
PY

# vcpkg's luajit port never sets TARGET_SYS for Android, so the Mac-hosted buildvm writes Mach-O assembly.
OVERLAY="$WORK/overlay-ports"
rm -rf "$OVERLAY/luajit" && mkdir -p "$OVERLAY" && cp -R "$WORK/src/vcpkg/ports/luajit" "$OVERLAY/luajit"
python3 - "$OVERLAY/luajit/portfile.cmake" <<'PY'
import sys
p = sys.argv[1]
s = open(p).read()
old = '    elseif(VCPKG_TARGET_IS_LINUX)\n'
assert old in s
s = s.replace(old, '    elseif(VCPKG_TARGET_IS_ANDROID)\n        vcpkg_list(APPEND make_options "TARGET_SYS=Linux")\n' + old, 1)
open(p, 'w').write(s)
PY

# SpatiaLite without PROJ and libxml2. Valhalla only reads admin and time-zone polygons through it (no projections,
# no XML), and PROJ alone brought about 12 MB to the library (its 9.6 MB proj.db, libtiff, libjpeg, curl, OpenSSL).
rm -rf "$OVERLAY/libspatialite" && cp -R "$WORK/src/vcpkg/ports/libspatialite" "$OVERLAY/libspatialite"
python3 - "$OVERLAY/libspatialite" <<'PY'
import sys, json, pathlib
port = pathlib.Path(sys.argv[1])
manifest = json.loads((port / "vcpkg.json").read_text())
manifest["dependencies"] = [d for d in manifest["dependencies"]
                            if (d if isinstance(d, str) else d["name"]) not in ("proj", "libxml2")]
(port / "vcpkg.json").write_text(json.dumps(manifest, indent=2))
p = port / "portfile.cmake"
s = p.read_text()
old = "set(pkg_config_modules geos libxml-2.0 proj sqlite3 zlib)"
assert old in s
s = s.replace(old, "set(pkg_config_modules geos sqlite3 zlib)")
old = '            "--disable-examples"\n'
assert old in s
s = s.replace(old, old + '            "--disable-proj"\n            "--disable-libxml2"\n', 1)
p.write_text(s)
PY

# Valhalla's dependency list without gdal, curl, nanobind and spatialite-tools.
MANIFEST="$WORK/manifest"
mkdir -p "$MANIFEST"
cp "$HERE/vcpkg.json" "$MANIFEST/vcpkg.json"
cat > "$MANIFEST/vcpkg-configuration.json" <<JSON
{ "default-registry": { "kind": "builtin", "baseline": "$VCPKG_BASELINE" } }
JSON

BUILD="$WORK/build/android-arm64-jni"
mkdir -p "$BUILD"
rm -f "$BUILD/CMakeCache.txt"   # pkg-config results are cached; the SpatiaLite overlay changes them
export VCPKG_ROOT="$WORK/src/vcpkg"
export ANDROID_NDK_HOME="$NDK"

# c++_static: libc++ goes inside the one .so, so the app packages no libc++_shared.so that could clash with another
# library's copy.
cmake -G Ninja -S "$WORK/src/valhalla" -B "$BUILD" \
  -DCMAKE_TOOLCHAIN_FILE="$VCPKG_ROOT/scripts/buildsystems/vcpkg.cmake" \
  -DVCPKG_CHAINLOAD_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DVCPKG_OVERLAY_TRIPLETS="$HERE/triplets" \
  -DVCPKG_OVERLAY_PORTS="$OVERLAY" \
  -DVCPKG_TARGET_TRIPLET=arm64-android \
  -DVCPKG_MANIFEST_DIR="$MANIFEST" \
  -DVCPKG_INSTALLED_DIR="$WORK/vcpkg_installed" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_static \
  -DCMAKE_BUILD_TYPE=Release \
  -DENABLE_DATA_TOOLS=ON -DENABLE_TOOLS=OFF -DENABLE_SERVICES=OFF -DENABLE_HTTP=OFF \
  -DENABLE_PYTHON_BINDINGS=OFF -DENABLE_TESTS=OFF -DENABLE_GEOTIFF=OFF -DENABLE_CCACHE=OFF \
  -DENABLE_SINGLE_FILES_WERROR=OFF -DENABLE_STATIC_LIBRARY_MODULES=ON -DBUILD_SHARED_LIBS=OFF \
  -DCALM_MAPS_JNI_DIR="$HERE/jni"

cmake --build "$BUILD" --target calmvalhalla -- -j"$(sysctl -n hw.ncpu)"

OUT="$APP/src/main/jniLibs/arm64-v8a"
mkdir -p "$OUT"
"$NDK/toolchains/llvm/prebuilt/$HOST_TAG/bin/llvm-strip" --strip-unneeded -o "$OUT/libcalmvalhalla.so" "$BUILD/libcalmvalhalla.so"
ls -l "$OUT/libcalmvalhalla.so"
# What it needs from the phone: only Android's own system libraries.
"$NDK/toolchains/llvm/prebuilt/$HOST_TAG/bin/llvm-readelf" -d "$OUT/libcalmvalhalla.so" | grep NEEDED
