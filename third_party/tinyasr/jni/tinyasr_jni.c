/*
 * Copyright (c) 2026 DrEsmaily (SyncMe Project).
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

#define _GNU_SOURCE
#include <android/log.h>
#include <errno.h>
#include <jni.h>
#include <sched.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "tinyasr.h"
#include "tinylid.h"

#define LOG_TAG "TinyAsrJni"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define MAX_MODEL_FILE_BYTES (64U * 1024U * 1024U)

typedef struct SyncMeAsrBundle {
    tinyasr_models *asr;
    TinylidModel *lid;
    uint32_t threads;
} SyncMeAsrBundle;

static int pin_to_big_cores(void) {
#if defined(__linux__) || defined(__ANDROID__)
    int cap[CPU_SETSIZE];
    int n = 0;
    int max = 0;
    int big = 0;
    for (; n < CPU_SETSIZE; n++) {
        char path[64];
        snprintf(path, sizeof(path), "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE *f = fopen(path, "r");
        if (f == NULL) break;
        if (fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0;
        fclose(f);
        if (cap[n] > max) max = cap[n];
    }
    cpu_set_t set;
    CPU_ZERO(&set);
    for (int i = 0; i < n; i++) {
        if (max > 0 && cap[i] * 10 >= max * 9) {
            CPU_SET(i, &set);
            big++;
        }
    }
    if (big > 0) {
        sched_setaffinity(0, sizeof(set), &set);
    }
    return big;
#else
    return 0;
#endif
}

static uint32_t recommended_threads(int big_cores) {
    if (big_cores <= 0) return 2;
    if (big_cores > 4) return 4;
    return (uint32_t)big_cores;
}

static void throw_runtime(JNIEnv *env, const char *msg) {
    jclass ex = (*env)->FindClass(env, "java/lang/RuntimeException");
    if (ex != NULL) {
        (*env)->ThrowNew(env, ex, msg != NULL && msg[0] != '\0' ? msg : "TinyASR native error");
    }
}

static uint8_t *read_entire_file(const char *path, size_t *out_len) {
    FILE *f = fopen(path, "rb");
    if (f == NULL) return NULL;
    if (fseek(f, 0, SEEK_END) != 0) {
        fclose(f);
        return NULL;
    }
    long sz = ftell(f);
    if (sz <= 0 || (size_t)sz > MAX_MODEL_FILE_BYTES) {
        fclose(f);
        return NULL;
    }
    if (fseek(f, 0, SEEK_SET) != 0) {
        fclose(f);
        return NULL;
    }
    uint8_t *buf = (uint8_t *)malloc((size_t)sz);
    if (buf == NULL) {
        fclose(f);
        return NULL;
    }
    size_t read_total = fread(buf, 1, (size_t)sz, f);
    fclose(f);
    if (read_total != (size_t)sz) {
        free(buf);
        return NULL;
    }
    *out_len = read_total;
    return buf;
}

JNIEXPORT jint JNICALL
Java_io_element_android_libraries_voiceplayer_impl_transcription_TinyAsrNative_nativeVersion(
    JNIEnv *env,
    jobject thiz
) {
    (void)env;
    (void)thiz;
    return (jint)tinyasr_version();
}

JNIEXPORT jlong JNICALL
Java_io_element_android_libraries_voiceplayer_impl_transcription_TinyAsrNative_nativeLoadModels(
    JNIEnv *env,
    jobject thiz,
    jstring j_asr_path,
    jstring j_vad_path,
    jstring j_para_path,
    jstring j_lid_path
) {
    (void)thiz;
    if (j_asr_path == NULL || j_vad_path == NULL || j_lid_path == NULL) {
        throw_runtime(env, "Missing required TinyASR model path");
        return 0;
    }

    const char *asr_path = (*env)->GetStringUTFChars(env, j_asr_path, NULL);
    const char *vad_path = (*env)->GetStringUTFChars(env, j_vad_path, NULL);
    const char *para_path = j_para_path != NULL ? (*env)->GetStringUTFChars(env, j_para_path, NULL) : NULL;
    const char *lid_path = (*env)->GetStringUTFChars(env, j_lid_path, NULL);

    if (asr_path == NULL || vad_path == NULL || lid_path == NULL) {
        if (asr_path != NULL) (*env)->ReleaseStringUTFChars(env, j_asr_path, asr_path);
        if (vad_path != NULL) (*env)->ReleaseStringUTFChars(env, j_vad_path, vad_path);
        if (para_path != NULL) (*env)->ReleaseStringUTFChars(env, j_para_path, para_path);
        if (lid_path != NULL) (*env)->ReleaseStringUTFChars(env, j_lid_path, lid_path);
        throw_runtime(env, "Failed to read TinyASR model path strings");
        return 0;
    }

    int big = pin_to_big_cores();
    uint32_t threads = recommended_threads(big);

    char err[512];
    memset(err, 0, sizeof(err));
    tinyasr_models *asr = tinyasr_load_file(asr_path, vad_path, err, sizeof(err));
    if (asr == NULL) {
        LOGE("tinyasr_load_file failed: %s", err);
        (*env)->ReleaseStringUTFChars(env, j_asr_path, asr_path);
        (*env)->ReleaseStringUTFChars(env, j_vad_path, vad_path);
        if (para_path != NULL) (*env)->ReleaseStringUTFChars(env, j_para_path, para_path);
        (*env)->ReleaseStringUTFChars(env, j_lid_path, lid_path);
        throw_runtime(env, err[0] != '\0' ? err : "Failed to load TinyASR model");
        return 0;
    }

    if (para_path != NULL && para_path[0] != '\0') {
        memset(err, 0, sizeof(err));
        if (tinyasr_set_para_file(asr, para_path, err, sizeof(err)) != 1) {
            LOGE("tinyasr_set_para_file failed (continuing without paragraphs): %s", err);
        }
    }
    tinyasr_set_threads(asr, threads);

    size_t lid_len = 0;
    uint8_t *lid_buf = read_entire_file(lid_path, &lid_len);
    TinylidModel *lid = NULL;
    if (lid_buf != NULL) {
        lid = tinylid_load(lid_buf, lid_len);
        free(lid_buf);
    }
    if (lid == NULL) {
        tinyasr_free(asr);
        (*env)->ReleaseStringUTFChars(env, j_asr_path, asr_path);
        (*env)->ReleaseStringUTFChars(env, j_vad_path, vad_path);
        if (para_path != NULL) (*env)->ReleaseStringUTFChars(env, j_para_path, para_path);
        (*env)->ReleaseStringUTFChars(env, j_lid_path, lid_path);
        throw_runtime(env, "Failed to load TinyLID model");
        return 0;
    }

    size_t vad_len = 0;
    uint8_t *vad_buf = read_entire_file(vad_path, &vad_len);
    if (vad_buf != NULL) {
        if (tinylid_set_vad(lid, vad_buf, vad_len) != 0) {
            LOGE("tinylid_set_vad failed");
        }
        free(vad_buf);
    }
    tinylid_set_threads(lid, threads);

    (*env)->ReleaseStringUTFChars(env, j_asr_path, asr_path);
    (*env)->ReleaseStringUTFChars(env, j_vad_path, vad_path);
    if (para_path != NULL) (*env)->ReleaseStringUTFChars(env, j_para_path, para_path);
    (*env)->ReleaseStringUTFChars(env, j_lid_path, lid_path);

    SyncMeAsrBundle *bundle = (SyncMeAsrBundle *)calloc(1, sizeof(SyncMeAsrBundle));
    if (bundle == NULL) {
        tinylid_free(lid);
        tinyasr_free(asr);
        throw_runtime(env, "Out of memory allocating TinyASR bundle");
        return 0;
    }
    bundle->asr = asr;
    bundle->lid = lid;
    bundle->threads = threads;
    return (jlong)(intptr_t)bundle;
}

JNIEXPORT void JNICALL
Java_io_element_android_libraries_voiceplayer_impl_transcription_TinyAsrNative_nativeFreeModels(
    JNIEnv *env,
    jobject thiz,
    jlong bundle_handle
) {
    (void)env;
    (void)thiz;
    if (bundle_handle == 0) return;
    SyncMeAsrBundle *bundle = (SyncMeAsrBundle *)(intptr_t)bundle_handle;
    if (bundle->asr != NULL) tinyasr_free(bundle->asr);
    if (bundle->lid != NULL) tinylid_free(bundle->lid);
    free(bundle);
}

JNIEXPORT jstring JNICALL
Java_io_element_android_libraries_voiceplayer_impl_transcription_TinyAsrNative_nativeDetectLanguage(
    JNIEnv *env,
    jobject thiz,
    jlong bundle_handle,
    jfloatArray j_pcm16k,
    jint length,
    jstring j_candidates
) {
    (void)thiz;
    if (bundle_handle == 0 || j_pcm16k == NULL || length <= 0 || j_candidates == NULL) {
        return (*env)->NewStringUTF(env, "");
    }
    jsize arr_len = (*env)->GetArrayLength(env, j_pcm16k);
    if (length > arr_len) {
        throw_runtime(env, "PCM length exceeds array bounds");
        return NULL;
    }
    SyncMeAsrBundle *bundle = (SyncMeAsrBundle *)(intptr_t)bundle_handle;
    pin_to_big_cores();

    const char *candidates = (*env)->GetStringUTFChars(env, j_candidates, NULL);
    if (candidates == NULL) return (*env)->NewStringUTF(env, "");

    jfloat *pcm = (*env)->GetFloatArrayElements(env, j_pcm16k, NULL);
    if (pcm == NULL) {
        (*env)->ReleaseStringUTFChars(env, j_candidates, candidates);
        return (*env)->NewStringUTF(env, "");
    }

    char lang_out[32];
    memset(lang_out, 0, sizeof(lang_out));
    float prob = 0.0f;
    int32_t ret = tinylid_detect(bundle->lid, pcm, (size_t)length, candidates, lang_out, sizeof(lang_out), &prob);

    (*env)->ReleaseFloatArrayElements(env, j_pcm16k, pcm, JNI_ABORT);
    (*env)->ReleaseStringUTFChars(env, j_candidates, candidates);

    return (*env)->NewStringUTF(env, ret == 1 ? lang_out : "");
}

JNIEXPORT jlong JNICALL
Java_io_element_android_libraries_voiceplayer_impl_transcription_TinyAsrNative_nativeFileNew(
    JNIEnv *env,
    jobject thiz,
    jlong bundle_handle,
    jstring j_lang,
    jint beam,
    jstring j_title,
    jstring j_description,
    jstring j_caption
) {
    (void)thiz;
    if (bundle_handle == 0 || j_lang == NULL) {
        throw_runtime(env, "Invalid TinyASR bundle or language");
        return 0;
    }
    SyncMeAsrBundle *bundle = (SyncMeAsrBundle *)(intptr_t)bundle_handle;
    pin_to_big_cores();

    const char *lang = (*env)->GetStringUTFChars(env, j_lang, NULL);
    if (lang == NULL) {
        throw_runtime(env, "Failed to read language code");
        return 0;
    }

    char err[512];
    memset(err, 0, sizeof(err));
    tinyasr_file *f = tinyasr_file_new(bundle->asr, lang, (uint32_t)(beam > 0 ? beam : 0), err, sizeof(err));
    (*env)->ReleaseStringUTFChars(env, j_lang, lang);

    if (f == NULL) {
        throw_runtime(env, err[0] != '\0' ? err : "Failed to initialize TinyASR file session");
        return 0;
    }

    const char *title = j_title != NULL ? (*env)->GetStringUTFChars(env, j_title, NULL) : NULL;
    const char *desc = j_description != NULL ? (*env)->GetStringUTFChars(env, j_description, NULL) : NULL;
    const char *cap = j_caption != NULL ? (*env)->GetStringUTFChars(env, j_caption, NULL) : NULL;

    int has_ctx = (title != NULL && title[0] != '\0') ||
                  (desc != NULL && desc[0] != '\0') ||
                  (cap != NULL && cap[0] != '\0');
    if (has_ctx) {
        tinyasr_file_set_context(f, title, desc, cap, 1.5f);
    }

    if (title != NULL) (*env)->ReleaseStringUTFChars(env, j_title, title);
    if (desc != NULL) (*env)->ReleaseStringUTFChars(env, j_description, desc);
    if (cap != NULL) (*env)->ReleaseStringUTFChars(env, j_caption, cap);

    return (jlong)(intptr_t)f;
}

JNIEXPORT void JNICALL
Java_io_element_android_libraries_voiceplayer_impl_transcription_TinyAsrNative_nativeFilePush(
    JNIEnv *env,
    jobject thiz,
    jlong file_handle,
    jfloatArray j_pcm16k,
    jint length
) {
    (void)thiz;
    if (file_handle == 0 || j_pcm16k == NULL || length <= 0) return;
    jsize arr_len = (*env)->GetArrayLength(env, j_pcm16k);
    if (length > arr_len) {
        throw_runtime(env, "PCM length exceeds array bounds");
        return;
    }
    tinyasr_file *f = (tinyasr_file *)(intptr_t)file_handle;
    jfloat *pcm = (*env)->GetFloatArrayElements(env, j_pcm16k, NULL);
    if (pcm == NULL) return;
    tinyasr_file_push(f, pcm, (size_t)length);
    (*env)->ReleaseFloatArrayElements(env, j_pcm16k, pcm, JNI_ABORT);
}

JNIEXPORT void JNICALL
Java_io_element_android_libraries_voiceplayer_impl_transcription_TinyAsrNative_nativeFileFinish(
    JNIEnv *env,
    jobject thiz,
    jlong file_handle
) {
    (void)env;
    (void)thiz;
    if (file_handle == 0) return;
    tinyasr_file_finish((tinyasr_file *)(intptr_t)file_handle);
}

JNIEXPORT jstring JNICALL
Java_io_element_android_libraries_voiceplayer_impl_transcription_TinyAsrNative_nativeFileNext(
    JNIEnv *env,
    jobject thiz,
    jlong file_handle
) {
    (void)thiz;
    if (file_handle == 0) return NULL;
    const char *json = tinyasr_file_next((tinyasr_file *)(intptr_t)file_handle);
    if (json == NULL) return NULL;
    return (*env)->NewStringUTF(env, json);
}

JNIEXPORT jfloat JNICALL
Java_io_element_android_libraries_voiceplayer_impl_transcription_TinyAsrNative_nativeFileProgress(
    JNIEnv *env,
    jobject thiz,
    jlong file_handle
) {
    (void)env;
    (void)thiz;
    if (file_handle == 0) return -1.0f;
    return (jfloat)tinyasr_file_progress((const tinyasr_file *)(intptr_t)file_handle);
}

JNIEXPORT void JNICALL
Java_io_element_android_libraries_voiceplayer_impl_transcription_TinyAsrNative_nativeFileFree(
    JNIEnv *env,
    jobject thiz,
    jlong file_handle
) {
    (void)env;
    (void)thiz;
    if (file_handle == 0) return;
    tinyasr_file_free((tinyasr_file *)(intptr_t)file_handle);
}
