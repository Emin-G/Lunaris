#!/usr/bin/env bash
# Builds the glibc runtime tests against the output of ../build.sh.
# On the device: LUNARIS_LD_SO=<ld.so> LUNARIS_LD_LIBRARY_PATH=<libdir> SPIKE_SELF=<path to exec> \
#   $LUNARIS_LD_SO --library-path <libdir> <test>
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
work="${LUNARIS_BUILD:-$HOME/lunaris-build}"
glibc="$work/out/glibc"
headers="${KERNEL_HEADERS:-$work/kernel-headers}"
out="${1:-$work/out/glibc-tests}"

mkdir -p "$out"
for src in "$here"/*.c; do
    aarch64-linux-gnu-gcc --sysroot="$glibc" -isystem "$headers" \
        -B "$glibc/usr/lib64" -L "$glibc/usr/lib64" \
        -O2 -Wall -o "$out/$(basename "$src" .c)" "$src"
done
ls -l "$out"
