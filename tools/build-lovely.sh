#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Rebuilds the two prebuilt pieces behind mod support (arm64 only):
#   love/src/jni/lovely/arm64-v8a/liblovely.a          Lovely (MIT), from source
#   love/src/jni/LuaJIT-2.1/android/arm64-v8a/libluajit.a  LuaJIT with Lovely's luajit.patch
# The patch is already applied to love/src/jni/LuaJIT-2.1/src, with one change
# of ours: lovely_init only runs when LOVELY_MOD_DIR is set, so the game runs
# untouched unless mods are turned on in the launcher.
#
# Needs: rustup (the repo pins a nightly toolchain), the Android NDK, and a
# host clang. Usage: tools/build-lovely.sh [path to a lovely-injector clone]
set -euo pipefail

LOVELY_COMMIT=073060e   # v0.10.0
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="${1:-$ROOT/../vendor/lovely-injector}"
NDK="${ANDROID_NDK_HOME:-/opt/homebrew/share/android-commandlinetools/ndk/25.2.9519653}"
TC="$NDK/toolchains/llvm/prebuilt/$(uname -s | tr A-Z a-z)-x86_64/bin"
API=21

if [ ! -d "$SRC" ]; then
  git clone https://github.com/ethangreen-dev/lovely-injector "$SRC"
fi
git -C "$SRC" fetch -q origin "$LOVELY_COMMIT" 2>/dev/null || true
git -C "$SRC" checkout -q "$LOVELY_COMMIT"

# Lovely.
(
  cd "$SRC"
  rustup target add aarch64-linux-android >/dev/null
  export CC_aarch64_linux_android="$TC/aarch64-linux-android$API-clang"
  export AR_aarch64_linux_android="$TC/llvm-ar"
  export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$TC/aarch64-linux-android$API-clang"
  cargo build -q --package liblovely --release --target aarch64-linux-android
)
mkdir -p "$ROOT/love/src/jni/lovely/arm64-v8a"
cp "$SRC/target/aarch64-linux-android/release/liblovely.a" "$ROOT/love/src/jni/lovely/arm64-v8a/"
"$TC/llvm-strip" --strip-debug "$ROOT/love/src/jni/lovely/arm64-v8a/liblovely.a"
cp "$SRC/LICENSE.md" "$ROOT/love/src/jni/lovely/LICENSE.md"

# LuaJIT (static, arm64). Its build tools run on the host, so they need the
# system clang, not the NDK's.
(
  cd "$ROOT/love/src/jni/LuaJIT-2.1"
  export PATH="$TC:$PATH"
  make clean >/dev/null 2>&1 || true
  make HOST_CC=/usr/bin/clang CC=clang CROSS=aarch64-linux-android- \
    STATIC_CC="aarch64-linux-android$API-clang -fPIC" DYNAMIC_CC="aarch64-linux-android$API-clang -fPIC" \
    TARGET_AR="llvm-ar rcus" TARGET_SYS=Linux TARGET_LD="aarch64-linux-android$API-clang" \
    TARGET_LDFLAGS="-fuse-ld=lld" TARGET_STRIP=llvm-strip TARGET_SONAME=libluajit.so CCDEBUG=-g \
    "GIT_RELVER=cp ../.relver luajit_relver.txt" BUILDMODE=static amalg -j8 >/dev/null 2>&1 || true
  # The luajit executable doesn't link without Lovely; only the library matters.
  test -f src/libluajit.a
  cp src/libluajit.a android/arm64-v8a/libluajit.a
  make clean >/dev/null 2>&1 || true
)
echo "Rebuilt liblovely.a and libluajit.a for arm64-v8a."
