// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <android/native_window.h>
#include <stdbool.h>
#include <stdint.h>

enum {
    LUNARIS_POINTER_DOWN,
    LUNARIS_POINTER_MOVE,
    LUNARIS_POINTER_UP,
};

bool lunaris_compositor_start(const char *socket_path, int32_t width, int32_t height, int32_t dpi);
// Takes ownership of a reference to window (may be NULL); returns once the old one is no longer used.
void lunaris_compositor_set_window(ANativeWindow *window);
void lunaris_compositor_pointer(int action, float x, float y);
// code is a Linux evdev key code (KEY_*).
void lunaris_compositor_key(uint32_t code, bool pressed);
