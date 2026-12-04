// SPDX-License-Identifier: GPL-3.0-or-later
#include <jni.h>
#include <stdio.h>
#include <string.h>

#include "sevenzip.h"

struct listener {
    JNIEnv *env;
    jobject object;
    jmethodID report;
};

static void report(void *context, unsigned long long done, unsigned long long total)
{
    struct listener *l = context;
    (*l->env)->CallVoidMethod(l->env, l->object, l->report, (jlong)done, (jlong)total);
    if ((*l->env)->ExceptionCheck(l->env)) (*l->env)->ExceptionClear(l->env);
}

JNIEXPORT jint JNICALL
Java_studio_arite_lunaris_runtime_Archives_nativeExtract7z(JNIEnv *env, jclass cls, jstring archive, jlong offset, jstring out,
                                                           jobject progress)
{
    struct listener l = { env, progress, NULL };
    if (progress) {
        jclass type = (*env)->GetObjectClass(env, progress);
        l.report = (*env)->GetMethodID(env, type, "report", "(JJ)V");
        if (!l.report) return -1;
    }
    const char *from = (*env)->GetStringUTFChars(env, archive, NULL);
    const char *to = from ? (*env)->GetStringUTFChars(env, out, NULL) : NULL;
    int files = 0, res = -1;
    if (from && to) res = lunaris_extract_7z(from, offset, to, &files, l.report ? report : NULL, &l);
    if (to) (*env)->ReleaseStringUTFChars(env, out, to);
    if (from) (*env)->ReleaseStringUTFChars(env, archive, from);
    if (!from || !to) return -1;
    if (res != 0) {
        char message[96];
        if (res < 0) snprintf(message, sizeof(message), "7z: %s", strerror(-res));
        else snprintf(message, sizeof(message), "7z: decoder error %d", res);
        jclass io = (*env)->FindClass(env, "java/io/IOException");
        if (io) (*env)->ThrowNew(env, io, message);
        return -1;
    }
    return files;
}
