package io.github.bookcaseballpen.vibecodingbuddy.asr

/**
 * Rough error rates for the benchmark (docs/benchmarks): text is cut into tokens, each Han character one token and
 * each run of Latin letters, digits or apostrophes one lower-case word; punctuation and spaces are dropped. On Chinese
 * text that is the character error rate (CER), on English the word error rate (WER), on mixed text a mixed rate.
 */
object TextScore {
    fun tokens(text: String): List<String> {
        val out = mutableListOf<String>()
        val word = StringBuilder()
        fun flush() {
            if (word.isNotEmpty()) out.add(word.toString().lowercase())
            word.clear()
        }
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            when {
                Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN -> {
                    flush()
                    out.add(String(Character.toChars(cp)))
                }
                Character.isLetterOrDigit(cp) || cp == '\''.code -> word.appendCodePoint(cp)
                else -> flush()
            }
            i += Character.charCount(cp)
        }
        flush()
        return out
    }

    /** Levenshtein distance over tokens (substitutions, insertions and deletions each cost 1). */
    fun distance(ref: List<String>, hyp: List<String>): Int {
        var prev = IntArray(hyp.size + 1) { it }
        for (i in 1..ref.size) {
            val cur = IntArray(hyp.size + 1)
            cur[0] = i
            for (j in 1..hyp.size) {
                val sub = prev[j - 1] + if (ref[i - 1] == hyp[j - 1]) 0 else 1
                cur[j] = minOf(sub, prev[j] + 1, cur[j - 1] + 1)
            }
            prev = cur
        }
        return prev[hyp.size]
    }

    /** Errors over reference tokens (can exceed 1 with many insertions); 0 for two empty texts. */
    fun errorRate(reference: String, hypothesis: String): Double {
        val ref = tokens(reference)
        val hyp = tokens(hypothesis)
        if (ref.isEmpty()) return if (hyp.isEmpty()) 0.0 else 1.0
        return distance(ref, hyp).toDouble() / ref.size
    }
}
