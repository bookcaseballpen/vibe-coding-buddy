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
    NOT_LOADED(8),       // read() without the model of that language loaded
}

class AsrException(val error: AsrError, message: String) : Exception("[${error.code} ${error.name}] $message")

/**
 * TinyASR over one folder of model files: tinylid with Silero VAD stays loaded, and ONE recognition model (Chinese or
 * English) at a time, loaded when first needed and replaced when the language changes. Not thread-safe: every call,
 * from [open] to [release], must come from the same thread (the one [open] pinned when `pinBigCores`), since the
 * library's extra threads start from it and inherit its CPU affinity. After [release] every call throws RELEASED.
 */
class TinyAsr private constructor(
    private val dir: File,
    private val settings: AsrSettings,
    private var lid: Long,
    val lidLoadMs: Long,
) : AsrEngine {
    private var model = 0L
    private var modelCode = ""
    private var released = false
    override var loadedLanguage: String? = null
        private set

    override fun detect(pcm: FloatArray): Detection {
        val l = lid.takeIf { it != 0L } ?: throw AsrException(AsrError.RELEASED, "detect after release")
        val t0 = System.nanoTime()
        val samples = TinyAsrNative.speechSamples(l, pcm)
        val t1 = System.nanoTime()
        val p = FloatArray(1)
        val code = TinyAsrNative.detect(l, pcm, CANDIDATES, p)
        val t2 = System.nanoTime()
        val language = code?.let { if (it.startsWith("en", ignoreCase = true)) "en" else "zh" }
        val speechMs = if (samples <= 0) 0 else (samples * 1000 / SpeechRules.SAMPLE_RATE).toInt()
        return Detection(speechMs, language, p[0], (t1 - t0) / 1_000_000, (t2 - t1) / 1_000_000)
    }

    override fun ensureModel(language: String): Long {
        if (released) throw AsrException(AsrError.RELEASED, "load after release")
        if (model != 0L && loadedLanguage == language) return 0
        val t0 = System.nanoTime()
        freeModel() // never both in memory
        val file = if (language == "en") EN_MODEL else ZH_MODEL
        val err = arrayOfNulls<String>(1)
        val m = TinyAsrNative.loadAsr(File(dir, file).path, File(dir, VAD_MODEL).path, err)
        if (m == 0L) throw AsrException(AsrError.ASR_LOAD, "$language: " + (err[0] ?: "load failed"))
        val code = SpeechRules.codeFor(TinyAsrNative.langs(m).filterNotNull(), language)
        if (code == null) {
            TinyAsrNative.freeAsr(m)
            throw AsrException(AsrError.NO_LANGUAGE, "$language model has no $language code")
        }
        TinyAsrNative.setAsrThreads(m, settings.threads)
        model = m
        modelCode = code
        loadedLanguage = language
        return (System.nanoTime() - t0) / 1_000_000
    }

    override fun read(pcm: FloatArray, language: String): String {
        if (released) throw AsrException(AsrError.RELEASED, "read after release")
        if (model == 0L || loadedLanguage != language) throw AsrException(AsrError.NOT_LOADED, "$language model isn't loaded")
        val err = arrayOfNulls<String>(1)
        val bytes = TinyAsrNative.transcribe(model, modelCode, SpeechRules.BEAM, pcm, err)
            ?: throw AsrException(AsrError.DECODE, err[0] ?: "tinyasr_file_new failed")
        return SpeechRules.joinPieces(String(bytes, Charsets.UTF_8).split('\n'))
    }

    private fun freeModel() {
        TinyAsrNative.freeAsr(model)
        model = 0
        modelCode = ""
        loadedLanguage = null
    }

    /** Frees every model; safe to call twice. */
    override fun release() {
        freeModel()
        TinyAsrNative.freeLid(lid)
        lid = 0
        released = true
    }

    companion object {
        /** The C API version this wrapper is written for (tinyasr.h: "Version of the library … 10"). */
        const val API_VERSION = 10
        const val ZH_MODEL = "zh.tzf"
        const val EN_MODEL = "en-ru-uk.tzf"
        const val VAD_MODEL = "silero_vad.onnx"
        const val LID_MODEL = "tinylid.bin"
        val FILES = listOf(ZH_MODEL, EN_MODEL, VAD_MODEL, LID_MODEL)

        /** The two languages tinylid chooses between: "zh-Hans" is the code the zh model names itself (measured), "en" the en model's. */
        const val CANDIDATES = "zh-Hans,en"

        /** The library's C API version, or an AsrException(LIBRARY) when the .so files can't be loaded. */
        fun libraryVersion(): Int = try {
            TinyAsrNative.version()
        } catch (e: LinkageError) {
            // UnsatisfiedLinkError on the first try (the .so files aren't built into the APK), NoClassDefFoundError after.
            throw AsrException(AsrError.LIBRARY, e.message ?: "native library missing")
        }

        /**
         * Loads tinylid and Silero VAD from `dir` (no recognition model yet: [ensureModel] loads the one needed). With
         * `settings.pinBigCores` the calling thread is first pinned to the big cores (tinyasr.h's advice), else allowed
         * on every core. Nothing stays loaded when it throws.
         */
        fun open(dir: File, settings: AsrSettings): TinyAsr {
            val s = settings.sanitized()
            val version = libraryVersion()
            if (version != API_VERSION) throw AsrException(AsrError.LIBRARY, "library is version $version, need $API_VERSION")
            val missing = FILES.filterNot { File(dir, it).isFile }
            if (missing.isNotEmpty()) throw AsrException(AsrError.MISSING_FILES, "missing in ${dir.name}: $missing")
            if (s.pinBigCores) TinyAsrNative.pinBigCores() else TinyAsrNative.unpin()
            val err = arrayOfNulls<String>(1)
            val t0 = System.nanoTime()
            val lid = TinyAsrNative.loadLid(File(dir, LID_MODEL).path, File(dir, VAD_MODEL).path, err)
            if (lid == 0L) throw AsrException(AsrError.LID_LOAD, err[0] ?: "tinylid failed")
            TinyAsrNative.setLidThreads(lid, s.threads)
            return TinyAsr(dir, s, lid, (System.nanoTime() - t0) / 1_000_000)
        }
    }
}
