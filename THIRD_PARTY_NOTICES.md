# Third-party notices

Lunaris itself is licensed under GPL-3.0-or-later. The projects below keep their own licenses;
the full license texts live next to the code or ship with the built components.

## In this repository

| Project | Version | License | Path | Notes |
| --- | --- | --- | --- | --- |
| [Wayland](https://gitlab.freedesktop.org/wayland/wayland) | 1.26.0 | MIT | `third_party/wayland` | Server subset and generated core protocol code |
| [libffi](https://github.com/libffi/libffi) | 3.8.2 | MIT | `third_party/libffi` | aarch64 `ffi_call` subset |
| [wayland-protocols](https://gitlab.freedesktop.org/wayland/wayland-protocols) | as shipped in Wine 11.23 | MIT | `third_party/wayland-protocols` | Generated xdg-shell, viewporter and text-input-unstable-v3 code; notices are in each file |
| [xkeyboard-config](https://gitlab.freedesktop.org/xkeyboard-config/xkeyboard-config) | 2.41 | MIT / HPND | `third_party/xkeyboard-config` | US keymap compiled with libxkbcommon 1.13.2, and `rules/evdev.xml` |

| [LZMA SDK](https://www.7-zip.org/sdk.html) | 26.06 | Public domain | `third_party/lzma-sdk` | 7z decoder subset (`C/`), compiled into `liblunaris_archive.so` |

These are compiled into `liblunaris_compositor.so` or `liblunaris_archive.so`, or bundled with them,
so their notices must also appear in the app.

## Fetched from their makers

Not stored in this repository or shipped with the app. Lunaris downloads them from the maker's
own servers when a program needs them and checks them against known hashes.

| Software | Source |
| --- | --- |
| Microsoft DirectX End-User Runtime (June 2010): `d3dx9_43.dll`, `D3DCompiler_43.dll` | download.microsoft.com |
| Microsoft Edge WebView2 Runtime 109.0.1518.78 | Microsoft Update Catalog (catalog.s.download.windowsupdate.com) |

## Built from source by `components/`

Not stored in this repository. These are built by the scripts under `components/` and
distributed as Lunaris components, each with its license text.

| Project | Version | License | Script |
| --- | --- | --- | --- |
| [GNU C Library](https://www.gnu.org/software/libc/) | 2.44 (patched) | LGPL-2.1-or-later | `components/glibc` |
| [Wine](https://www.winehq.org/) | 11.23 (patched) | LGPL-2.1-or-later | `components/wine` |
| [FreeType](https://freetype.org/) | 2.15.0 | FTL (chosen over GPL-2.0) | `components/freetype` |
| [FEX](https://github.com/FEX-Emu/FEX) (ARM64EC emulator DLL and unixlib) | 2611.1 | MIT, with bundled fmt, range-v3, rpmalloc, unordered_dense, xxHash, cpp-optparse | `components/fex` |
| [DXVK](https://github.com/doitsujin/dxvk) (ARM64X) | 3.2 | zlib/libpng, with dxbc-spirv and libdisplay-info (MIT), SPIRV-Headers (MIT), Vulkan-Headers (Apache-2.0 OR MIT) and MinGW-w64 DirectX headers | `components/dxvk` |
| [Mesa](https://mesa3d.org/) (Turnip Vulkan driver) | 26.3.1 | MIT, with code under other permissive licenses listed in its `docs/license.rst` | `components/gpu` |
| [Vulkan-Loader](https://github.com/KhronosGroup/Vulkan-Loader) | 1.4.369 | Apache-2.0 | `components/gpu` |
| [Vulkan-Headers](https://github.com/KhronosGroup/Vulkan-Headers) | 1.4.369 | Apache-2.0 OR MIT | `components/gpu` (build only) |
| [wayland-protocols](https://gitlab.freedesktop.org/wayland/wayland-protocols) | 1.50 | MIT | `components/gpu` (generated code in Mesa) |
| [zlib](https://zlib.net/) | 1.4 | zlib | `components/gpu` |
| libstdc++ (statically linked into the FEX unixlib and Turnip) | GCC 13 | GPL-3.0-or-later with the GCC Runtime Library Exception | `components/fex`, `components/gpu` |
| Wayland client libraries | 1.26.0 | MIT | `components/wayland` |
| libffi | 3.8.2 | MIT | `components/wayland` |
| [libxkbcommon](https://xkbcommon.org/) | 1.13.2 | MIT | `components/wayland` |
| [libxml2](https://gitlab.gnome.org/GNOME/libxml2) | 2.15.4 | MIT | `components/wayland` |
| libgcc_s (Ubuntu `libgcc-s1-arm64-cross`) | GCC runtime | GPL-3.0-or-later with the GCC Runtime Library Exception | runtime library directory |
| [llvm-mingw](https://github.com/mstorsjo/llvm-mingw) runtime (mingw-w64, compiler-rt) | as used to build Wine | mingw-w64 terms; Apache-2.0 WITH LLVM-exception | linked into Wine's PE modules |
