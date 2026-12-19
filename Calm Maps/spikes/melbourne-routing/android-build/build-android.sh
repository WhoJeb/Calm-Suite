#!/bin/bash
# Cross-compile Valhalla 3.9.3 with its data tools (valhalla_build_tiles, valhalla_build_admins,
# valhalla_add_predicted_traffic) and valhalla_service for Android arm64, fully static, using vcpkg + the NDK.
#
# Usage: build-android.sh <work-dir>
#   <work-dir> gets src/valhalla (3.9.3), src/vcpkg (pinned to Valhalla's own vcpkg baseline) and build/android-arm64.
# Needs on the Mac: Homebrew cmake, ninja, pkgconf, autoconf, autoconf-archive, automake, libtool; the Android NDK.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
WORK="${1:?usage: build-android.sh <work-dir>}"
NDK="${ANDROID_NDK_HOME:-$HOME/Library/Android/sdk/ndk/28.2.13676358}"
VALHALLA_TAG=3.9.3
VCPKG_BASELINE=66c0373dc7fca549e5803087b9487edfe3aca0a1   # from valhalla 3.9.3 vcpkg-configuration.json

mkdir -p "$WORK/src"
cd "$WORK/src"
[ -d valhalla ] || git clone -q --depth 1 --branch "$VALHALLA_TAG" --recurse-submodules --shallow-submodules \
  https://github.com/valhalla/valhalla.git valhalla
if [ ! -d vcpkg ]; then
  git clone -q https://github.com/microsoft/vcpkg.git vcpkg
  git -C vcpkg checkout -q "$VCPKG_BASELINE"
  vcpkg/bootstrap-vcpkg.sh -disableMetrics
fi

# Valhalla's CMake insists on the spatialite CLI tools being found (only to make tz.sqlite). When cross-compiling
# they'd have to be target binaries, which we don't need on the phone, so drop that check.
python3 - "$WORK/src/valhalla/CMakeLists.txt" <<'PY'
import sys, re
p = sys.argv[1]
s = open(p).read()
s2 = s.replace('if(NOT SPATIALITE_TOOL_EXECUTABLE OR NOT SPATIALITE_EXECUTABLE)', 'if(FALSE)')
if s2 != s:
    open(p, 'w').write(s2)
    print("patched spatialite-tools check")
PY

# ST_MakeValid needs spatialite's RTTOPO feature, and librttopo's autotools build doesn't cross-compile for Android
# under vcpkg (its configure loses the NDK target while checking for geos_c.h). Spatialite's GEOS-based
# GEOSMakeValid() does the same job for admin polygons, so use that in the one place Valhalla calls it.
python3 - "$WORK/src/valhalla/src/mjolnir/adminbuilder.cc" <<'PY'
import sys
p = sys.argv[1]
s = open(p).read()
# GEOSMakeValid can hand back a POLYGON, and the admins.geom column only takes MULTIPOLYGON: cast after, not before.
new = 'CastToMulti(GEOSMakeValid(GeomFromText(?, 4326)))'
for old in ('ST_MakeValid(CastToMulti(GeomFromText(?, 4326)))', 'GEOSMakeValid(CastToMulti(GeomFromText(?, 4326)))'):
    if old in s:
        open(p, 'w').write(s.replace(old, new))
        print("patched adminbuilder.cc ST_MakeValid -> CastToMulti(GEOSMakeValid(...))")
PY

# NDK libc++: streampos - int64_t is ambiguous (streamoff is long long, int64_t is long). One cast fixes it.
python3 - "$WORK/src/valhalla/src/mjolnir/graphtilebuilder.cc" <<'PY'
import sys
p = sys.argv[1]
s = open(p).read()
old = 'int64_t edge_info_size = in_mem.tellp() - current_size;'
if old in s:
    open(p, 'w').write(s.replace(old, 'int64_t edge_info_size = static_cast<int64_t>(in_mem.tellp()) - current_size;'))
    print("patched graphtilebuilder.cc tellp cast")
PY

# vcpkg's luajit port never sets TARGET_SYS for Android, so LuaJIT's buildvm (built for the Mac host) writes Mach-O
# assembly that the NDK can't assemble. Overlay the port with TARGET_SYS=Linux for Android (Android is Linux to
# LuaJIT, which then emits ELF).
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

# Manifest lives here, not in valhalla's tree (valhalla's pulls gdal, curl, nanobind, spatialite-tools we don't need).
MANIFEST="$WORK/manifest"
mkdir -p "$MANIFEST"
cp "$HERE/vcpkg.json" "$MANIFEST/vcpkg.json"
cat > "$MANIFEST/vcpkg-configuration.json" <<JSON
{ "default-registry": { "kind": "builtin", "baseline": "$VCPKG_BASELINE" } }
JSON

BUILD="$WORK/build/android-arm64"
mkdir -p "$BUILD"
export VCPKG_ROOT="$WORK/src/vcpkg"
export ANDROID_NDK_HOME="$NDK"

cmake -G Ninja -S "$WORK/src/valhalla" -B "$BUILD" \
  -DCMAKE_TOOLCHAIN_FILE="$VCPKG_ROOT/scripts/buildsystems/vcpkg.cmake" \
  -DVCPKG_CHAINLOAD_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DVCPKG_OVERLAY_TRIPLETS="$HERE/triplets" \
  -DVCPKG_OVERLAY_PORTS="$OVERLAY" \
  -DVCPKG_TARGET_TRIPLET=arm64-android \
  -DVCPKG_MANIFEST_DIR="$MANIFEST" \
  -DVCPKG_INSTALLED_DIR="$WORK/vcpkg_installed" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 \
  -DCMAKE_BUILD_TYPE=Release \
  -DENABLE_DATA_TOOLS=ON -DENABLE_TOOLS=ON -DENABLE_SERVICES=OFF -DENABLE_HTTP=OFF \
  -DENABLE_PYTHON_BINDINGS=OFF -DENABLE_TESTS=OFF -DENABLE_GEOTIFF=OFF -DENABLE_CCACHE=OFF \
  -DENABLE_SINGLE_FILES_WERROR=OFF -DENABLE_STATIC_LIBRARY_MODULES=ON -DBUILD_SHARED_LIBS=OFF \
  -DCMAKE_EXE_LINKER_FLAGS="-static-libstdc++"

cmake --build "$BUILD" --target valhalla_build_tiles valhalla_build_admins valhalla_add_predicted_traffic \
  valhalla_service valhalla_ways_to_edges -- -k 0 -j"$(sysctl -n hw.ncpu)"

mkdir -p "$WORK/out/android-arm64"
for t in valhalla_build_tiles valhalla_build_admins valhalla_add_predicted_traffic valhalla_service valhalla_ways_to_edges; do
  cp "$BUILD/$t" "$WORK/out/android-arm64/"
done
"$NDK/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-strip" "$WORK/out/android-arm64"/valhalla_*
# The tools link the NDK's shared libc++; it goes next to them (build-on-phone.sh sets LD_LIBRARY_PATH).
cp "$NDK/toolchains/llvm/prebuilt/darwin-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" "$WORK/out/android-arm64/"
ls -l "$WORK/out/android-arm64"
