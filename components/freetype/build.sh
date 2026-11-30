#!/usr/bin/env bash
# Cross-builds libfreetype.so.6 (no optional dependencies) for Lunaris' glibc; Wine loads it for
# all text rendering. Also builds a copy for the build machine, used by Wine's font tools.
# Run on Linux (WSL is fine).
# Needs: gcc gcc-aarch64-linux-gnu meson ninja-build gpg, and ../glibc/build.sh output.
set -euo pipefail

version=2.15.0
sha256=93cd47eb719c325107f2d3cf087d06299e944c3b48a40b55537302304dea1dd5
# Werner Lemberg <wl@gnu.org>
signer=E30674707856409FF1948010BE6C3AAC63AD8E3F
work="${LUNARIS_BUILD:-$HOME/lunaris-build}"
glibc="$work/out/glibc"
headers="${KERNEL_HEADERS:-$work/kernel-headers}"
build="$work/build-freetype"
out="$work/out/freetype"
host="$work/out/freetype-host"
meson="${MESON:-meson}"

[[ -f "$glibc/usr/lib64/libc.so" ]] || { echo "build glibc first" >&2; exit 1; }
mkdir -p "$work/dl/sig" "$work/src"

tarball="$work/dl/freetype-$version.tar.xz"
sig="$work/dl/sig/freetype-$version.tar.xz.sig"
keyring="$work/dl/freetype-signer.gpg"
url="https://download.savannah.gnu.org/releases/freetype/freetype-$version.tar.xz"
[[ -f "$tarball" ]] || curl -fsSL -o "$tarball" "$url"
[[ -f "$sig" ]] || curl -fsSL -o "$sig" "$url.sig"
[[ -f "$keyring" ]] || gpg -q --no-default-keyring --keyring "$keyring" \
    --keyserver hkps://keyserver.ubuntu.com --recv-keys "$signer"
gpgv --keyring "$keyring" "$sig" "$tarball"
echo "$sha256  $tarball" | sha256sum -c -

rm -rf "$build" "$out" "$host" "$work/src/freetype-$version"
tar -C "$work/src" -xf "$tarball"
mkdir -p "$build"

cat > "$build/cross.ini" <<EOF
[binaries]
c = 'aarch64-linux-gnu-gcc'
ar = 'aarch64-linux-gnu-ar'
strip = 'aarch64-linux-gnu-strip'

[built-in options]
c_args = ['--sysroot=$glibc', '-isystem', '$headers']
c_link_args = ['--sysroot=$glibc', '-B$glibc/usr/lib64', '-L$glibc/usr/lib64']

[host_machine]
system = 'linux'
cpu_family = 'aarch64'
cpu = 'aarch64'
endian = 'little'
EOF

options=(--libdir=lib --buildtype=release -Ddefault_library=shared -Dtests=disabled
         -Dbrotli=disabled -Dbzip2=disabled -Dharfbuzz=disabled -Dpng=disabled -Dzlib=disabled)

"$meson" setup --wrap-mode=nodownload "$build/ft" "$work/src/freetype-$version" --cross-file "$build/cross.ini" \
    --prefix=/usr "${options[@]}"
DESTDIR="$out" "$meson" install -C "$build/ft"

# Wine's build-machine tools (sfnt2fon) need it too.
"$meson" setup --wrap-mode=nodownload "$build/host" "$work/src/freetype-$version" --prefix="$host" "${options[@]}"
"$meson" install -C "$build/host"
