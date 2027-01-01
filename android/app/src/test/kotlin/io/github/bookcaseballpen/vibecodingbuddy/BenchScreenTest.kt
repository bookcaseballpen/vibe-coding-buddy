package io.github.bookcaseballpen.vibecodingbuddy

import io.github.bookcaseballpen.vibecodingbuddy.asr.AsrBench
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BenchScreenTest {
    @Test
    fun loadsTheComposablesFile() {
        // Class loading catches a broken composable class (e.g. an illegal method name) before the device does.
        Class.forName("io.github.bookcaseballpen.vibecodingbuddy.BenchScreenKt")
    }

    @Test
    fun summarizesBenchEvents() {
        val clip = """{"type":"clip","config":"2b","clip":"zh-01.wav","lang":"zh","totalMs":410,"audioMs":3000,"text":"打开记事本","gate":""}"""
        assertEquals("[2b] zh-01.wav zh 410 ms / 3000 ms · 打开记事本", BenchText.summary(clip))
        val gated = """{"type":"clip","config":"4","clip":"noise.wav","lang":"","totalMs":20,"audioMs":3000,"text":"","gate":"no-speech"}"""
        assertTrue(BenchText.summary(gated).endsWith("（no-speech）"))
        assertEquals("raw", BenchText.summary("raw"))
    }

    @Test
    fun parsesThreadConfigs() {
        assertEquals(AsrBench.Config(2, true), AsrBench.Config.parse("2b"))
        assertEquals(AsrBench.Config(4, false), AsrBench.Config.parse(" 4 "))
        assertNull(AsrBench.Config.parse("0"))
        assertNull(AsrBench.Config.parse("x"))
        assertEquals("2b", AsrBench.Config(2, true).toString())
    }
}
