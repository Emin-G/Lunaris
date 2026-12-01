// SPDX-License-Identifier: GPL-3.0-or-later
// GPU composition with EGL and GLES 3: client buffers become textures, drawn into the window.
#pragma once

#include <android/native_window.h>
#include <stdbool.h>
#include <stdint.h>

struct texture {
    uint32_t id;
    int32_t width, height;
    bool opaque;
};

// All calls are on one thread, which owns the EGL context.
bool renderer_init(void);
// Draws into window from now on (NULL stops); the previous window is no longer used on return.
void renderer_set_window(ANativeWindow *window);
// Copies 32-bit BGRA pixels (wl_shm ARGB8888/XRGB8888) into the texture, reallocating it as needed.
void renderer_upload(struct texture *t, const void *pixels, int32_t width, int32_t height, int32_t stride,
                     bool opaque);
void renderer_release(struct texture *t);

// Starts a frame; false while there is no window. The size is the window's, in pixels.
bool renderer_begin(int32_t *width, int32_t *height);
// Draws the part of t at (sx, sy, sw, sh) in texels into (x, y, w, h) in window pixels.
void renderer_draw(const struct texture *t, float sx, float sy, float sw, float sh, float x, float y, float w,
                   float h);
void renderer_end(void);
