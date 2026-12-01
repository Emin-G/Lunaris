// SPDX-License-Identifier: GPL-3.0-or-later
#include <android/native_window_jni.h>
#include <jni.h>
#include <stdlib.h>

#include "compositor.h"

static JavaVM *vm;
static jclass compositor_class;
static jmethodID on_text_input, on_window_ready;

static void text_input_changed(bool enabled, int32_t x, int32_t y, int32_t width, int32_t height)
{
    JNIEnv *env;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK &&
        (*vm)->AttachCurrentThread(vm, &env, NULL) != JNI_OK)
        return;
    (*env)->CallStaticVoidMethod(env, compositor_class, on_text_input, (jboolean)enabled, x, y, width, height);
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
}

static void window_ready(const char *prefix)
{
    JNIEnv *env;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK &&
        (*vm)->AttachCurrentThread(vm, &env, NULL) != JNI_OK)
        return;
    jstring path = (*env)->NewStringUTF(env, prefix);
    (*env)->CallStaticVoidMethod(env, compositor_class, on_window_ready, path);
    (*env)->DeleteLocalRef(env, path);
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *jvm, void *reserved)
{
    JNIEnv *env;
    vm = jvm;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    jclass cls = (*env)->FindClass(env, "studio/arite/lunaris/display/Compositor");
    if (!cls) return JNI_ERR;
    compositor_class = (*env)->NewGlobalRef(env, cls);
    on_text_input = (*env)->GetStaticMethodID(env, cls, "onTextInput", "(ZIIII)V");
    if (!on_text_input) return JNI_ERR;
    lunaris_compositor_set_text_input_callback(text_input_changed);
    on_window_ready = (*env)->GetStaticMethodID(env, cls, "onWindowReady", "(Ljava/lang/String;)V");
    if (!on_window_ready) return JNI_ERR;
    lunaris_compositor_set_window_ready_callback(window_ready);
    return JNI_VERSION_1_6;
}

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
                                                           jfloat x, jfloat y, jint button)
{
    lunaris_compositor_pointer(action, x, y, (uint32_t)button);
}

JNIEXPORT void JNICALL
Java_studio_arite_lunaris_display_Compositor_nativeKey(JNIEnv *env, jclass cls, jint code, jboolean pressed)
{
    if (code > 0) lunaris_compositor_key((uint32_t)code, pressed);
}

// Text arrives as UTF-8 bytes: JNI's own string encoding is modified UTF-8.
static char *utf8(JNIEnv *env, jbyteArray bytes)
{
    jsize length = (*env)->GetArrayLength(env, bytes);
    char *text = malloc((size_t)length + 1);
    if (!text) return NULL;
    (*env)->GetByteArrayRegion(env, bytes, 0, length, (jbyte *)text);
    text[length] = 0;
    return text;
}

JNIEXPORT void JNICALL
Java_studio_arite_lunaris_display_Compositor_nativeText(JNIEnv *env, jclass cls, jbyteArray commit,
                                                        jbyteArray preedit)
{
    char *commit_text = utf8(env, commit), *preedit_text = utf8(env, preedit);
    lunaris_compositor_text(commit_text, preedit_text);
    free(commit_text);
    free(preedit_text);
}

JNIEXPORT void JNICALL
Java_studio_arite_lunaris_display_Compositor_nativeScroll(JNIEnv *env, jclass cls, jfloat dx, jfloat dy)
{
    lunaris_compositor_scroll(dx, dy);
}

JNIEXPORT void JNICALL
Java_studio_arite_lunaris_display_Compositor_nativeExpectWindow(JNIEnv *env, jclass cls, jbyteArray prefix,
                                                                jboolean maximize)
{
    char *path = prefix ? utf8(env, prefix) : NULL;
    lunaris_compositor_expect_window(path, maximize);
    free(path);
}

JNIEXPORT void JNICALL
Java_studio_arite_lunaris_display_Compositor_nativeShowPrefix(JNIEnv *env, jclass cls, jbyteArray prefix)
{
    char *path = prefix ? utf8(env, prefix) : NULL;
    lunaris_compositor_show_prefix(path);
    free(path);
}
