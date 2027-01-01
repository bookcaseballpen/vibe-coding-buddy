package io.github.bookcaseballpen.vibecodingbuddy.asr

import android.content.Context

/**
 * How the recognizer runs. `threads` 2 pinned to the big cores is the measured best on the Mi 11 Lite (two big cores;
 * four threads pulled in the little cores and were 18-47% slower, docs/benchmarks/2027-01-mi11lite.md).
 */
data class AsrSettings(val threads: Int = DEFAULT_THREADS, val pinBigCores: Boolean = true) {
    /** The same with `threads` forced into 1..[MAX_THREADS]. */
    fun sanitized() = copy(threads = threads.coerceIn(1, MAX_THREADS))

    companion object {
        const val DEFAULT_THREADS = 2
        const val MAX_THREADS = 8
    }
}

/** [AsrSettings] kept in the app's private preferences (a setting, not a build constant). */
class AsrSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("asr", Context.MODE_PRIVATE)

    fun load(): AsrSettings = AsrSettings(
        threads = prefs.getInt(KEY_THREADS, AsrSettings.DEFAULT_THREADS),
        pinBigCores = prefs.getBoolean(KEY_PIN, true),
    ).sanitized()

    fun save(settings: AsrSettings) {
        val s = settings.sanitized()
        prefs.edit().putInt(KEY_THREADS, s.threads).putBoolean(KEY_PIN, s.pinBigCores).apply()
    }

    private companion object {
        const val KEY_THREADS = "threads"
        const val KEY_PIN = "pin_big_cores"
    }
}
