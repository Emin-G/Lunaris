// SPDX-License-Identifier: GPL-3.0-or-later
#include "renderer.h"

#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <GLES2/gl2ext.h> // after gl3.h, whose types it uses
#include <android/log.h>
#include <string.h>

#define TAG "LunarisRenderer"
#define LOG(prio, ...) __android_log_print(ANDROID_LOG_##prio, TAG, __VA_ARGS__)

static const char vertex_shader[] =
    "#version 300 es\n"
    "uniform vec4 dst;\n" // x, y, w, h in window pixels
    "uniform vec4 src;\n" // u0, v0, u1, v1
    "uniform vec2 viewport;\n"
    "out vec2 uv;\n"
    "void main() {\n"
    "    vec2 corner = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));\n"
    "    vec2 p = dst.xy + corner * dst.zw;\n"
    "    uv = mix(src.xy, src.zw, corner);\n"
    "    gl_Position = vec4(p.x / viewport.x * 2.0 - 1.0, 1.0 - p.y / viewport.y * 2.0, 0.0, 1.0);\n"
    "}\n";

static const char fragment_shader[] =
    "#version 300 es\n"
    "precision mediump float;\n"
    "uniform sampler2D tex;\n"
    "uniform bool opaque;\n"
    "uniform bool swizzle;\n"
    "in vec2 uv;\n"
    "out vec4 color;\n"
    "void main() {\n"
    "    vec4 c = texture(tex, uv);\n"
    "    if (swizzle) c = c.bgra;\n"
    "    if (opaque) c.a = 1.0;\n"
    "    color = c;\n"
    "}\n";

static struct {
    EGLDisplay display;
    EGLConfig config;
    EGLContext context;
    EGLSurface pbuffer, surface;
    ANativeWindow *window;
    int32_t width, height;
    // Without BGRA textures, BGRA bytes go in as RGBA and the shader swaps them back.
    bool bgra;
    GLuint program;
    GLint dst, src, viewport, opaque, swizzle;
} r = { .display = EGL_NO_DISPLAY, .context = EGL_NO_CONTEXT, .pbuffer = EGL_NO_SURFACE,
        .surface = EGL_NO_SURFACE };

static GLuint compile(GLenum type, const char *source)
{
    GLuint shader = glCreateShader(type);
    glShaderSource(shader, 1, &source, NULL);
    glCompileShader(shader);
    GLint ok;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char log[512];
        glGetShaderInfoLog(shader, sizeof log, NULL, log);
        LOG(ERROR, "shader: %s", log);
    }
    return shader;
}

bool renderer_init(void)
{
    r.display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (!eglInitialize(r.display, NULL, NULL)) {
        LOG(ERROR, "eglInitialize failed: %#x", eglGetError());
        return false;
    }
    static const EGLint config_attribs[] = {
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
        EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE,
    };
    EGLint count = 0;
    if (!eglChooseConfig(r.display, config_attribs, &r.config, 1, &count) || !count) {
        LOG(ERROR, "no EGL config");
        return false;
    }
    static const EGLint context_attribs[] = { EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE };
    r.context = eglCreateContext(r.display, r.config, EGL_NO_CONTEXT, context_attribs);
    static const EGLint pbuffer_attribs[] = { EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE };
    r.pbuffer = eglCreatePbufferSurface(r.display, r.config, pbuffer_attribs);
    if (r.context == EGL_NO_CONTEXT || !eglMakeCurrent(r.display, r.pbuffer, r.pbuffer, r.context)) {
        LOG(ERROR, "cannot make an EGL context current: %#x", eglGetError());
        return false;
    }

    const char *extensions = (const char *)glGetString(GL_EXTENSIONS);
    r.bgra = extensions && strstr(extensions, "GL_EXT_texture_format_BGRA8888");
    r.program = glCreateProgram();
    glAttachShader(r.program, compile(GL_VERTEX_SHADER, vertex_shader));
    glAttachShader(r.program, compile(GL_FRAGMENT_SHADER, fragment_shader));
    glLinkProgram(r.program);
    glUseProgram(r.program);
    r.dst = glGetUniformLocation(r.program, "dst");
    r.src = glGetUniformLocation(r.program, "src");
    r.viewport = glGetUniformLocation(r.program, "viewport");
    r.opaque = glGetUniformLocation(r.program, "opaque");
    r.swizzle = glGetUniformLocation(r.program, "swizzle");
    glUniform1i(glGetUniformLocation(r.program, "tex"), 0);
    glUniform1i(r.swizzle, !r.bgra);
    // Wayland buffers carry premultiplied alpha.
    glEnable(GL_BLEND);
    glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
    LOG(INFO, "%s, BGRA textures %s", glGetString(GL_RENDERER), r.bgra ? "yes" : "no");
    return true;
}

