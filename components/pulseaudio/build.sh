#!/usr/bin/env bash
# Cross-builds PulseAudio (daemon and libpulse) for Lunaris' glibc, with module-lunaris-sink, which
# plays through the app's Android audio output. Wine's winepulse talks to this daemon.
# Run on Linux (WSL is fine).
# Needs: gcc-aarch64-linux-gnu make meson ninja-build m4 pkgconf gpg, and ../glibc/build.sh output.
set -euo pipefail

pulse_version=17.0
pulse_sha256=053794d6671a3e397d849e478a80b82a63cb9d8ca296bd35b73317bb5ceb87b5
sndfile_version=1.2.2
sndfile_sha256=3799ca9924d3125038880367bf1468e53a1b7e3686a934f098b7e1d286cdb80e
# David Seifert <soap@gentoo.org>
sndfile_signer=31D95CAB6D80D262244A1750A47620E801E47E95
libtool_version=2.6.2
libtool_sha256=2ef1067c16c97db930fd740cc9bc3d3ba9a583804ae5ac42cc3e8719e49e191e

here="$(cd "$(dirname "$0")" && pwd)"
work="${LUNARIS_BUILD:-$HOME/lunaris-build}"
glibc="$work/out/glibc"
headers="${KERNEL_HEADERS:-$work/kernel-headers}"
build="$work/build-pulseaudio"
out="$work/out/pulseaudio"
meson="${MESON:-meson}"

[[ -f "$glibc/usr/lib64/libc.so" ]] || { echo "build glibc first" >&2; exit 1; }
mkdir -p "$work/dl/sig" "$work/src"

fetch() { [[ -f "$2" ]] || curl -fsSL -o "$2" "$1"; }

pulse="$work/dl/pulseaudio-$pulse_version.tar.xz"
fetch "https://www.freedesktop.org/software/pulseaudio/releases/pulseaudio-$pulse_version.tar.xz" "$pulse"
echo "$pulse_sha256  $pulse" | sha256sum -c -

sndfile="$work/dl/libsndfile-$sndfile_version.tar.xz"
sndfile_url="https://github.com/libsndfile/libsndfile/releases/download/$sndfile_version/libsndfile-$sndfile_version.tar.xz"
fetch "$sndfile_url" "$sndfile"
fetch "$sndfile_url.asc" "$work/dl/sig/libsndfile-$sndfile_version.tar.xz.asc"
[[ -f "$work/dl/sndfile-signer.gpg" ]] || gpg -q --no-default-keyring --keyring "$work/dl/sndfile-signer.gpg" \
    --keyserver hkps://keys.openpgp.org --recv-keys "$sndfile_signer"
gpgv --keyring "$work/dl/sndfile-signer.gpg" "$work/dl/sig/libsndfile-$sndfile_version.tar.xz.asc" "$sndfile"
echo "$sndfile_sha256  $sndfile" | sha256sum -c -

libtool="$work/dl/libtool-$libtool_version.tar.xz"
fetch "https://ftp.gnu.org/gnu/libtool/libtool-$libtool_version.tar.xz" "$libtool"
fetch "https://ftp.gnu.org/gnu/libtool/libtool-$libtool_version.tar.xz.sig" "$work/dl/sig/libtool-$libtool_version.tar.xz.sig"
gpgv --keyring "$work/dl/gnu-keyring.gpg" "$work/dl/sig/libtool-$libtool_version.tar.xz.sig" "$libtool"
echo "$libtool_sha256  $libtool" | sha256sum -c -

rm -rf "$build" "$out"
for t in "$pulse" "$sndfile" "$libtool"; do
    name="$(basename "$t" .tar.xz)"
    rm -rf "$work/src/$name"
    tar -C "$work/src" -xf "$t"
done
mkdir -p "$build"

cc="aarch64-linux-gnu-gcc --sysroot=$glibc -isystem $headers -B$glibc/usr/lib64 -L$glibc/usr/lib64"
autotools=(--host=aarch64-linux-gnu --prefix=/usr --libdir=/usr/lib --disable-static)

# libltdl only: PulseAudio loads its modules with it.
mkdir -p "$build/ltdl"
(cd "$build/ltdl" && "$work/src/libtool-$libtool_version/libltdl/configure" "${autotools[@]}" --enable-ltdl-install CC="$cc" \
    && make -j"$(nproc)" && make install DESTDIR="$out")

# libsndfile without codecs: PulseAudio only uses it for raw sample files.
mkdir -p "$build/sndfile"
(cd "$build/sndfile" && "$work/src/libsndfile-$sndfile_version/configure" "${autotools[@]}" \
    --disable-external-libs --disable-mpeg --disable-sqlite --disable-alsa --disable-octave --disable-full-suite CC="$cc" \
    && make -j"$(nproc)" && make install DESTDIR="$out")
sed -i "s|^prefix=.*|prefix=$out/usr|" "$out/usr/lib/pkgconfig/sndfile.pc"

src="$work/src/pulseaudio-$pulse_version"
for p in "$here"/patches/*.patch; do patch -d "$src" -p1 --forward < "$p"; done
cp "$here/module-lunaris-sink.c" "$src/src/modules/"
cp "$here/../audio/lunaris_audio.h" "$src/src/modules/"
sed -i "s|^  \[ 'module-null-sink', 'module-null-sink.c' \],|&\n  [ 'module-lunaris-sink', 'module-lunaris-sink.c' ],|" "$src/src/modules/meson.build"
grep -q module-lunaris-sink "$src/src/modules/meson.build"

cat > "$build/cross.ini" <<EOF
[binaries]
c = 'aarch64-linux-gnu-gcc'
cpp = 'aarch64-linux-gnu-g++'
ar = 'aarch64-linux-gnu-ar'
strip = 'aarch64-linux-gnu-strip'
pkg-config = 'pkgconf'

[built-in options]
c_args = ['--sysroot=$glibc', '-isystem', '$headers', '-I$out/usr/include']
c_link_args = ['--sysroot=$glibc', '-B$glibc/usr/lib64', '-L$glibc/usr/lib64', '-L$out/usr/lib', '-Wl,-rpath-link=$glibc/lib64:$out/usr/lib']
cpp_args = ['--sysroot=$glibc', '-isystem', '$headers']
cpp_link_args = ['--sysroot=$glibc', '-B$glibc/usr/lib64', '-L$glibc/usr/lib64']

[properties]
pkg_config_libdir = '$out/usr/lib/pkgconfig'

[host_machine]
system = 'linux'
cpu_family = 'aarch64'
cpu = 'aarch64'
endian = 'little'
EOF

disabled=(alsa asyncns avahi bluez5 consolekit dbus elogind fftw glib gsettings gstreamer gtk jack lirc
          openssl orc oss-output samplerate soxr speex systemd tcpwrap udev valgrind x11 webrtc-aec)
options=(--prefix=/usr --libdir=lib --buildtype=release -Ddaemon=true -Dclient=true -Ddoxygen=false
         -Dman=false -Dtests=false -Dipv6=false -Ddatabase=simple -Dbashcompletiondir=no -Dzshcompletiondir=no)
for d in "${disabled[@]}"; do options+=("-D$d=disabled"); done

"$meson" setup --wrap-mode=nodownload "$build/pulse" "$src" --cross-file "$build/cross.ini" "${options[@]}"
DESTDIR="$out" "$meson" install -C "$build/pulse"
