#!/usr/bin/env bash
# Cross-builds ARM64 Wine (aarch64 + arm64ec PE, and i386 PE for 32-bit programs under WoW64)
# against Lunaris' glibc. Run on Linux (WSL is fine).
# Needs: gcc gcc-aarch64-linux-gnu make flex bison pkgconf, llvm-mingw, and the output of
# ../glibc/build.sh, ../wayland/build.sh, ../freetype/build.sh, ../gnutls/build.sh, ../gpu/build.sh and ../pulseaudio/build.sh.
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
wayland="$work/out/wayland"
freetype="$work/out/freetype"
gnutls="$work/out/gnutls"
gpu="$work/out/gpu"
pulse="$work/out/pulseaudio"
headers="${KERNEL_HEADERS:-$work/kernel-headers}"
mingw="${LLVM_MINGW:-$(ls -d "$work"/toolchains/llvm-mingw-*-ubuntu-*-x86_64 | tail -1)}"

[[ -f "$glibc/usr/lib64/libc.so" ]] || { echo "build glibc first" >&2; exit 1; }
[[ -f "$wayland/usr/lib/libwayland-client.so" ]] || { echo "build wayland first" >&2; exit 1; }
[[ -f "$freetype/usr/lib/libfreetype.so" && -f "$work/out/freetype-host/lib/libfreetype.so" ]] \
    || { echo "build freetype first" >&2; exit 1; }
[[ -f "$gnutls/usr/lib/libgnutls.so" ]] || { echo "build gnutls first" >&2; exit 1; }
[[ -f "$gpu/usr/lib/libvulkan.so" ]] || { echo "build gpu first" >&2; exit 1; }
[[ -f "$pulse/usr/lib/libpulse.so" ]] || { echo "build pulseaudio first" >&2; exit 1; }
mkdir -p "$work/dl" "$work/src"
[[ -f "$tarball" ]] || curl -fsS -o "$tarball" "https://dl.winehq.org/wine/source/${version%%.*}.x/wine-$version.tar.xz"
echo "$sha256  $tarball" | sha256sum -c -

rm -rf "$src" "$tools" "$build" "$out"
tar -C "$work/src" -xf "$tarball"
for p in "$here"/patches/*.patch; do patch -d "$src" -p1 --forward < "$p"; done

without=(--without-x --without-fontconfig
         --without-alsa --without-oss --without-dbus --without-sdl --without-cups --without-gstreamer
         --without-krb5 --without-netapi --without-opencl --without-pcap --without-sane --without-udev
         --without-usb --without-v4l2 --without-gphoto
         --without-capi --without-inotify --without-ffmpeg)

# Host build tools (widl, winebuild, wrc, ...).
mkdir -p "$tools"
ft_host="$work/out/freetype-host"
(cd "$tools" && "$src/configure" --enable-win64 --without-mingw --disable-tests --without-wayland --without-vulkan --without-pulse --without-gnutls --with-freetype \
    "${without[@]}" FREETYPE_CFLAGS="-I$ft_host/include/freetype2" \
    FREETYPE_LIBS="-L$ft_host/lib -lfreetype -Wl,-rpath,$ft_host/lib" \
    && make -j"$(nproc)" __tooldeps__)

export PATH="$mingw/bin:$PATH"
export PKG_CONFIG=pkgconf PKG_CONFIG_SYSROOT_DIR="$wayland" PKG_CONFIG_PATH=
export PKG_CONFIG_LIBDIR="$wayland/usr/lib/pkgconfig:$wayland/usr/share/pkgconfig"
export WAYLAND_SCANNER="$work/out/wayland-host/bin/wayland-scanner"
export FREETYPE_CFLAGS="-I$freetype/usr/include/freetype2" FREETYPE_LIBS="-L$freetype/usr/lib -lfreetype"
export PULSE_CFLAGS="-I$pulse/usr/include" PULSE_LIBS="-L$pulse/usr/lib -lpulse"
export GNUTLS_CFLAGS="-I$gnutls/usr/include" GNUTLS_LIBS="-L$gnutls/usr/lib -lgnutls"
export EGL_CFLAGS="-I$gpu/usr/include" EGL_LIBS="-L$gpu/usr/lib -lEGL"
cc="aarch64-linux-gnu-gcc --sysroot=$glibc -isystem $headers -B$glibc/usr/lib64 -L$glibc/usr/lib64 -L$gpu/usr/lib -Wl,-rpath-link=$glibc/lib64:$wayland/usr/lib:$freetype/usr/lib:$gpu/usr/lib:$pulse/usr/lib:$pulse/usr/lib/pulseaudio:$gnutls/usr/lib"
mkdir -p "$build"
cd "$build"
"$src/configure" \
    --host=aarch64-linux-gnu \
    --with-wine-tools="$tools" \
    --enable-archs=arm64ec,aarch64,i386 \
    --prefix=/ \
    --disable-tests \
    --with-freetype \
    --with-vulkan --with-opengl --with-pulse --with-gnutls \
    "${without[@]}" \
    CC="$cc"
make -j"$(nproc)" || make -j"$(nproc)"
make install DESTDIR="$out"
