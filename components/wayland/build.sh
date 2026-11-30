#!/usr/bin/env bash
# Cross-builds the Wayland client stack winewayland.drv links against (libffi, libwayland-client,
# libxml2, libxkbcommon, libxkbregistry) for Lunaris' glibc. Run on Linux (WSL is fine).
# Needs: gcc gcc-aarch64-linux-gnu make meson (>= 1.4) ninja-build pkgconf libexpat1-dev bison git,
# and ../glibc/build.sh output.
set -euo pipefail

wayland_version=1.26.0
ffi_version=3.8.2
xml_version=2.15.4
xkb_version=1.13.2
xkb_commit=d1442aaa6b635551182e83c3b55037f4c118c962
work="${LUNARIS_BUILD:-$HOME/lunaris-build}"
glibc="$work/out/glibc"
headers="${KERNEL_HEADERS:-$work/kernel-headers}"
build="$work/build-wayland"
out="$work/out/wayland"
host="$work/out/wayland-host"
meson="${MESON:-meson}"

[[ -f "$glibc/usr/lib64/libc.so" ]] || { echo "build glibc first" >&2; exit 1; }
mkdir -p "$work/dl" "$work/src"

fetch() {
    local file="$work/dl/${1##*/}"
    [[ -f "$file" ]] || curl -fsSL -o "$file" "$1"
    echo "$2  $file" | sha256sum -c - >&2
    tar -C "$work/src" -xf "$file"
}

rm -rf "$build" "$out" "$host" \
    "$work/src/wayland-$wayland_version" "$work/src/libffi-$ffi_version" \
    "$work/src/libxml2-$xml_version" "$work/src/libxkbcommon-$xkb_version"
fetch "https://gitlab.freedesktop.org/wayland/wayland/-/releases/$wayland_version/downloads/wayland-$wayland_version.tar.xz" \
    64176eaa46e4969903e286f8e5ef8331affc17fdf03ac9b58381d2b23162b7a3
fetch "https://github.com/libffi/libffi/releases/download/v$ffi_version/libffi-$ffi_version.tar.gz" \
    a699fda2b090c4b46cb79cf60c4dacfce480eb05742c0de66acf3af174a47f92
fetch "https://download.gnome.org/sources/libxml2/${xml_version%.*}/libxml2-$xml_version.tar.xz" \
    98087fd181d9070724f3fbc65c7377db03038eb92bd882374daff44940138821

xkb_git="$work/dl/libxkbcommon-$xkb_version"
[[ -d "$xkb_git" ]] || git clone -q --depth 1 --branch "xkbcommon-$xkb_version" \
    https://github.com/xkbcommon/libxkbcommon.git "$xkb_git"
[[ "$(git -C "$xkb_git" rev-parse HEAD)" == "$xkb_commit" ]] || { echo "libxkbcommon commit mismatch" >&2; exit 1; }
mkdir -p "$work/src/libxkbcommon-$xkb_version"
git -C "$xkb_git" archive HEAD | tar -C "$work/src/libxkbcommon-$xkb_version" -x

mkdir -p "$build"

# wayland-scanner for the build machine, same version as the libraries.
"$meson" setup --wrap-mode=nodownload "$build/scanner" "$work/src/wayland-$wayland_version" --prefix="$host" --libdir=lib \
    -Dlibraries=false -Dtests=false -Ddocumentation=false -Ddtd_validation=false
"$meson" install -C "$build/scanner"

cat > "$build/cross.ini" <<EOF
[binaries]
c = 'aarch64-linux-gnu-gcc'
ar = 'aarch64-linux-gnu-ar'
strip = 'aarch64-linux-gnu-strip'
pkg-config = 'pkgconf'

[properties]
sys_root = '$out'
pkg_config_libdir = '$out/usr/lib/pkgconfig:$out/usr/share/pkgconfig'

[built-in options]
c_args = ['--sysroot=$glibc', '-isystem', '$headers']
c_link_args = ['--sysroot=$glibc', '-B$glibc/usr/lib64', '-L$glibc/usr/lib64', '-Wl,-rpath-link=$out/usr/lib']

[host_machine]
system = 'linux'
cpu_family = 'aarch64'
cpu = 'aarch64'
endian = 'little'
EOF

cross() {
    local name=$1 dir=$2; shift 2
    "$meson" setup --wrap-mode=nodownload "$build/$name" "$dir" --cross-file "$build/cross.ini" \
        --prefix=/usr --libdir=lib --buildtype=release -Ddefault_library=shared \
        -Dbuild.pkg_config_path="$host/lib/pkgconfig:$host/share/pkgconfig" "$@"
    DESTDIR="$out" "$meson" install -C "$build/$name"
}

mkdir -p "$build/libffi"
(cd "$build/libffi" && "$work/src/libffi-$ffi_version/configure" \
    --host=aarch64-linux-gnu --prefix=/usr --libdir=/usr/lib \
    --disable-static --disable-docs --disable-multi-os-directory \
    CC="aarch64-linux-gnu-gcc --sysroot=$glibc -isystem $headers -B$glibc/usr/lib64 -L$glibc/usr/lib64" \
    && make -j"$(nproc)" && make install DESTDIR="$out")

cross wayland "$work/src/wayland-$wayland_version" \
    -Dlibraries=true -Dscanner=false -Dtests=false -Ddocumentation=false -Ddtd_validation=false

cross libxml2 "$work/src/libxml2-$xml_version" \
    -Dminimum=true -Dvalid=enabled -Dthreads=enabled -Dsax1=enabled

cross libxkbcommon "$work/src/libxkbcommon-$xkb_version" \
    -Denable-xkbregistry=true -Denable-tools=false -Denable-x11=false -Denable-wayland=false \
    -Denable-docs=false -Denable-bash-completion=false

find "$out" -name '*.la' -delete
