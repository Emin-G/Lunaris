#!/usr/bin/env bash
# Refreshes third_party/{wayland,libffi,wayland-protocols,xkeyboard-config} from the
# verified sources that ../wayland/build.sh and ../wine/build.sh unpack. Run on Linux (WSL is fine).
# Needs: xkb-data (xkeyboard-config).
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../.." && pwd)"
work="${LUNARIS_BUILD:-$HOME/lunaris-build}"
wl="$work/src/wayland-1.26.0"
ffi="$work/src/libffi-3.8.2"
ffi_build="$work/build-wayland/libffi"
wine="$work/src/wine-11.23/dlls/winewayland.drv"
scanner="$work/out/wayland-host/bin/wayland-scanner"
protocols=(xdg-shell viewporter text-input-unstable-v3)
proto="$root/third_party/wayland-protocols"

rm -rf "$root/third_party/wayland" "$root/third_party/libffi" "$proto"
mkdir -p "$root/third_party/wayland/src" "$root/third_party/libffi/src/aarch64" \
    "$root/third_party/libffi/include" "$proto"

dst="$root/third_party/wayland"
cp "$wl/COPYING" "$dst/"
cp "$wl"/src/{connection.c,event-loop.c,timespec-util.h,wayland-os.c,wayland-os.h,wayland-private.h} "$dst/src/"
cp "$wl"/src/{wayland-server.c,wayland-server.h,wayland-server-core.h,wayland-server-private.h} "$dst/src/"
cp "$wl"/src/{wayland-shm.c,wayland-util.c,wayland-util.h} "$dst/src/"
"$scanner" -s public-code "$wl/protocol/wayland.xml" "$dst/src/wayland-protocol.c"
"$scanner" -s server-header "$wl/protocol/wayland.xml" "$dst/src/wayland-server-protocol.h"
sed -e 's/@WAYLAND_VERSION_MAJOR@/1/' -e 's/@WAYLAND_VERSION_MINOR@/26/' -e 's/@WAYLAND_VERSION_MICRO@/0/' \
    -e 's/@WAYLAND_VERSION@/1.26.0/' "$wl/src/wayland-version.h.in" > "$dst/src/wayland-version.h"
cat > "$dst/config.h" <<'EOF'
#pragma once
#define HAVE_ACCEPT4
#define HAVE_BROKEN_MSG_CMSG_CLOEXEC 0
#define HAVE_GETTID
#define HAVE_MKOSTEMP
#define HAVE_MREMAP
#define HAVE_POSIX_FALLOCATE
#define HAVE_PRCTL
#define HAVE_STRNDUP
#define HAVE_SYS_PRCTL_H
#define HAVE_XUCRED_CR_PID 0
#define PACKAGE "wayland"
#define PACKAGE_VERSION "1.26.0"
EOF

dst="$root/third_party/libffi"
cp "$ffi/LICENSE" "$dst/"
cp "$ffi"/src/{closures.c,dlmalloc.c,prep_cif.c,types.c} "$dst/src/"
cp "$ffi"/src/aarch64/{ffi.c,internal.h,sysv.S} "$dst/src/aarch64/"
cp "$ffi"/include/{ffi_cfi.h,ffi_common.h,tramp.h} "$ffi/src/aarch64/ffitarget.h" "$ffi_build/include/ffi.h" "$dst/include/"
# Only ffi_call is used: drop static trampolines and the glibc-only bits.
grep -vE 'define (FFI_EXEC_STATIC_TRAMP|HAVE_MEMFD_CREATE|LIBFFI_GNU_SYMBOL_VERSIONING|LT_OBJDIR) ' \
    "$ffi_build/fficonfig.h" > "$dst/include/fficonfig.h"

# Fully resolved US keymap: clients get no XKB data files on the device. Built with the same
# verified libxkbcommon source; the rules and symbols come from the system's xkeyboard-config.
xkb_src="$work/src/libxkbcommon-1.13.2"
xkb_host="$work/build-xkb-host"
if [[ ! -x "$xkb_host/xkbcli-compile-keymap" ]]; then
    "${MESON:-meson}" setup "$xkb_host" "$xkb_src" -Denable-tools=true -Denable-x11=false \
        -Denable-wayland=false -Denable-docs=false -Denable-xkbregistry=false -Denable-bash-completion=false
    ninja -C "$xkb_host"
fi
dst="$root/third_party/xkeyboard-config"
rm -rf "$dst"
mkdir -p "$dst"
cp /usr/share/doc/xkb-data/copyright "$dst/COPYING"
"$xkb_host/xkbcli-compile-keymap" --output-format 1 --rules evdev --model pc105 --layout us > "$dst/us.xkb"
# Layout registry that winewayland's keyboard setup refuses to start without (XKB_CONFIG_ROOT).
mkdir -p "$dst/rules"
cp /usr/share/X11/xkb/rules/evdev.xml "$dst/rules/"

for p in "${protocols[@]}"; do
    "$scanner" -s private-code "$wine/$p.xml" "$proto/$p-protocol.c"
    "$scanner" -s server-header "$wine/$p.xml" "$proto/$p-server-protocol.h"
done
# Lunaris' own, which its Wine patches speak too.
for xml in "$here"/protocol/*.xml; do
    p="$(basename "$xml" .xml)"
    "$scanner" -s private-code "$xml" "$proto/$p-protocol.c"
    "$scanner" -s server-header "$xml" "$proto/$p-server-protocol.h"
done
