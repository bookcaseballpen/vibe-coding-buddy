// Thin JNI glue over TinyASR's C API (include/tinyasr.h and include/tinylid.h at the pinned commit), for
// io.github.bookcaseballpen.vibecodingbuddy.asr.TinyAsrNative. Built by scripts/tinyasr_android_build.py with the
// NDK's clang and linked against libtinyasr.so. Handles are the C pointers as jlong; 0 is "none" (and every TinyASR
// function takes NULL and does nothing). Failures come back as 0 / NULL with the reason in errOut[0]; the Kotlin
// side (TinyAsr.kt) turns them into error codes. Not thread-safe per object: TinyAsr.kt calls from one thread.
#define _GNU_SOURCE
#include <jni.h>
#include <sched.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "tinyasr.h"
#include "tinylid.h"

#define FN(name) Java_io_github_bookcaseballpen_vibecodingbuddy_asr_TinyAsrNative_##name

static void set_err(JNIEnv *env, jobjectArray errOut, const char *msg) {
    if (errOut == NULL || (*env)->GetArrayLength(env, errOut) < 1) return;
    jstring s = (*env)->NewStringUTF(env, msg);
    if (s == NULL) return; // OutOfMemoryError pending: no more JNI calls
    (*env)->SetObjectArrayElement(env, errOut, 0, s);
    (*env)->DeleteLocalRef(env, s);
}

// A whole file into memory (tinylid_load and tinylid_set_vad copy the bytes, so the buffer is freed right after).
static uint8_t *read_file(const char *path, size_t *len) {
    FILE *f = fopen(path, "rb");
    if (f == NULL) return NULL;
    uint8_t *buf = NULL;
    if (fseek(f, 0, SEEK_END) == 0) {
        long n = ftell(f);
        if (n > 0 && fseek(f, 0, SEEK_SET) == 0 && (buf = malloc((size_t)n)) != NULL) {
            if (fread(buf, 1, (size_t)n, f) == (size_t)n) {
                *len = (size_t)n;
            } else {
                free(buf);
                buf = NULL;
            }
        }
    }
    fclose(f);
    return buf;
}

JNIEXPORT jint JNICALL FN(version)(JNIEnv *env, jclass cls) {
    (void)env;
    (void)cls;
    return (jint)tinyasr_version();
}

