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
// button is a Linux evdev button code (BTN_LEFT, BTN_RIGHT); it is taken from LUNARIS_POINTER_DOWN.
void lunaris_compositor_pointer(int action, float x, float y, uint32_t button);
// Wheel motion in notches, positive right and down.
void lunaris_compositor_scroll(float dx, float dy);
// Shows only the windows of programs running in this Wine prefix (NULL or empty: every window).
void lunaris_compositor_show_prefix(const char *prefix);
// A program is launching in this prefix (NULL cancels): its main window opens maximised if asked,
// and the callback below reports when a first window is ready to be seen.
void lunaris_compositor_expect_window(const char *prefix, bool maximize);
// Called on the compositor thread with the prefix given to lunaris_compositor_expect_window.
typedef void (*lunaris_window_ready_callback)(const char *prefix);
void lunaris_compositor_set_window_ready_callback(lunaris_window_ready_callback callback);
// code is a Linux evdev key code (KEY_*).
void lunaris_compositor_key(uint32_t code, bool pressed);

// Called on the compositor thread when the focused window starts or stops taking text, or its caret
// moves. The caret is in output coordinates; width and height are 0 while it is unknown.
typedef void (*lunaris_text_input_callback)(bool enabled, int32_t x, int32_t y, int32_t width, int32_t height);
void lunaris_compositor_set_text_input_callback(lunaris_text_input_callback callback);
// UTF-8 text for the focused window, applied together: finished text (may be NULL), then the IME's
// new composition (NULL or empty clears it).
void lunaris_compositor_text(const char *commit, const char *preedit);
