package io.github.bookcaseballpen.vibecodingbuddy.asr

/** What tinylid heard: speech in ms (Silero VAD) and its choice between "zh" and "en" (null: no speech). */
data class Detection(
    val speechMs: Int,
    val language: String?,
    val probability: Float,
    val vadTookMs: Long,
    val detectTookMs: Long,
)

/**
 * What [Recognizer] needs from the speech library, so its rules can be tested without it. One model is loaded at a
 * time. Not thread-safe: every call must come from one thread ([AsrWorker] makes sure of that).
 */
interface AsrEngine {
    /** The language of the model now loaded, "zh" or "en", null when none. */
    val loadedLanguage: String?

    /** Silero VAD speech and tinylid's choice between zh and en for the whole clip. */
    fun detect(pcm: FloatArray): Detection

    /** Has `language`'s model loaded (freeing the other one first); returns the ms that took, 0 when it already was. */
    fun ensureModel(language: String): Long

    /** The whole clip read by the loaded model of `language` (beam [SpeechRules.BEAM]), pieces joined, not polished. */
    fun read(pcm: FloatArray, language: String): String

    /** Frees everything; safe to call twice. */
    fun release()
}
