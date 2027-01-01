package io.github.bookcaseballpen.vibecodingbuddy.asr

import org.json.JSONArray

/**
 * The rules around a reading that don't need the library (the desktop helper's, docs/plan.md section 3): tinylid
 * picks Chinese or English, that one model reads the whole recording with beam 4, the pieces are joined by their
 * `join` marks, and a reading with too little speech or no letter or digit is not sent.
 */
object SpeechRules {
    /** Beam width of the whole-file pass. TinyASR's default (0) is 4 at the pinned commit; it is passed explicitly. */
    const val BEAM = 4

    /** Less speech than this (Silero VAD's, padding included) isn't somebody speaking (the desktop's MinSpeechMs). */
    const val MIN_SPEECH_MS = 250

    /**
     * A language choice with a probability under this is marked low-confidence (Recognition.lowConfidence). It only
     * marks: no second decoding is tried (docs/benchmarks/2027-01-mi11lite.md explains the measurement and decision).
     */
    const val LOW_CONFIDENCE = 0.5f

    const val SAMPLE_RATE = 16_000

    /** The model's code for a language: `language` itself, else its first variant ("zh-Hans" for "zh", never Hant). */
    fun codeFor(codes: List<String>, language: String): String? =
        codes.firstOrNull { it.equals(language, ignoreCase = true) }
            ?: codes.firstOrNull {
                it.startsWith("$language-", ignoreCase = true) &&
                    !(language == "zh" && it.contains("Hant", ignoreCase = true))
            }

    /** The model that reads a detected language: English for English, Chinese for anything else. */
    fun model(detected: String?): String = if (detected == "en") "en" else "zh"

    /**
     * The words of tinyasr_file_next's JSON arrays ([{"text","start","end","join"?}]) as one line: a space before each
     * word but the first, none before a word marked join (Chinese characters).
     */
    fun joinPieces(pieces: List<String>): String {
        val sb = StringBuilder()
        for (json in pieces) {
            val words = runCatching { JSONArray(json) }.getOrNull() ?: continue
            for (i in 0 until words.length()) {
                val w = words.optJSONObject(i) ?: continue
                val text = w.optString("text", "")
                if (text.isEmpty()) continue
                if (sb.isNotEmpty() && !w.optBoolean("join", false)) sb.append(' ')
                sb.append(text)
            }
        }
        return sb.toString().trim()
    }

    /**
     * Why a reading is not sent: "no-speech" (VAD heard under [MIN_SPEECH_MS], or nothing was read), "empty" (the
     * reading is blank), "no-words" (punctuation or symbols only, no letter or digit), or null when it is sent.
     */
    fun gate(speechMs: Int, text: String?): String? = when {
        speechMs < MIN_SPEECH_MS || text == null -> "no-speech"
        text.isBlank() -> "empty"
        text.none { it.isLetterOrDigit() } -> "no-words"
        else -> null
    }
}
