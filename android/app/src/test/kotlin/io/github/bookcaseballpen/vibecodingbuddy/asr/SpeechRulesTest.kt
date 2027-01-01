package io.github.bookcaseballpen.vibecodingbuddy.asr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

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
    fun codeForPrefersExactThenSimplifiedVariant() {
        assertEquals("zh-Hans", SpeechRules.codeFor(listOf("zh-Hant", "zh-Hans"), "zh"))
        assertEquals("en", SpeechRules.codeFor(listOf("ru", "EN", "en"), "en").let { it?.lowercase() })
        assertNull(SpeechRules.codeFor(listOf("zh-Hant"), "zh"))
        assertEquals("en", SpeechRules.model("en"))
        assertEquals("zh", SpeechRules.model("ru"))
        assertEquals("zh", SpeechRules.model(null))
    }

    @Test
    fun gateStopsSilenceAndPunctuation() {
        assertEquals("no-speech", SpeechRules.gate(0, null))
        assertEquals("no-speech", SpeechRules.gate(249, "好的"))
        assertEquals("no-words", SpeechRules.gate(800, "。 ,"))
        assertNull(SpeechRules.gate(250, "好的"))
    }

    @Test
    fun scoresChineseByCharacterAndEnglishByWord() {
        assertEquals(listOf("打", "开", "vs", "code"), TextScore.tokens("打开 VS Code！"))
        assertEquals(0.0, TextScore.errorRate("打开记事本。", "打开记事本"), 1e-9)
        assertEquals(0.2, TextScore.errorRate("打开记事本", "打开计事本"), 1e-9)
        assertEquals(0.25, TextScore.errorRate("Open the terminal now.", "open a terminal now"), 1e-9)
        assertEquals(1.0, TextScore.errorRate("Stop", ""), 1e-9)
        assertEquals(0.0, TextScore.errorRate("", ""), 1e-9)
        assertEquals(2, TextScore.distance(listOf("a", "b", "c"), listOf("b", "c", "d")))
    }

    @Test
    fun readsPcm16MonoWavAndRefusesOthers() {
        val pcm = shortArrayOf(0, 16384, -32768, 32767)
        val f = Wav.samples(wav(16000, 1, pcm, extraChunk = true))
        assertEquals(4, f.size)
        assertEquals(0.5f, f[1], 1e-6f)
        assertEquals(-1f, f[2], 1e-6f)
        assertThrows(Wav.FormatException::class.java) { Wav.samples(wav(44100, 1, pcm)) }
        assertThrows(Wav.FormatException::class.java) { Wav.samples(wav(16000, 2, pcm)) }
        assertThrows(Wav.FormatException::class.java) { Wav.samples(ByteArray(10)) }
    }

    private fun wav(rate: Int, channels: Int, pcm: ShortArray, extraChunk: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        fun le(n: Int, bytes: Int) = ByteBuffer.allocate(bytes).order(ByteOrder.LITTLE_ENDIAN).apply {
            if (bytes == 2) putShort(n.toShort()) else putInt(n)
        }.array()
        val data = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply { pcm.forEach { putShort(it) } }.array()
        out.write("RIFF".toByteArray()); out.write(le(0, 4)); out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray()); out.write(le(16, 4)); out.write(le(1, 2)); out.write(le(channels, 2))
        out.write(le(rate, 4)); out.write(le(rate * 2 * channels, 4)); out.write(le(2 * channels, 2)); out.write(le(16, 2))
        if (extraChunk) { out.write("LIST".toByteArray()); out.write(le(3, 4)); out.write(byteArrayOf(1, 2, 3, 0)) }
        out.write("data".toByteArray()); out.write(le(data.size, 4)); out.write(data)
        return out.toByteArray()
    }
}
