#!/usr/bin/env bash
# Cross-builds the graphics stack for Lunaris' glibc: the Khronos loader (libvulkan.so.1), Mesa's
# Turnip driver for Adreno, talking to Android's KGSL kernel driver directly, and Mesa's EGL with
# Zink for OpenGL on top of Turnip. Run on Linux (WSL is fine). Needs: gcc-aarch64-linux-gnu
# g++-aarch64-linux-gnu cmake ninja-build meson (>= 1.5) gpg python3-mako python3-yaml, and the
# output of ../glibc/build.sh and ../wayland/build.sh.
set -euo pipefail

zlib_version=1.4
zlib_sha256=4f11c512053d7bab8d9e9b89bde3575add3e4c50a383b42ef6cb837035fc5a7c
protocols_version=1.50
protocols_sha256=4460c20cfcf68b994a5ee206ed15fc19ad312f16c96075186e83b0e3f4aa48a5
mesa_version=26.3.1
mesa_sha256=4e4e438eac7b840a9383988cbb7c08dad8041da544b9319fc26d319fa7348961
vulkan_version=1.4.369
vulkan_headers_commit=d277a0a3cda9c682708c93279f0c72cd6b0ae3f3
vulkan_loader_commit=bdeb6dc40fe4330a7dda0aa630a5b80c65c5f8f3

work="${LUNARIS_BUILD:-$HOME/lunaris-build}"
glibc="$work/out/glibc"
headers="${KERNEL_HEADERS:-$work/kernel-headers}"
wayland="$work/out/wayland"
host="$work/out/wayland-host"
build="$work/build-gpu"
sysroot="$build/sysroot"
out="$work/out/gpu"
meson="${MESON:-meson}"

[[ -f "$glibc/usr/lib64/libc.so" ]] || { echo "build glibc first" >&2; exit 1; }
[[ -f "$wayland/usr/lib/libwayland-client.so" ]] || { echo "build wayland first" >&2; exit 1; }
mkdir -p "$work/dl/sig" "$work/src"

# Downloads a signed release tarball, checks signer and checksum, and unpacks it.
fetch() {
    local url=$1 sig=$2 signer=$3 sha256=$4 keyring="$work/dl/$5.gpg"
    local file="$work/dl/${url##*/}" sigfile="$work/dl/sig/${sig##*/}"
    [[ -f "$file" ]] || curl -fsSL -o "$file" "$url"
    [[ -f "$sigfile" ]] || curl -fsSL -o "$sigfile" "$sig"
    [[ -f "$keyring" ]] || gpg -q --no-default-keyring --keyring "$keyring" \
        --keyserver hkps://keyserver.ubuntu.com --recv-keys "$signer"
    gpgv --keyring "$keyring" "$sigfile" "$file"
    echo "$sha256  $file" | sha256sum -c -
    tar -C "$work/src" -xf "$file"
}

# Clones a Khronos repository at a tag and checks it is the expected commit (their tags are unsigned).
clone() {
    local repo=$1 commit=$2 dir="$work/dl/$1-$vulkan_version"
    [[ -d "$dir" ]] || git -c advice.detachedHead=false clone -q --depth 1 --branch "v$vulkan_version" \
        "https://github.com/KhronosGroup/$repo.git" "$dir"
    [[ "$(git -C "$dir" rev-parse HEAD)" == "$commit" ]] || { echo "$repo commit mismatch" >&2; exit 1; }
}

rm -rf "$build" "$out" "$work/src/zlib-$zlib_version" "$work/src/wayland-protocols-$protocols_version" \
    "$work/src/mesa-$mesa_version"
fetch "https://zlib.net/zlib-$zlib_version.tar.xz" "https://zlib.net/zlib-$zlib_version.tar.xz.asc" \
    5ED46A6721D365587791E2AA783FCD8E58BCAFBA "$zlib_sha256" zlib-signer
fetch "https://gitlab.freedesktop.org/wayland/wayland-protocols/-/releases/$protocols_version/downloads/wayland-protocols-$protocols_version.tar.xz" \
    "https://gitlab.freedesktop.org/wayland/wayland-protocols/-/releases/$protocols_version/downloads/wayland-protocols-$protocols_version.tar.xz.sig" \
    A66D805F7C9329B4C5D82767CCC4F07FAC641EFF "$protocols_sha256" wayland-protocols-signer
fetch "https://archive.mesa3d.org/mesa-$mesa_version.tar.xz" "https://archive.mesa3d.org/mesa-$mesa_version.tar.xz.sig" \
    71C4B75620BC75708B4BDB254C95FAAB3EB073EC "$mesa_sha256" mesa-signer
