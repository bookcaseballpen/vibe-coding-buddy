package io.github.bookcaseballpen.vibecodingbuddy.asr

/**
 * The JNI glue (src/main/cpp/tinyasr_jni.c) over TinyASR's C API, built with libtinyasr.so by
 * scripts/tinyasr_android_build.py into src/main/jniLibs/arm64-v8a (git-ignored). Handles are C pointers; 0 is none.
 * Failures return 0 / null with the reason in errOut[0]. Use [TinyAsr], which calls these from one thread.
 */
internal object TinyAsrNative {
    init {
        System.loadLibrary("tinyasr")
        System.loadLibrary("tinyasr_jni")
    }

    @JvmStatic external fun version(): Int
    @JvmStatic external fun pinBigCores(): Int
    @JvmStatic external fun unpin(): Int

    @JvmStatic external fun loadAsr(asrPath: String, vadPath: String, errOut: Array<String?>): Long
    @JvmStatic external fun freeAsr(models: Long)
    @JvmStatic external fun setAsrThreads(models: Long, threads: Int)
    @JvmStatic external fun langs(models: Long): Array<String?>

    @JvmStatic external fun loadLid(lidPath: String, vadPath: String, errOut: Array<String?>): Long
    @JvmStatic external fun freeLid(lid: Long)
    @JvmStatic external fun setLidThreads(lid: Long, threads: Int)
    @JvmStatic external fun speechSamples(lid: Long, pcm: FloatArray): Long
    @JvmStatic external fun detect(lid: Long, pcm: FloatArray, candidates: String, pOut: FloatArray): String?

    /** The pieces tinyasr_file_next gave (JSON arrays), UTF-8, each followed by '\n'; null with errOut[0] on failure. */
    @JvmStatic external fun transcribe(models: Long, lang: String, beam: Int, pcm: FloatArray, errOut: Array<String?>): ByteArray?
}
