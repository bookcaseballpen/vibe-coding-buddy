package io.github.bookcaseballpen.vibecodingbuddy.asr

/**
 * The whole phone-side recognition of one finished recording (docs/plan.md step 04): Silero VAD and tinylid choose
 * Chinese or English, only that model is loaded (the other is freed), it reads the whole clip with beam 4, the pieces
 * are joined by their join marks, [TextRules] fixes what it can, and [SpeechRules.gate] blocks what must not be sent.
 * Not thread-safe; use it through [AsrWorker], which keeps every call on one thread.
 */
class Recognizer(private val engine: AsrEngine, private val lowConfidenceBelow: Float = SpeechRules.LOW_CONFIDENCE) {
    /** Where the time of one [recognize] went, in ms: VAD, language choice, model load (0 when loaded), decoding. */
    data class Timings(val vadMs: Long, val detectMs: Long, val loadMs: Long, val decodeMs: Long, val totalMs: Long)

    /**
     * `text` is what may be sent, null when `blocked` (a [SpeechRules.gate] reason) says why not. `language` is
     * tinylid's choice (null: no speech) with its `probability`; `lowConfidence` marks a probability under the
     * threshold, so callers and logs can see a shaky choice. `fallback`: the English model's reading was blocked and the
     * Chinese model read it instead. `model` is the one that gave `text` (null: none was loaded).
     */
    data class Recognition(
        val text: String?,
        val blocked: String?,
        val language: String?,
        val probability: Float,
        val lowConfidence: Boolean,
        val fallback: Boolean,
        val model: String?,
        val speechMs: Int,
        val timings: Timings,
    )

    fun recognize(pcm: FloatArray): Recognition {
        val t0 = System.nanoTime()
        val det = engine.detect(pcm)
        val low = det.language != null && det.probability < lowConfidenceBelow
        var loadMs = 0L
        var decodeMs = 0L
        var text: String? = null
        var model: String? = null
        var fallback = false
        if (det.language != null && det.speechMs >= SpeechRules.MIN_SPEECH_MS) {
            model = SpeechRules.model(det.language)
            loadMs = engine.ensureModel(model)
            val t1 = System.nanoTime()
            text = TextRules.polish(engine.read(pcm, model))
            decodeMs = (System.nanoTime() - t1) / 1_000_000
            // Measured misselection: English-heavy speech with Chinese in it went to the English model (p 0.72, not a low
            // one) and came back empty, where the Chinese model read it. The English model has no Chinese, so an English
            // reading that would be blocked as empty or wordless is read once more by the Chinese model.
            if (model == "en" && SpeechRules.gate(det.speechMs, text) in RETRY_GATES) {
                fallback = true
                model = "zh"
                loadMs += engine.ensureModel(model)
                val t2 = System.nanoTime()
                text = TextRules.polish(engine.read(pcm, model))
                decodeMs += (System.nanoTime() - t2) / 1_000_000
            }
        }
        val blocked = SpeechRules.gate(det.speechMs, text)
        val total = (System.nanoTime() - t0) / 1_000_000
        return Recognition(
            text = if (blocked == null) text else null,
            blocked = blocked,
            language = det.language,
            probability = det.probability,
            lowConfidence = low,
            fallback = fallback,
            model = model,
            speechMs = det.speechMs,
            timings = Timings(det.vadTookMs, det.detectTookMs, loadMs, decodeMs, total),
        )
    }

    /** A reading by the model of `language` whatever tinylid chose (the bench's dual-decoding check): text, load ms, decode ms. */
    fun readWith(pcm: FloatArray, language: String): Triple<String, Long, Long> {
        val loadMs = engine.ensureModel(language)
        val t = System.nanoTime()
        val text = TextRules.polish(engine.read(pcm, language))
        return Triple(text, loadMs, (System.nanoTime() - t) / 1_000_000)
    }

    val loadedLanguage: String? get() = engine.loadedLanguage

    fun release() = engine.release()

    private companion object {
        val RETRY_GATES = setOf("empty", "no-words")
    }
}
