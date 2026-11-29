#!/usr/bin/env bash
# Cross-builds glibc for aarch64 Android app processes. Run on Linux (WSL is fine).
# Needs: gcc-aarch64-linux-gnu gcc make bison gawk python3
set -euo pipefail

version=2.44
sha256=37f600f2bef3c5e8300147059568b2a2e40a7ad6ccc65ce942556d49429cc667
here="$(cd "$(dirname "$0")" && pwd)"
work="${LUNARIS_BUILD:-$HOME/lunaris-build}"
tarball="$work/dl/glibc-$version.tar.xz"
src="$work/src/glibc-$version"
build="$work/build-glibc"
out="$work/out/glibc"
# arm64 Linux UAPI headers (linux/, asm/, asm-generic/ ...), e.g. from `make headers_install ARCH=arm64`.
headers="${KERNEL_HEADERS:-$work/kernel-headers}"
[[ -f "$headers/linux/version.h" && -d "$headers/asm" ]] || { echo "arm64 kernel headers not found in $headers" >&2; exit 1; }

mkdir -p "$work/dl" "$work/src"
[[ -f "$tarball" ]] || curl -fsS -o "$tarball" "https://ftp.gnu.org/gnu/glibc/glibc-$version.tar.xz"
echo "$sha256  $tarball" | sha256sum -c -

rm -rf "$src" "$build" "$out"
tar -C "$work/src" -xf "$tarball"
for p in "$here"/patches/*.patch; do patch -d "$src" -p1 --forward < "$p"; done
cp "$here/../exec/lunaris_exec.h" "$src/sysdeps/unix/sysv/linux/aarch64/"

mkdir -p "$build"
cd "$build"
"$src/configure" \
    --host=aarch64-linux-gnu \
    --prefix=/usr \
    --with-headers="$headers" \
    --disable-werror \
    --disable-profile \
    --disable-nscd \
    --disable-timezone-tools \
    --without-selinux
# WSL2 stamps fresh files up to ~1 s in the future, which can trip make's
# parallel relinking once; a second incremental pass settles it.
make -j"$(nproc)" || make -j"$(nproc)"
make install DESTDIR="$out"
