#!/usr/bin/env bash
# Cross-builds GnuTLS and what it needs (GMP, Nettle, libtasn1) for Lunaris' glibc. Wine loads
# libgnutls.so.30 for schannel (HTTPS) and bcrypt, and checks certificates itself, so the
# optional parts (PKCS#11, IDN, certificate compression, TPM) are left out.
# Run on Linux (WSL is fine).
# Needs: gcc gcc-aarch64-linux-gnu make m4 pkgconf gpg, and ../glibc/build.sh output.
set -euo pipefail

gmp=6.3.0 gmp_sha256=a3c2b80201b89e68616f4ad30bc66aee4927c3ce50e33929ca819d5c43538898
nettle=4.0 nettle_sha256=3addbc00da01846b232fb3bc453538ea5468da43033f21bb345cb1e9073f5094
tasn1=4.21.0 tasn1_sha256=1d8a444a223cc5464240777346e125de51d8e6abf0b8bac742ac84609167dc87
gnutls=3.8.14 gnutls_sha256=7e2d258071f5db9620aa7ff34259331d004f7beafa3eb18560cfaf60acfbf02a
work="${LUNARIS_BUILD:-$HOME/lunaris-build}"
glibc="$work/out/glibc"
headers="${KERNEL_HEADERS:-$work/kernel-headers}"
build="$work/build-gnutls"
out="$work/out/gnutls"

[[ -f "$glibc/usr/lib64/libc.so" ]] || { echo "build glibc first" >&2; exit 1; }
mkdir -p "$work/dl/sig" "$work/src"

# GMP, Nettle and libtasn1 are signed by keys in the GNU keyring, GnuTLS by its own release keyring.
gnu_keys="$work/dl/gnu-keyring.gpg"
gnutls_keys="$work/dl/gnutls-release-keyring.gpg"
[[ -f "$gnu_keys" ]] || curl -fsSL -o "$gnu_keys" https://ftp.gnu.org/gnu/gnu-keyring.gpg
[[ -f "$gnutls_keys" ]] || curl -fsSL https://www.gnutls.org/gnutls-release-keyring.gpg | gpg --dearmor > "$gnutls_keys"

fetch() {
    local url="$1" sha256="$2" keys="$3" file
    file="$work/dl/$(basename "$url")"
    [[ -f "$file" ]] || curl -fsSL -o "$file" "$url"
    [[ -f "$work/dl/sig/${file##*/}.sig" ]] || curl -fsSL -o "$work/dl/sig/${file##*/}.sig" "$url.sig"
    gpgv --keyring "$keys" "$work/dl/sig/${file##*/}.sig" "$file"
    echo "$sha256  $file" | sha256sum -c -
    rm -rf "$work/src/$(basename "$file" | sed 's/\.tar\..*//')"
    tar -C "$work/src" -xf "$file"
}
fetch "https://gmplib.org/download/gmp/gmp-$gmp.tar.xz" "$gmp_sha256" "$gnu_keys"
fetch "https://ftp.gnu.org/gnu/nettle/nettle-$nettle.tar.gz" "$nettle_sha256" "$gnu_keys"
fetch "https://ftp.gnu.org/gnu/libtasn1/libtasn1-$tasn1.tar.gz" "$tasn1_sha256" "$gnu_keys"
fetch "https://www.gnupg.org/ftp/gcrypt/gnutls/v${gnutls%.*}/gnutls-$gnutls.tar.xz" "$gnutls_sha256" "$gnutls_keys"

rm -rf "$build" "$out"
export CC="aarch64-linux-gnu-gcc --sysroot=$glibc -isystem $headers -B$glibc/usr/lib64 -L$glibc/usr/lib64"
# Source paths in messages stay relative, without the build machine's home folder.
export CFLAGS="-O2 -ffile-prefix-map=$work/src/="
export CPPFLAGS="-I$out/usr/include" LDFLAGS="-L$out/usr/lib -Wl,-rpath-link=$out/usr/lib"
export PKG_CONFIG=pkgconf PKG_CONFIG_PATH= PKG_CONFIG_LIBDIR="$out/usr/lib/pkgconfig" PKG_CONFIG_SYSROOT_DIR="$out"
common=(--host=aarch64-linux-gnu --prefix=/usr --libdir=/usr/lib --disable-static)

make_one() {
    local name="$1"; shift
    mkdir -p "$build/$name"
    (cd "$build/$name" && "$work/src/$name/configure" "${common[@]}" "$@" && make -j"$(nproc)" && make install DESTDIR="$out")
    # libtool's .la files point at /usr/lib, which would send the next build to the build machine's.
    rm -f "$out"/usr/lib/*.la
}
make_one "gmp-$gmp" CC_FOR_BUILD=gcc
make_one "nettle-$nettle" --disable-documentation --disable-openssl
make_one "libtasn1-$tasn1" --disable-doc
make_one "gnutls-$gnutls" --disable-doc --disable-tools --disable-tests --disable-cxx --disable-nls --disable-libdane \
    --disable-rpath --with-included-unistring --without-p11-kit --without-idn --without-zlib --without-brotli \
    --without-zstd --without-tpm --without-tpm2

aarch64-linux-gnu-strip --strip-unneeded "$out"/usr/lib/lib*.so.*.*
