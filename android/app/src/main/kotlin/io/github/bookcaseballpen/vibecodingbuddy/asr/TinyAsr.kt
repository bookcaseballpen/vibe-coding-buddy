package io.github.bookcaseballpen.vibecodingbuddy.asr

import java.io.File

/** Why a call into TinyASR failed; `code` is stable for logs (no speech text in them). */
enum class AsrError(val code: Int) {
    LIBRARY(1),          // libtinyasr.so / libtinyasr_jni.so missing or the wrong C API version
    MISSING_FILES(2),    // a model file is not in the folder
    ASR_LOAD(3),         // tinyasr_load_file refused a .tzf or the VAD
    LID_LOAD(4),         // tinylid.bin or the VAD for tinylid refused
    NO_LANGUAGE(5),      // the model has no code for the language
    DECODE(6),           // tinyasr_file_new refused
    RELEASED(7),         // the models were already freed
}

class AsrException(val error: AsrError, message: String) : Exception("[${error.code} ${error.name}] $message")

/**
 * TinyASR's Chinese and English models plus tinylid (with Silero VAD), loaded from one folder. Not thread-safe:
 * every call, from load to [release], must come from the same thread (the one [load] pinned when `pinBig`), since the
 * library's extra threads start from it and inherit its CPU affinity. After [release] every call throws RELEASED.
 */
class TinyAsr private constructor(
    private var zh: Long,
    private var en: Long,
    private var lid: Long,
    val zhCode: String,
    val enCode: String,
    val loadMs: LoadTimes,
) {
    data class LoadTimes(val lidMs: Long, val zhMs: Long, val enMs: Long) {
        val totalMs get() = lidMs + zhMs + enMs
    }

    /** What tinylid heard: speech in ms (Silero VAD) and its choice between the two languages (null: no speech). */
    data class Detection(val speechMs: Int, val language: String?, val probability: Float, val speechMsTook: Long, val detectMsTook: Long)

    fun detect(pcm: FloatArray): Detection {
        val l = lid.takeIf { it != 0L } ?: throw AsrException(AsrError.RELEASED, "detect after release")
        val t0 = System.nanoTime()
        val samples = TinyAsrNative.speechSamples(l, pcm)
        val t1 = System.nanoTime()
        val p = FloatArray(1)
        val code = TinyAsrNative.detect(l, pcm, "$zhCode,$enCode", p)
        val t2 = System.nanoTime()
        val language = code?.let { if (it.equals(enCode, ignoreCase = true)) "en" else "zh" }
        val speechMs = if (samples <= 0) 0 else (samples * 1000 / SpeechRules.SAMPLE_RATE).toInt()
        return Detection(speechMs, language, p[0], (t1 - t0) / 1_000_000, (t2 - t1) / 1_000_000)
    }

    /** The whole recording read by the model of `language` ("zh" or "en") with beam [SpeechRules.BEAM]. */
    fun read(pcm: FloatArray, language: String): String {
        val (m, code) = if (language == "en") en to enCode else zh to zhCode
        if (m == 0L) throw AsrException(AsrError.RELEASED, "read after release")
        val err = arrayOfNulls<String>(1)
        val pieces = TinyAsrNative.transcribe(m, code, SpeechRules.BEAM, pcm, err)
            ?: throw AsrException(AsrError.DECODE, err[0] ?: "tinyasr_file_new failed")
        return SpeechRules.joinPieces(pieces.toList())
    }

    /** Frees every model; safe to call twice. */
    fun release() {
        TinyAsrNative.freeAsr(zh)
        TinyAsrNative.freeAsr(en)
        TinyAsrNative.freeLid(lid)
        zh = 0
        en = 0
        lid = 0
    }

    companion object {
        /** The C API version this wrapper is written for (tinyasr.h: "Version of the library … 10"). */
        const val API_VERSION = 10
        const val ZH_MODEL = "zh.tzf"
        const val EN_MODEL = "en-ru-uk.tzf"
        const val VAD_MODEL = "silero_vad.onnx"
        const val LID_MODEL = "tinylid.bin"
        val FILES = listOf(ZH_MODEL, EN_MODEL, VAD_MODEL, LID_MODEL)

        /** The library's C API version, or an AsrException(LIBRARY) when the .so files can't be loaded. */
        fun libraryVersion(): Int = try {
            TinyAsrNative.version()
        } catch (e: LinkageError) {
            // UnsatisfiedLinkError on the first try (the .so files aren't built into the APK), NoClassDefFoundError after.
            throw AsrException(AsrError.LIBRARY, e.message ?: "native library missing")
        }

        /**
         * Loads all models from `dir` with `threads` threads. With `pinBig` the calling thread is first pinned to the
         * big cores (tinyasr.h's advice), else allowed on every core. Nothing stays loaded when it throws.
         */
        fun load(dir: File, threads: Int, pinBig: Boolean): TinyAsr {
            val version = libraryVersion()
            if (version != API_VERSION) throw AsrException(AsrError.LIBRARY, "library is version $version, need $API_VERSION")
            val missing = FILES.filterNot { File(dir, it).isFile }
            if (missing.isNotEmpty()) throw AsrException(AsrError.MISSING_FILES, "missing in ${dir.name}: $missing")
            if (pinBig) TinyAsrNative.pinBigCores() else TinyAsrNative.unpin()
            val vad = File(dir, VAD_MODEL).path
            val err = arrayOfNulls<String>(1)
            var lid = 0L
            var zh = 0L
            var en = 0L
            try {
                val t0 = System.nanoTime()
                lid = TinyAsrNative.loadLid(File(dir, LID_MODEL).path, vad, err)
                if (lid == 0L) throw AsrException(AsrError.LID_LOAD, err[0] ?: "tinylid failed")
                val t1 = System.nanoTime()
                zh = TinyAsrNative.loadAsr(File(dir, ZH_MODEL).path, vad, err)
                if (zh == 0L) throw AsrException(AsrError.ASR_LOAD, "zh: " + (err[0] ?: "load failed"))
                val t2 = System.nanoTime()
                en = TinyAsrNative.loadAsr(File(dir, EN_MODEL).path, vad, err)
                if (en == 0L) throw AsrException(AsrError.ASR_LOAD, "en: " + (err[0] ?: "load failed"))
                val t3 = System.nanoTime()
                TinyAsrNative.setLidThreads(lid, threads)
                TinyAsrNative.setAsrThreads(zh, threads)
                TinyAsrNative.setAsrThreads(en, threads)
                val zhCode = SpeechRules.codeFor(TinyAsrNative.langs(zh).filterNotNull(), "zh")
                    ?: throw AsrException(AsrError.NO_LANGUAGE, "zh model has no zh code")
                val enCode = SpeechRules.codeFor(TinyAsrNative.langs(en).filterNotNull(), "en")
                    ?: throw AsrException(AsrError.NO_LANGUAGE, "en model has no en code")
                val ms = { a: Long, b: Long -> (b - a) / 1_000_000 }
                return TinyAsr(zh, en, lid, zhCode, enCode, LoadTimes(ms(t0, t1), ms(t1, t2), ms(t2, t3)))
            } catch (e: Throwable) {
                TinyAsrNative.freeAsr(zh)
                TinyAsrNative.freeAsr(en)
                TinyAsrNative.freeLid(lid)
                throw e
            }
        }
    }
}
