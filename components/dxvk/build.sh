#!/usr/bin/env bash
# Builds DXVK (Direct3D 8/9/10/11 on Vulkan) as ARM64X DLLs: native code for ARM64EC processes, so
# only the program itself goes through FEX, not the translation layer. Run on Linux (WSL is fine).
# Needs: git meson ninja-build glslang-tools, and llvm-mingw.
set -euo pipefail

version=3.2
commit=1011dd97474a1c8c2608f3466429e4df45b36b7c
work="${LUNARIS_BUILD:-$HOME/lunaris-build}"
src="$work/dl/dxvk-$version"
build="$work/build-dxvk"
out="$work/out/dxvk"
meson="${MESON:-meson}"
mingw="${LLVM_MINGW:-$(ls -d "$work"/toolchains/llvm-mingw-*-ubuntu-*-x86_64 | tail -1)}"

mkdir -p "$work/dl"
[[ -d "$src" ]] || git -c advice.detachedHead=false clone -q --depth 1 --branch "v$version" \
    https://github.com/doitsujin/dxvk.git "$src"
[[ "$(git -C "$src" rev-parse HEAD)" == "$commit" ]] || { echo "DXVK commit mismatch" >&2; exit 1; }
git -C "$src" submodule update --init --recursive --depth 1
for p in "$(dirname "$0")"/patches/*.patch; do
    git -C "$src" apply --reverse --check "$p" 2>/dev/null || git -C "$src" apply "$p"
done

rm -rf "$build" "$out"
export PATH="$mingw/bin:$PATH"
"$meson" setup --wrap-mode=nodownload "$build" "$src" --cross-file "$src/build-arm64x.txt" \
    --prefix=/ --bindir=lib/wine/aarch64-windows --buildtype=release -Dbuild_id=false
"$meson" compile -C "$build"
DESTDIR="$out" "$meson" install -C "$build" --strip
