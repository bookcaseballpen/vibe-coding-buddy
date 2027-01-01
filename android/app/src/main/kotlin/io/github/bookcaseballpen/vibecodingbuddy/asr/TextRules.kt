package io.github.bookcaseballpen.vibecodingbuddy.asr

/**
 * The small, fixed fix-ups applied to a joined reading (docs/benchmarks/2027-01-mi11lite.md and docs/plan.md step 04).
 * Only rules for a mistake seen on the phone that is plainly the same word; no dictionary of guesses.
 *
 * 1. Compound tech names the model splits or lower-cases ("Type script") are written in their usual form.
 * 2. Digits: Chinese text uses Arabic digits, as the model writes quantities and times ("3点", "第2个"); it is the
 *    one writing kept, so nothing turns an Arabic digit into a numeral character, and numerals inside words (一下,
 *    第一, 两个, 三十) stay. Only a run of three or more digit-by-digit numeral characters (二零二七, 一二七) is a
 *    number read out digit by digit and becomes digits; a run followed by 十 百 千 万 亿 is a quantity and stays.
 */
object TextRules {
    private val compounds: List<Pair<Regex, String>> = listOf(
        "TypeScript" to "type ?script",
        "JavaScript" to "java ?script",
        "GitHub" to "git ?hub",
    ).map { (word, pattern) -> Regex("(?<![A-Za-z])$pattern(?![A-Za-z])", RegexOption.IGNORE_CASE) to word }

    private const val NUMERALS = "零〇一二三四五六七八九"
    // Possessive, so a run followed by 十 isn't cut short to a shorter one that then passes the check.
    private val digitRun = Regex("(?<![$NUMERALS])[$NUMERALS]{3,}+(?![十百千万亿])")

    fun polish(text: String): String = digitRuns(compoundNames(text))

    fun compoundNames(text: String): String = compounds.fold(text) { acc, (re, word) -> re.replace(acc, word) }

    fun digitRuns(text: String): String = digitRun.replace(text) { m ->
        m.value.map { c -> if (c == '〇') '0' else "零一二三四五六七八九".indexOf(c).toString()[0] }.joinToString("")
    }
}
