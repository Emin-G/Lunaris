cmake_minimum_required(VERSION 4.1)
project(lunaris_compositor C ASM)

set(third_party ${CMAKE_CURRENT_LIST_DIR}/../../third_party)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(CMAKE_C_VISIBILITY_PRESET hidden)

add_library(ffi STATIC
    ${third_party}/libffi/src/closures.c
    ${third_party}/libffi/src/prep_cif.c
    ${third_party}/libffi/src/types.c
    ${third_party}/libffi/src/aarch64/ffi.c
    ${third_party}/libffi/src/aarch64/sysv.S)
target_include_directories(ffi PUBLIC ${third_party}/libffi/include)

set(wl ${third_party}/wayland/src)
add_library(wayland-server STATIC
    ${wl}/connection.c
    ${wl}/event-loop.c
    ${wl}/wayland-os.c
    ${wl}/wayland-protocol.c
    ${wl}/wayland-server.c
    ${wl}/wayland-shm.c
    ${wl}/wayland-util.c)
target_include_directories(wayland-server PUBLIC ${wl} PRIVATE ${third_party}/wayland)
target_link_libraries(wayland-server PUBLIC ffi)

add_library(lunaris_compositor SHARED
    src/compositor.c
    src/jni.c
    src/renderer.c
    ${third_party}/wayland-protocols/lunaris-foreign-v1-protocol.c
    ${third_party}/wayland-protocols/text-input-unstable-v3-protocol.c
    ${third_party}/wayland-protocols/viewporter-protocol.c
    ${third_party}/wayland-protocols/xdg-shell-protocol.c)
target_include_directories(lunaris_compositor PRIVATE ${third_party}/wayland-protocols)
set_target_properties(lunaris_compositor PROPERTIES C_STANDARD 23 C_STANDARD_REQUIRED ON)
target_compile_options(lunaris_compositor PRIVATE -Wall -Wextra -Wno-unused-parameter)
target_link_libraries(lunaris_compositor PRIVATE wayland-server android log EGL GLESv3)
target_link_options(lunaris_compositor PRIVATE -Wl,--exclude-libs,ALL -Wl,--no-undefined)
