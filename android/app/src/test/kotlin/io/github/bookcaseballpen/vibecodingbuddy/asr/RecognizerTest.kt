package io.github.bookcaseballpen.vibecodingbuddy.asr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pipeline rules over a fake engine (no library): which model loads, what is blocked, what is marked. */
class RecognizerTest {
    private class FakeEngine(
        var detection: Detection,
        var reading: String = "",
    ) : AsrEngine {
        override var loadedLanguage: String? = null
        var readings: Map<String, String> = emptyMap() // per model; `reading` for any other
        val loads = mutableListOf<String>()
        val reads = mutableListOf<String>()
        var released = false
        val threads = mutableSetOf<Thread>()

        override fun detect(pcm: FloatArray): Detection {
            threads += Thread.currentThread()
            return detection
        }

        override fun ensureModel(language: String): Long {
            threads += Thread.currentThread()
            if (loadedLanguage == language) return 0
            loadedLanguage = language // the other one is freed by this
            loads += language
            return 7
        }

        override fun read(pcm: FloatArray, language: String): String {
            threads += Thread.currentThread()
            check(loadedLanguage == language) { "$language not loaded" }
            reads += language
            return readings[language] ?: reading
        }

        override fun release() {
            released = true
            loadedLanguage = null
        }
    }

    private fun det(lang: String?, p: Float = 0.9f, speechMs: Int = 2000) = Detection(speechMs, lang, p, 3, 4)
    private val pcm = FloatArray(16000)

    @Test
    fun englishLoadsOnlyTheEnglishModel() {
        val engine = FakeEngine(det("en"), "Open the terminal.")
        val r = Recognizer(engine).recognize(pcm)
        assertEquals("Open the terminal.", r.text)
        assertNull(r.blocked)
        assertEquals("en", r.model)
        assertEquals(listOf("en"), engine.loads)
        assertEquals(listOf("en"), engine.reads)
        assertEquals(7L, r.timings.loadMs)
        assertEquals(3L, r.timings.vadMs)
        assertEquals(4L, r.timings.detectMs)
    }

    @Test
    fun anyOtherSpeechGoesToTheChineseModel() {
        val engine = FakeEngine(det("zh"), "把文件保存到桌面上。")
        val r = Recognizer(engine).recognize(pcm)
        assertEquals("zh", r.model)
        assertEquals(listOf("zh"), engine.loads)
        assertEquals("把文件保存到桌面上。", r.text)
    }

    @Test
    fun aLanguageChangeReplacesTheModelAndASecondClipOfTheSameLanguageLoadsNothing() {
        val engine = FakeEngine(det("zh"), "好的")
        val rec = Recognizer(engine)
        assertEquals(7L, rec.recognize(pcm).timings.loadMs)
        assertEquals(0L, rec.recognize(pcm).timings.loadMs)
        engine.detection = det("en")
        engine.reading = "Yes"
        assertEquals(7L, rec.recognize(pcm).timings.loadMs)
        assertEquals("en", rec.loadedLanguage)
        assertEquals(listOf("zh", "en"), engine.loads)
    }

    @Test
    fun noSpeechBlocksBeforeAnyModelLoads() {
        val engine = FakeEngine(det(null, 0f, speechMs = 0))
        val r = Recognizer(engine).recognize(pcm)
        assertEquals("no-speech", r.blocked)
        assertNull(r.text)
        assertNull(r.model)
        assertTrue(engine.loads.isEmpty())
        assertTrue(engine.reads.isEmpty())
    }

    @Test
    fun underTheMinimumSpeechBlocksEvenWithALanguage() {
        val engine = FakeEngine(det("en", speechMs = 249), "ok")
        val r = Recognizer(engine).recognize(pcm)
        assertEquals("no-speech", r.blocked)
        assertTrue(engine.reads.isEmpty())
        val edge = FakeEngine(det("en", speechMs = 250), "ok")
        assertEquals("ok", Recognizer(edge).recognize(pcm).text)
    }

    @Test
    fun punctuationOnlyAndEmptyReadingsAreBlocked() {
        val cases = mapOf("。" to "no-words", "..." to "no-words", "，， ！" to "no-words", "" to "empty", "  " to "empty")
        for ((reading, reason) in cases) {
            val r = Recognizer(FakeEngine(det("zh"), reading)).recognize(pcm)
            assertEquals("reading '$reading'", reason, r.blocked)
            assertNull(r.text)
            assertEquals("zh", r.model) // it did read; it is the result that is blocked
        }
    }

