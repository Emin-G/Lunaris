// SPDX-License-Identifier: GPL-3.0-or-later
#include <android/native_window_jni.h>
#include <jni.h>

#include "compositor.h"

JNIEXPORT jboolean JNICALL
Java_studio_arite_lunaris_display_Compositor_nativeStart(JNIEnv *env, jclass cls, jstring socket,
                                                         jint width, jint height, jint dpi)
{
    const char *path = (*env)->GetStringUTFChars(env, socket, NULL);
    if (!path) return JNI_FALSE;
    bool ok = lunaris_compositor_start(path, width, height, dpi);
    (*env)->ReleaseStringUTFChars(env, socket, path);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_studio_arite_lunaris_display_Compositor_nativeSetSurface(JNIEnv *env, jclass cls, jobject surface)
{
    lunaris_compositor_set_window(surface ? ANativeWindow_fromSurface(env, surface) : NULL);
}

JNIEXPORT void JNICALL
Java_studio_arite_lunaris_display_Compositor_nativePointer(JNIEnv *env, jclass cls, jint action,
                                                           jfloat x, jfloat y)
{
    lunaris_compositor_pointer(action, x, y);
}

JNIEXPORT void JNICALL
Java_studio_arite_lunaris_display_Compositor_nativeKey(JNIEnv *env, jclass cls, jint code, jboolean pressed)
{
    if (code > 0) lunaris_compositor_key((uint32_t)code, pressed);
}
