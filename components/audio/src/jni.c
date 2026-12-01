// SPDX-License-Identifier: GPL-3.0-or-later
#include <jni.h>

#include "output.h"

JNIEXPORT jboolean JNICALL
Java_studio_arite_lunaris_audio_AudioOutput_nativeStart(JNIEnv *env, jclass cls, jstring socket)
{
    const char *path = (*env)->GetStringUTFChars(env, socket, NULL);
    if (!path) return JNI_FALSE;
    bool ok = lunaris_audio_start(path);
    (*env)->ReleaseStringUTFChars(env, socket, path);
    return ok ? JNI_TRUE : JNI_FALSE;
}
