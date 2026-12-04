#!/usr/bin/env bash
# Refreshes third_party/lzma-sdk with the 7z decoder sources of the LZMA SDK.
# Source: https://github.com/ip7z/7zip/releases/download/26.06/lzma2606.7z (linked from https://www.7-zip.org/sdk.html),
# unpacked with 7z into $LUNARIS_BUILD/dl/lzma-sdk/src. Run on Linux (WSL is fine).
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../.." && pwd)"
work="${LUNARIS_BUILD:-$HOME/lunaris-build}"
archive="$work/dl/lzma-sdk/lzma2606.7z"
sdk="$work/dl/lzma-sdk/src"
sha256=1d9da340870b12712e9068be178a4436fbad785486b62aed6e2aa88ea1e3bb65

echo "$sha256  $archive" | sha256sum -c -

dst="$root/third_party/lzma-sdk"
rm -rf "$dst"
mkdir -p "$dst/C"
cp "$sdk/DOC/lzma-sdk.txt" "$dst/"
cp "$sdk"/C/{7zAlloc.c,7zArcIn.c,7zBuf.c,7zCrc.c,7zCrcOpt.c,7zDec.c,7zFile.c,7zStream.c} "$dst/C/"
cp "$sdk"/C/{Bcj2.c,Bra.c,Bra86.c,BraIA64.c,CpuArch.c,Delta.c,Lzma2Dec.c,LzmaDec.c} "$dst/C/"
cp "$sdk"/C/{7z.h,7zAlloc.h,7zBuf.h,7zCrc.h,7zFile.h,7zTypes.h,Bcj2.h,Bra.h,Compiler.h,CpuArch.h} "$dst/C/"
cp "$sdk"/C/{Delta.h,Lzma2Dec.h,LzmaDec.h,Precomp.h,RotateDefs.h} "$dst/C/"
