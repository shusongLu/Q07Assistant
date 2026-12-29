#!/bin/sh
# Build libq07raw.so for the Q07 head unit (arm64, Android 11 / API 30).
# Requires Android NDK clang toolchain.
set -eu
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="$ROOT/carapp/src/main/jniLibs/arm64-v8a/libq07raw.so"
mkdir -p "$(dirname "$OUT")"
${CC:-aarch64-linux-android30-clang++} -O3 -shared -fPIC -fvisibility=hidden -nostdlib++ \
  -o "$OUT" "$ROOT/native/q07raw/q07raw.cpp" -ljnigraphics -llog
echo "$OUT"
