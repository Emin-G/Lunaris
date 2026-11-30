#!/usr/bin/env bash
# Builds FEX's ARM64EC emulator DLL (libarm64ecfex.dll), which Wine loads to run x86_64 code in
# ARM64EC processes. Same configuration as FEX's own Wine DLL CI. Run on Linux (WSL is fine).
# Needs: git cmake ninja-build python3, and llvm-mingw.
set -euo pipefail

version=2611.1
commit=4f9c1f1e36443d22d7655477e34f51b95b685bf1
# Only what the MinGW build compiles; test binaries and other extras are left out.
submodules=(External/fmt External/range-v3 External/rpmalloc External/unordered_dense External/xxhash
            Source/Common/cpp-optparse)
work="${LUNARIS_BUILD:-$HOME/lunaris-build}"
src="$work/dl/FEX-$version"
build="$work/build-fex"
out="$work/out/fex"
mingw="${LLVM_MINGW:-$(ls -d "$work"/toolchains/llvm-mingw-*-ubuntu-*-x86_64 | tail -1)}"

mkdir -p "$work/dl"
[[ -d "$src" ]] || git clone -q --depth 1 --branch "FEX-$version" https://github.com/FEX-Emu/FEX.git "$src"
[[ "$(git -C "$src" rev-parse HEAD)" == "$commit" ]] || { echo "FEX commit mismatch" >&2; exit 1; }
git -C "$src" submodule update --init --depth 1 "${submodules[@]}"

rm -rf "$build" "$out"
export PATH="$mingw/bin:$PATH"
cmake -S "$src" -B "$build/arm64ec" -G Ninja -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_TOOLCHAIN_FILE="$src/Data/CMake/toolchain_mingw.cmake" -DMINGW_TRIPLE=arm64ec-w64-mingw32 \
    -DCMAKE_INSTALL_PREFIX=/usr -DCMAKE_INSTALL_LIBDIR=/usr/lib/wine/aarch64-windows \
    -DENABLE_LTO=False -DENABLE_ASSERTIONS=False -DENABLE_JEMALLOC_GLIBC_ALLOC=False -DBUILD_TESTING=False \
    -DTUNE_ARCH=generic -DTUNE_CPU=none -DRANGES_NATIVE=OFF
cmake --build "$build/arm64ec"
DESTDIR="$out" cmake --install "$build/arm64ec"
