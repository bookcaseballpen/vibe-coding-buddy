package io.github.bookcaseballpen.vibecodingbuddy.asr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeechRulesTest {
    @Test
    fun joinsChineseWithoutSpacesAndEnglishWithSpaces() {
        val pieces = listOf(
            """[{"text":"帮","start":0.1,"end":0.2},{"text":"我","start":0.2,"end":0.3,"join":true}]""",
            """[{"text":"打开","start":0.3,"end":0.5,"join":true},{"text":"Chrome","start":0.6,"end":0.9}]""",
            "not json",
            """[{"text":"","start":1,"end":1},{"text":"搜","start":1.0,"end":1.1,"join":false}]""",
        )
        assertEquals("帮我打开 Chrome 搜", SpeechRules.joinPieces(pieces))
        assertEquals("", SpeechRules.joinPieces(emptyList()))
    }

    @Test
    fun joinsPiecesFromTheNativeBufferLines() {
        // The JNI side returns every piece followed by '\n'; the last split element is empty.
        val buffer = """[{"text":"Open","start":0,"end":1},{"text":"the","start":1,"end":2}]""" + "\n" +
            """[{"text":"terminal","start":2,"end":3}]""" + "\n"
        assertEquals("Open the terminal", SpeechRules.joinPieces(buffer.split('\n')))
    }

    @Test
    fun aWordWithoutJoinGetsASpaceEvenAfterChinese() {
        val pieces = listOf("""[{"text":"用","start":0,"end":1},{"text":"Type","start":1,"end":2},{"text":"script","start":2,"end":3}]""")
        assertEquals("用 Type script", SpeechRules.joinPieces(pieces))
    }

    @Test
    fun codeForPrefersExactThenSimplifiedVariant() {
        assertEquals("zh-Hans", SpeechRules.codeFor(listOf("zh-Hant", "zh-Hans"), "zh"))
        assertEquals("en", SpeechRules.codeFor(listOf("ru", "EN", "en"), "en").let { it?.lowercase() })
        assertNull(SpeechRules.codeFor(listOf("zh-Hant"), "zh"))
        assertEquals("en", SpeechRules.model("en"))
        assertEquals("zh", SpeechRules.model("ru"))
        assertEquals("zh", SpeechRules.model(null))
    }

    @Test
    fun gateStopsSilencePunctuationAndEmptyReadings() {
        assertEquals("no-speech", SpeechRules.gate(0, null))
        assertEquals("no-speech", SpeechRules.gate(249, "好的"))
        assertEquals("empty", SpeechRules.gate(800, ""))
        assertEquals("empty", SpeechRules.gate(800, "  "))
        assertEquals("no-words", SpeechRules.gate(800, "。 ,"))
        assertEquals("no-words", SpeechRules.gate(800, "…"))
        assertNull(SpeechRules.gate(250, "好的"))
        assertNull(SpeechRules.gate(250, "3"))
    }

    @Test
    fun pinnedSettingsMatchThePlan() {
        assertEquals(4, SpeechRules.BEAM)
        assertEquals(250, SpeechRules.MIN_SPEECH_MS)
        assertEquals(16_000, SpeechRules.SAMPLE_RATE)
    }
}