// tinyasr.h's pin_to_big_cores: pins the calling thread to the cores whose cpu_capacity is within 90% of the largest.
// Returns how many (0: unknown, nothing pinned). The library's extra threads start from this thread and inherit it.
JNIEXPORT jint JNICALL FN(pinBigCores)(JNIEnv *env, jclass cls) {
    (void)env;
    (void)cls;
    int cap[CPU_SETSIZE], n = 0, max = 0, big = 0;
    for (; n < CPU_SETSIZE; n++) {
        char path[64];
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE *f = fopen(path, "r");
        if (f == NULL) break;
        if (fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0;
        fclose(f);
        if (cap[n] > max) max = cap[n];
    }
    cpu_set_t set;
    CPU_ZERO(&set);
    for (int i = 0; i < n; i++)
        if (max > 0 && cap[i] * 10 >= max * 9) {
            CPU_SET(i, &set);
            big++;
        }
    if (big > 0 && sched_setaffinity(0, sizeof set, &set) != 0) return 0;
    return big;
}

// Lets the calling thread run on every core again. Returns the core count, 0 on failure.
JNIEXPORT jint JNICALL FN(unpin)(JNIEnv *env, jclass cls) {
    (void)env;
    (void)cls;
    int n = 0;
    cpu_set_t set;
    CPU_ZERO(&set);
    for (; n < CPU_SETSIZE; n++) {
        char path[64];
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d", n);
        FILE *f = fopen(path, "r");
        if (f == NULL) break;
        fclose(f);
        CPU_SET(n, &set);
    }
    if (n == 0 || sched_setaffinity(0, sizeof set, &set) != 0) return 0;
    return n;
}

JNIEXPORT jlong JNICALL FN(loadAsr)(JNIEnv *env, jclass cls, jstring asrPath, jstring vadPath, jobjectArray errOut) {
    (void)cls;
    const char *asr = (*env)->GetStringUTFChars(env, asrPath, NULL);
    if (asr == NULL) return 0; // OutOfMemoryError pending
    const char *vad = (*env)->GetStringUTFChars(env, vadPath, NULL);
    if (vad == NULL) {
        (*env)->ReleaseStringUTFChars(env, asrPath, asr);
        return 0;
    }
    char err[512] = {0};
    tinyasr_models *m = tinyasr_load_file(asr, vad, err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, asrPath, asr);
    (*env)->ReleaseStringUTFChars(env, vadPath, vad);
    if (m == NULL) set_err(env, errOut, err[0] ? err : "tinyasr_load_file failed");
    return (jlong)(intptr_t)m;
}

JNIEXPORT void JNICALL FN(freeAsr)(JNIEnv *env, jclass cls, jlong m) {
    (void)env;
    (void)cls;
    tinyasr_free((tinyasr_models *)(intptr_t)m);
}

JNIEXPORT void JNICALL FN(setAsrThreads)(JNIEnv *env, jclass cls, jlong m, jint threads) {
    (void)env;
    (void)cls;
    tinyasr_set_threads((tinyasr_models *)(intptr_t)m, (uint32_t)(threads < 1 ? 1 : threads));
}

JNIEXPORT jobjectArray JNICALL FN(langs)(JNIEnv *env, jclass cls, jlong handle) {
    (void)cls;
    const tinyasr_models *m = (const tinyasr_models *)(intptr_t)handle;
    uint32_t n = tinyasr_lang_count(m);
    jclass string = (*env)->FindClass(env, "java/lang/String");
    if (string == NULL) return NULL; // NoClassDefFoundError pending
    jobjectArray out = (*env)->NewObjectArray(env, (jsize)n, string, NULL);
    (*env)->DeleteLocalRef(env, string);
    for (uint32_t i = 0; out != NULL && i < n; i++) {
        const char *code = tinyasr_lang(m, i);
        if (code == NULL) continue;
        jstring s = (*env)->NewStringUTF(env, code);
        if (s == NULL) return NULL; // OutOfMemoryError pending
        (*env)->SetObjectArrayElement(env, out, (jsize)i, s);
        (*env)->DeleteLocalRef(env, s);
    }
    return out;
}

JNIEXPORT jlong JNICALL FN(loadLid)(JNIEnv *env, jclass cls, jstring lidPath, jstring vadPath, jobjectArray errOut) {
    (void)cls;
    const char *lidp = (*env)->GetStringUTFChars(env, lidPath, NULL);
    if (lidp == NULL) return 0; // OutOfMemoryError pending
    const char *vadp = (*env)->GetStringUTFChars(env, vadPath, NULL);
    if (vadp == NULL) {
        (*env)->ReleaseStringUTFChars(env, lidPath, lidp);
        return 0;
    }
    size_t lid_len = 0, vad_len = 0;
    uint8_t *lid = read_file(lidp, &lid_len);
    uint8_t *vad = read_file(vadp, &vad_len);
    (*env)->ReleaseStringUTFChars(env, lidPath, lidp);
    (*env)->ReleaseStringUTFChars(env, vadPath, vadp);
    TinylidModel *m = NULL;
    if (lid == NULL || vad == NULL) {
        set_err(env, errOut, lid == NULL ? "tinylid.bin can't be read" : "silero_vad.onnx can't be read");
    } else if ((m = tinylid_load(lid, lid_len)) == NULL) {
        set_err(env, errOut, "tinylid_load: not a valid tinylid model");
    } else if (tinylid_set_vad(m, vad, vad_len) != 0) {
        tinylid_free(m);
        m = NULL;
        set_err(env, errOut, "tinylid_set_vad: not a Silero VAD model");
    }
    free(lid);
    free(vad);
    return (jlong)(intptr_t)m;
}

JNIEXPORT void JNICALL FN(freeLid)(JNIEnv *env, jclass cls, jlong m) {
    (void)env;
    (void)cls;
    tinylid_free((TinylidModel *)(intptr_t)m);
}

JNIEXPORT void JNICALL FN(setLidThreads)(JNIEnv *env, jclass cls, jlong m, jint threads) {
    (void)env;
    (void)cls;
    tinylid_set_threads((TinylidModel *)(intptr_t)m, (uint32_t)(threads < 1 ? 1 : threads));
}

// Samples of speech Silero VAD hears in the audio (stretches under 250 ms dropped, 200 ms kept around each); -1 on error.
JNIEXPORT jlong JNICALL FN(speechSamples)(JNIEnv *env, jclass cls, jlong m, jfloatArray pcm) {
    (void)cls;
    jsize n = (*env)->GetArrayLength(env, pcm);
    float *out = malloc(sizeof(float) * (size_t)(n > 0 ? n : 1));
    if (out == NULL) return -1;
    jfloat *audio = (*env)->GetFloatArrayElements(env, pcm, NULL);
    if (audio == NULL) { // OutOfMemoryError pending
        free(out);
        return -1;
    }
    int64_t r = tinylid_speech((const TinylidModel *)(intptr_t)m, audio, (size_t)n, out);
    (*env)->ReleaseFloatArrayElements(env, pcm, audio, JNI_ABORT);
    free(out);
    return (jlong)r;
}

// Which of `candidates` ("zh,en") is spoken: the code, or NULL for no speech / error. pOut[0] gets its probability.
JNIEXPORT jstring JNICALL FN(detect)(JNIEnv *env, jclass cls, jlong m, jfloatArray pcm, jstring candidates,
                                     jfloatArray pOut) {
    (void)cls;
    jsize n = (*env)->GetArrayLength(env, pcm);
    const char *cand = (*env)->GetStringUTFChars(env, candidates, NULL);
    if (cand == NULL) return NULL; // OutOfMemoryError pending
    jfloat *audio = (*env)->GetFloatArrayElements(env, pcm, NULL);
    if (audio == NULL) {
        (*env)->ReleaseStringUTFChars(env, candidates, cand);
        return NULL;
    }
    char lang[32] = {0};
    float p = 0;
    int32_t r = tinylid_detect((const TinylidModel *)(intptr_t)m, audio, (size_t)n, cand, lang, sizeof lang, &p);
    (*env)->ReleaseFloatArrayElements(env, pcm, audio, JNI_ABORT);
    (*env)->ReleaseStringUTFChars(env, candidates, cand);
    if (pOut != NULL && (*env)->GetArrayLength(env, pOut) > 0) {
        jfloat pv = r == 1 ? p : 0;
        (*env)->SetFloatArrayRegion(env, pOut, 0, 1, &pv);
    }
    return r == 1 ? (*env)->NewStringUTF(env, lang) : NULL;
}

// The pieces (JSON arrays of {"text","start","end","join"?}) tinyasr_file_next gives for one whole recording, joined
// into one UTF-8 byte array with a '\n' after each piece (JSON text has no raw newline), or NULL with the reason in
// errOut[0]. Built natively in one buffer: no Java object per piece, so a long recording can't fill the local
// reference table. Bytes rather than a jstring because JNI strings are modified UTF-8 and the text may hold any code point.
JNIEXPORT jbyteArray JNICALL FN(transcribe)(JNIEnv *env, jclass cls, jlong m, jstring lang, jint beam,
                                            jfloatArray pcm, jobjectArray errOut) {
    (void)cls;
    const char *code = (*env)->GetStringUTFChars(env, lang, NULL);
    if (code == NULL) return NULL; // OutOfMemoryError pending
    char err[512] = {0};
    tinyasr_file *f = tinyasr_file_new((const tinyasr_models *)(intptr_t)m, code, (uint32_t)(beam < 0 ? 0 : beam),
                                       err, sizeof err);
    (*env)->ReleaseStringUTFChars(env, lang, code);
    if (f == NULL) {
        set_err(env, errOut, err[0] ? err : "tinyasr_file_new failed");
        return NULL;
    }
    jsize n = (*env)->GetArrayLength(env, pcm);
    jfloat *audio = (*env)->GetFloatArrayElements(env, pcm, NULL);
    if (audio == NULL) {
        tinyasr_file_free(f);
        return NULL; // OutOfMemoryError pending
    }
    // tinyasr_file_next's string is valid until the next call, so each piece is copied into `buf` at once.
    size_t cap = 1024, len = 0;
    char *buf = malloc(cap);
    int ok = buf != NULL;
    for (int pass = 0; pass < 2 && ok; pass++) {
        if (pass == 0) tinyasr_file_push(f, audio, (size_t)n);
        else tinyasr_file_finish(f);
        const char *json;
        while (ok && (json = tinyasr_file_next(f)) != NULL) {
            size_t k = strlen(json);
            if (len + k + 1 > cap) {
                size_t want = cap;
                while (want < len + k + 1) want *= 2;
                char *grown = realloc(buf, want);
                if (grown == NULL) {
                    ok = 0;
                    break;
                }
                buf = grown;
                cap = want;
            }
            memcpy(buf + len, json, k);
            len += k;
            buf[len++] = '\n';
        }
    }
    (*env)->ReleaseFloatArrayElements(env, pcm, audio, JNI_ABORT);
    tinyasr_file_free(f);
    jbyteArray out = NULL;
    if (!ok) {
        set_err(env, errOut, "out of memory");
    } else if ((out = (*env)->NewByteArray(env, (jsize)len)) != NULL) {
        (*env)->SetByteArrayRegion(env, out, 0, (jsize)len, (const jbyte *)buf);
    }
    free(buf);
    return out;
}
