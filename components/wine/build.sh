#!/usr/bin/env bash
# Cross-builds ARM64 Wine (aarch64 + arm64ec PE) against Lunaris' glibc. Run on Linux (WSL is fine).
# Needs: gcc gcc-aarch64-linux-gnu make flex bison, llvm-mingw, and ../glibc/build.sh output.
set -euo pipefail

version=11.23
sha256=b3eeee8837383b3eefb65e5b95851a2568d1dc54702cb100207dd0082b1a227f
here="$(cd "$(dirname "$0")" && pwd)"
work="${LUNARIS_BUILD:-$HOME/lunaris-build}"
tarball="$work/dl/wine-$version.tar.xz"
src="$work/src/wine-$version"
tools="$work/build-wine-tools"
build="$work/build-wine"
out="$work/out/wine"
glibc="$work/out/glibc"
headers="${KERNEL_HEADERS:-$work/kernel-headers}"
mingw="${LLVM_MINGW:-$(ls -d "$work"/toolchains/llvm-mingw-*-ubuntu-*-x86_64 | tail -1)}"

[[ -f "$glibc/usr/lib64/libc.so" ]] || { echo "build glibc first" >&2; exit 1; }
mkdir -p "$work/dl" "$work/src"
[[ -f "$tarball" ]] || curl -fsS -o "$tarball" "https://dl.winehq.org/wine/source/${version%%.*}.x/wine-$version.tar.xz"
echo "$sha256  $tarball" | sha256sum -c -

rm -rf "$src" "$tools" "$build" "$out"
tar -C "$work/src" -xf "$tarball"
for p in "$here"/patches/*.patch; do [[ -e "$p" ]] && patch -d "$src" -p1 --forward < "$p"; done

without=(--without-x --without-freetype --without-fontconfig --without-gnutls --without-pulse
         --without-alsa --without-oss --without-dbus --without-sdl --without-cups --without-gstreamer
         --without-krb5 --without-netapi --without-opencl --without-pcap --without-sane --without-udev
         --without-usb --without-v4l2 --without-vulkan --without-wayland --without-gphoto
         --without-capi --without-inotify --without-ffmpeg)

# Host build tools (widl, winebuild, wrc, ...).
mkdir -p "$tools"
(cd "$tools" && "$src/configure" --enable-win64 --without-mingw --disable-tests "${without[@]}" && make -j"$(nproc)" __tooldeps__)

export PATH="$mingw/bin:$PATH"
cc="aarch64-linux-gnu-gcc --sysroot=$glibc -isystem $headers -B$glibc/usr/lib64 -L$glibc/usr/lib64"
mkdir -p "$build"
cd "$build"
"$src/configure" \
    --host=aarch64-linux-gnu \
    --with-wine-tools="$tools" \
    --enable-archs=arm64ec,aarch64 \
    --prefix=/ \
    --disable-tests \
    "${without[@]}" \
    CC="$cc"
make -j"$(nproc)" || make -j"$(nproc)"
make install DESTDIR="$out"
