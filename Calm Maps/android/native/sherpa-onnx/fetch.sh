#!/bin/sh
# Fetches the prebuilt sherpa-onnx JNI library Calm voice runs on (ADR 0010 decision 1) and checks it.
# sherpa-onnx v1.13.8 (Apache-2.0), the last release with espeak-ng built in; ONNX Runtime 1.28.2 linked statically.
# Writes app/src/main/jniLibs/arm64-v8a/libsherpa-onnx-jni.so. Run from "Calm Maps/android".
set -eu
URL=https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.13.8/sherpa-onnx-v1.13.8-android-static-link-onnxruntime.tar.bz2
ARCHIVE_SHA256=7583ca385ae7d981e65468455c2ea2c9f2da383921dccfc5658d0dc19d309e6f
LIB_SHA256=b4a53d915c19cb6d09b1cdc9a8084be54419b647aab9097ffdfb46f30c3c4dd8

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
curl -fsSL -A "CalmMaps-build" -o "$work/sherpa.tar.bz2" "$URL"
echo "$ARCHIVE_SHA256  $work/sherpa.tar.bz2" | shasum -a 256 -c -
tar xjf "$work/sherpa.tar.bz2" -C "$work" ./jniLibs/arm64-v8a/libsherpa-onnx-jni.so
echo "$LIB_SHA256  $work/jniLibs/arm64-v8a/libsherpa-onnx-jni.so" | shasum -a 256 -c -
cp "$work/jniLibs/arm64-v8a/libsherpa-onnx-jni.so" app/src/main/jniLibs/arm64-v8a/