    @Test
    fun anEmptyEnglishReadingIsReadOnceMoreByTheChineseModel() {
        // mix-07 on the phone: tinylid said en (0.72), the English model read nothing, the Chinese model read it.
        val engine = FakeEngine(det("en", p = 0.72f)).apply {
            readings = mapOf("en" to "", "zh" to "把 get commit the message 改成 fix login bug。")
        }
        val r = Recognizer(engine).recognize(pcm)
        assertEquals("把 get commit the message 改成 fix login bug。", r.text)
        assertNull(r.blocked)
        assertTrue(r.fallback)
        assertEquals("zh", r.model)
        assertEquals("en", r.language) // what tinylid chose stays visible
        assertEquals(listOf("en", "zh"), engine.loads)
        assertEquals(listOf("en", "zh"), engine.reads)
        assertEquals(14L, r.timings.loadMs) // both loads are in the time
        assertEquals("zh", engine.loadedLanguage) // one model at a time, the English one was replaced
    }

    @Test
    fun aWordlessEnglishReadingFallsBackToo() {
        val engine = FakeEngine(det("en")).apply { readings = mapOf("en" to "...", "zh" to "好的") }
        val r = Recognizer(engine).recognize(pcm)
        assertEquals("好的", r.text)
        assertTrue(r.fallback)
    }

    @Test
    fun whenBothModelsReadNothingItStaysBlocked() {
        val engine = FakeEngine(det("en"), "")
        val r = Recognizer(engine).recognize(pcm)
        assertTrue(r.fallback)
        assertEquals("empty", r.blocked)
        assertNull(r.text)
    }

    @Test
    fun noFallbackWhenTheEnglishReadingIsFineOrChineseIsEmpty() {
        val fine = FakeEngine(det("en"), "Run it again.")
        val r = Recognizer(fine).recognize(pcm)
        assertFalse(r.fallback)
        assertEquals(listOf("en"), fine.reads)
        val zh = FakeEngine(det("zh"), "")
        val rz = Recognizer(zh).recognize(pcm)
        assertFalse(rz.fallback)
        assertEquals("empty", rz.blocked)
        assertEquals(listOf("zh"), zh.reads)
    }

    @Test
    fun aDigitCountsAsAWord() {
        assertEquals("3", Recognizer(FakeEngine(det("zh"), "3")).recognize(pcm).text)
    }

    @Test
    fun theReadingIsPolished() {
        val r = Recognizer(FakeEngine(det("zh"), "用 Type script 重写这个 function。")).recognize(pcm)
        assertEquals("用 TypeScript 重写这个 function。", r.text)
    }

    @Test
    fun lowConfidenceIsMarkedBelowTheThresholdOnly() {
        val low = Recognizer(FakeEngine(det("en", p = 0.23f), "Add a comment."), lowConfidenceBelow = 0.5f).recognize(pcm)
        assertTrue(low.lowConfidence)
        assertEquals("Add a comment.", low.text) // marked, still read by the chosen model
        assertEquals(0.23f, low.probability, 0f)
        assertFalse(Recognizer(FakeEngine(det("en", p = 0.5f), "x"), 0.5f).recognize(pcm).lowConfidence)
        assertFalse(Recognizer(FakeEngine(det(null, p = 0f, speechMs = 0)), 0.5f).recognize(pcm).lowConfidence) // no choice made
    }

    @Test
    fun readWithUsesTheGivenModelWhateverWasChosen() {
        val engine = FakeEngine(det("zh"), "Type script")
        val (text, loadMs, _) = Recognizer(engine).readWith(pcm, "en")
        assertEquals("TypeScript", text)
        assertEquals(7L, loadMs)
        assertEquals(listOf("en"), engine.reads)
    }

    @Test
    fun theWorkerRunsEveryCallOnOneThreadAndFreesOnIt() {
        val engine = FakeEngine(det("en"), "Hello")
        val worker = AsrWorker.create { engine }
        val caller = Thread.currentThread()
        worker.recognize(pcm)
        worker.recognize(pcm)
        Thread { worker.recognize(pcm) }.apply { start(); join() } // from another thread too
        worker.close()
        worker.close() // twice is fine
        assertTrue(engine.released)
        assertEquals(1, engine.threads.size)
        assertFalse(engine.threads.contains(caller))
        assertEquals("tinyasr", engine.threads.single().name)
    }

    @Test
    fun theWorkerRethrowsWhatTheEngineThrows() {
        val engine = object : AsrEngine by FakeEngine(det("en"), "") {
            override fun detect(pcm: FloatArray): Detection = throw AsrException(AsrError.DECODE, "boom")
        }
        val worker = AsrWorker.create { engine }
        val e = assertThrows(AsrException::class.java) { worker.recognize(pcm) }
        assertSame(AsrError.DECODE, e.error)
        worker.close()
        assertThrows(AsrException::class.java) { AsrWorker.create { throw AsrException(AsrError.LIBRARY, "no .so") } }
    }
}
