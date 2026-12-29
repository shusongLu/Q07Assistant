#!/bin/sh
# Build libq07can.so for the Q07 head unit (arm64, Android 11 / API 30).
# Requires: Android NDK sysroot + a host clang (on the phone arm64 Ubuntu,
# apt install clang lld is enough; the NDK's own x86_64 clang cannot run here).
set -eu
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
NDK_ROOT="${NDK_ROOT:-/root/android-sdk/ndk/27.3.13750724/toolchains/llvm/prebuilt/linux-x86_64}"
SYSROOT="$NDK_ROOT/sysroot"
RESOURCE_DIR="$NDK_ROOT/lib/clang/18"
OUT="$ROOT/carapp/src/main/jniLibs/arm64-v8a/libq07can.so"
mkdir -p "$(dirname "$OUT")"
clang++ --target=aarch64-linux-android30 --sysroot="$SYSROOT" \
  -resource-dir="$RESOURCE_DIR" -fuse-ld=lld -rtlib=compiler-rt -unwindlib=libunwind \
  -shared -fPIC -fvisibility=hidden -O2 -std=c++17 -stdlib=libc++ -static-libstdc++ \
  -I"$SYSROOT/usr/include" \
  -o "$OUT" "$ROOT/native/q07can/q07can.cpp" -llog -ldl
echo "$OUT"