for p in "$(dirname "$0")"/patches/*.patch; do
    patch -d "$work/src/mesa-$mesa_version" -p1 --forward < "$p"
done
clone Vulkan-Headers "$vulkan_headers_commit"
clone Vulkan-Loader "$vulkan_loader_commit"

# Everything builds against the Wayland client libraries plus what was installed before it.
mkdir -p "$sysroot"
cp -a "$wayland/." "$sysroot/"

flags="--sysroot=$glibc -isystem $headers"
link="-B$glibc/usr/lib64 -L$glibc/usr/lib64 -L$sysroot/usr/lib -Wl,-rpath-link=$sysroot/usr/lib"
# The runtime library directory has no libstdc++, so C++ code links its runtime in.
cxx_link="-static-libstdc++ -static-libgcc"
install_both() { DESTDIR="$sysroot" "$@"; DESTDIR="$out" "$@"; }

mkdir -p "$build/zlib"
(cd "$build/zlib" && CHOST=aarch64-linux-gnu CC=aarch64-linux-gnu-gcc CFLAGS="$flags -O2" LDFLAGS="$link" \
    "$work/src/zlib-$zlib_version/configure" --prefix=/usr --libdir=/usr/lib --shared && make -j"$(nproc)")
install_both make -C "$build/zlib" install

cat > "$build/cross.ini" <<EOF
[binaries]
c = 'aarch64-linux-gnu-gcc'
cpp = 'aarch64-linux-gnu-g++'
ar = 'aarch64-linux-gnu-ar'
strip = 'aarch64-linux-gnu-strip'
pkg-config = 'pkgconf'

[properties]
sys_root = '$sysroot'
pkg_config_libdir = '$sysroot/usr/lib/pkgconfig:$sysroot/usr/share/pkgconfig'

[built-in options]
c_args = ['--sysroot=$glibc', '-isystem', '$headers']
cpp_args = ['--sysroot=$glibc', '-isystem', '$headers']
c_link_args = ['--sysroot=$glibc', '-B$glibc/usr/lib64', '-L$glibc/usr/lib64', '-L$sysroot/usr/lib', '-Wl,-rpath-link=$sysroot/usr/lib']
cpp_link_args = ['--sysroot=$glibc', '-B$glibc/usr/lib64', '-L$glibc/usr/lib64', '-L$sysroot/usr/lib', '-Wl,-rpath-link=$sysroot/usr/lib', '-static-libstdc++', '-static-libgcc']

[host_machine]
system = 'linux'
cpu_family = 'aarch64'
cpu = 'aarch64'
endian = 'little'
EOF

"$meson" setup --wrap-mode=nodownload "$build/wayland-protocols" "$work/src/wayland-protocols-$protocols_version" \
    --cross-file "$build/cross.ini" --prefix=/usr -Dtests=false
install_both "$meson" install -C "$build/wayland-protocols"

cmake -S "$work/dl/Vulkan-Headers-$vulkan_version" -B "$build/vulkan-headers" -G Ninja -DCMAKE_INSTALL_PREFIX=/usr \
    -DCMAKE_C_COMPILER=aarch64-linux-gnu-gcc -DCMAKE_CXX_COMPILER=aarch64-linux-gnu-g++
install_both cmake --install "$build/vulkan-headers"

cmake -S "$work/dl/Vulkan-Loader-$vulkan_version" -B "$build/vulkan-loader" -G Ninja -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_SYSTEM_NAME=Linux -DCMAKE_SYSTEM_PROCESSOR=aarch64 \
    -DCMAKE_C_COMPILER=aarch64-linux-gnu-gcc -DCMAKE_CXX_COMPILER=aarch64-linux-gnu-g++ \
    -DCMAKE_C_FLAGS="$flags" -DCMAKE_CXX_FLAGS="$flags" -DCMAKE_SHARED_LINKER_FLAGS="$link $cxx_link" \
    -DCMAKE_FIND_ROOT_PATH="$sysroot" -DCMAKE_FIND_ROOT_PATH_MODE_INCLUDE=ONLY -DCMAKE_FIND_ROOT_PATH_MODE_LIBRARY=ONLY \
    -DCMAKE_FIND_ROOT_PATH_MODE_PACKAGE=ONLY -DCMAKE_FIND_ROOT_PATH_MODE_PROGRAM=NEVER \
    -DPKG_CONFIG_EXECUTABLE="$(command -v pkgconf)" \
    -DVulkanHeaders_DIR="$sysroot/usr/share/cmake/VulkanHeaders" \
    -DCMAKE_INSTALL_PREFIX=/usr -DCMAKE_INSTALL_LIBDIR=lib -DCMAKE_INSTALL_SYSCONFDIR=/etc \
    -DBUILD_WSI_XCB_SUPPORT=OFF -DBUILD_WSI_XLIB_SUPPORT=OFF -DBUILD_WSI_WAYLAND_SUPPORT=ON \
    -DBUILD_WSI_DIRECTFB_SUPPORT=OFF -DBUILD_TESTS=OFF
PKG_CONFIG_SYSROOT_DIR="$sysroot" PKG_CONFIG_LIBDIR="$sysroot/usr/lib/pkgconfig:$sysroot/usr/share/pkgconfig" \
    cmake --build "$build/vulkan-loader"
install_both cmake --install "$build/vulkan-loader"

# Turnip on KGSL, and OpenGL through EGL on Zink over it: no X11, no LLVM, and no libdrm.
"$meson" setup --wrap-mode=nodownload "$build/mesa" "$work/src/mesa-$mesa_version" --cross-file "$build/cross.ini" \
    --prefix=/usr --libdir=lib --buildtype=release -Db_ndebug=true \
    -Dbuild.pkg_config_path="$host/lib/pkgconfig:$host/share/pkgconfig" \
    -Dplatforms=wayland -Dgallium-drivers=zink -Dvulkan-drivers=freedreno -Dfreedreno-kmds=kgsl \
    -Dopengl=true -Dgles1=disabled -Dgles2=enabled -Degl=enabled -Dglx=disabled -Dgbm=disabled -Dglvnd=disabled \
    -Dllvm=disabled -Dxmlconfig=disabled -Dexpat=disabled -Dzstd=disabled -Dvalgrind=disabled \
    -Dlibunwind=disabled -Dlmsensors=disabled -Dvulkan-layers= -Dvideo-codecs=
"$meson" compile -C "$build/mesa"
install_both "$meson" install -C "$build/mesa"

find "$out" -name '*.la' -delete
