#!/usr/bin/env bash
# Builds FEX's emulator DLLs: libarm64ecfex.dll, which Wine loads to run x86_64 code in ARM64EC
# processes, and libwow64fex.dll for 32-bit x86 code under WoW64; and their unixlibs for Lunaris' glibc. Same configuration as
# FEX's own Wine DLL CI. Run on Linux (WSL is fine).
# Needs: git cmake ninja-build python3 g++-aarch64-linux-gnu, llvm-mingw and ../glibc/build.sh output.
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
glibc="$work/out/glibc"
headers="${KERNEL_HEADERS:-$work/kernel-headers}"

[[ -f "$glibc/usr/lib64/libc.so" ]] || { echo "build glibc first" >&2; exit 1; }
mkdir -p "$work/dl"
[[ -d "$src" ]] || git clone -q --depth 1 --branch "FEX-$version" https://github.com/FEX-Emu/FEX.git "$src"
[[ "$(git -C "$src" rev-parse HEAD)" == "$commit" ]] || { echo "FEX commit mismatch" >&2; exit 1; }
git -C "$src" submodule update --init --depth 1 "${submodules[@]}"

rm -rf "$build" "$out"

# The runtime library directory has no libstdc++, so link the C++ runtime in.
sysroot="--sysroot=$glibc -isystem $headers -B$glibc/usr/lib64 -L$glibc/usr/lib64"
cmake -S "$src/Source/Windows/UnixLib" -B "$build/unixlib" -G Ninja -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_SYSTEM_NAME=Linux -DCMAKE_SYSTEM_PROCESSOR=aarch64 \
    -DCMAKE_CXX_COMPILER=aarch64-linux-gnu-g++ -DCMAKE_CXX_FLAGS="$sysroot" \
    -DCMAKE_SHARED_LINKER_FLAGS="$sysroot -static-libstdc++ -static-libgcc -Wl,--as-needed" \
    -DCMAKE_INSTALL_PREFIX=/usr -DCMAKE_INSTALL_LIBDIR=/usr/lib/wine/aarch64-unix
cmake --build "$build/unixlib"
DESTDIR="$out" cmake --install "$build/unixlib"

export PATH="$mingw/bin:$PATH"
cmake -S "$src" -B "$build/arm64ec" -G Ninja -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_TOOLCHAIN_FILE="$src/Data/CMake/toolchain_mingw.cmake" -DMINGW_TRIPLE=arm64ec-w64-mingw32 \
    -DCMAKE_INSTALL_PREFIX=/usr -DCMAKE_INSTALL_LIBDIR=/usr/lib/wine/aarch64-windows \
    -DENABLE_LTO=False -DENABLE_ASSERTIONS=False -DENABLE_JEMALLOC_GLIBC_ALLOC=False -DBUILD_TESTING=False \
    -DTUNE_ARCH=generic -DTUNE_CPU=none -DRANGES_NATIVE=OFF
cmake --build "$build/arm64ec"
DESTDIR="$out" cmake --install "$build/arm64ec"

# The same for 32-bit x86 programs, which WoW64 runs in plain ARM64 processes.
cmake -S "$src" -B "$build/wow64" -G Ninja -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_TOOLCHAIN_FILE="$src/Data/CMake/toolchain_mingw.cmake" -DMINGW_TRIPLE=aarch64-w64-mingw32 \
    -DCMAKE_INSTALL_PREFIX=/usr -DCMAKE_INSTALL_LIBDIR=/usr/lib/wine/aarch64-windows \
    -DENABLE_LTO=False -DENABLE_ASSERTIONS=False -DENABLE_JEMALLOC_GLIBC_ALLOC=False -DBUILD_TESTING=False \
    -DTUNE_ARCH=generic -DTUNE_CPU=none -DRANGES_NATIVE=OFF
cmake --build "$build/wow64"
DESTDIR="$out" cmake --install "$build/wow64"
