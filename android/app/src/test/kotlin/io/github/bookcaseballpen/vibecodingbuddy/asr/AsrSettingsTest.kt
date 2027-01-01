package io.github.bookcaseballpen.vibecodingbuddy.asr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AsrSettingsTest {
    @Test
    fun defaultIsTwoThreadsPinnedToTheBigCores() {
        val s = AsrSettings()
        assertEquals(2, s.threads)
        assertTrue(s.pinBigCores)
    }

    @Test
    fun threadsAreKeptInRange() {
        assertEquals(1, AsrSettings(threads = 0).sanitized().threads)
        assertEquals(1, AsrSettings(threads = -3).sanitized().threads)
        assertEquals(8, AsrSettings(threads = 99).sanitized().threads)
        assertEquals(4, AsrSettings(threads = 4, pinBigCores = false).sanitized().threads)
    }
}