void renderer_set_window(ANativeWindow *window)
{
    if (r.surface != EGL_NO_SURFACE) {
        eglMakeCurrent(r.display, r.pbuffer, r.pbuffer, r.context);
        eglDestroySurface(r.display, r.surface);
        r.surface = EGL_NO_SURFACE;
    }
    if (r.window) ANativeWindow_release(r.window);
    r.window = window;
    if (!window) return;
    r.surface = eglCreateWindowSurface(r.display, r.config, window, NULL);
    if (r.surface == EGL_NO_SURFACE || !eglMakeCurrent(r.display, r.surface, r.surface, r.context)) {
        LOG(ERROR, "cannot draw into the window: %#x", eglGetError());
        r.surface = EGL_NO_SURFACE;
        eglMakeCurrent(r.display, r.pbuffer, r.pbuffer, r.context);
        return;
    }
    eglSwapInterval(r.display, 1);
}

void renderer_upload(struct texture *t, const void *pixels, int32_t width, int32_t height, int32_t stride,
                     bool opaque)
{
    GLenum format = r.bgra ? GL_BGRA_EXT : GL_RGBA;
    if (!t->id) glGenTextures(1, &t->id);
    glBindTexture(GL_TEXTURE_2D, t->id);
    glPixelStorei(GL_UNPACK_ROW_LENGTH, stride / 4);
    if (t->width != width || t->height != height) {
        glTexImage2D(GL_TEXTURE_2D, 0, format, width, height, 0, format, GL_UNSIGNED_BYTE, pixels);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        t->width = width;
        t->height = height;
    } else {
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height, format, GL_UNSIGNED_BYTE, pixels);
    }
    glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
    t->opaque = opaque;
}

void renderer_release(struct texture *t)
{
    if (t->id) glDeleteTextures(1, &t->id);
    *t = (struct texture){ 0 };
}

bool renderer_begin(int32_t *width, int32_t *height)
{
    if (r.surface == EGL_NO_SURFACE) return false;
    eglQuerySurface(r.display, r.surface, EGL_WIDTH, &r.width);
    eglQuerySurface(r.display, r.surface, EGL_HEIGHT, &r.height);
    *width = r.width;
    *height = r.height;
    glViewport(0, 0, r.width, r.height);
    glUniform2f(r.viewport, (float)r.width, (float)r.height);
    glClearColor(0x16 / 255.0f, 0x14 / 255.0f, 0x1a / 255.0f, 1.0f);
    glClear(GL_COLOR_BUFFER_BIT);
    return true;
}

void renderer_draw(const struct texture *t, float sx, float sy, float sw, float sh, float x, float y, float w,
                   float h)
{
    if (!t->id || w <= 0 || h <= 0) return;
    glBindTexture(GL_TEXTURE_2D, t->id);
    // Exact pixels when unscaled, smooth when Wine scales a window up.
    GLint filter = sw == w && sh == h ? GL_NEAREST : GL_LINEAR;
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
    glUniform4f(r.dst, x, y, w, h);
    glUniform4f(r.src, sx / t->width, sy / t->height, (sx + sw) / t->width, (sy + sh) / t->height);
    glUniform1i(r.opaque, t->opaque);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
}

void renderer_end(void)
{
    if (!eglSwapBuffers(r.display, r.surface)) LOG(WARN, "eglSwapBuffers failed: %#x", eglGetError());
}
