package io.github.bookcaseballpen.vibecodingbuddy

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import io.github.bookcaseballpen.vibecodingbuddy.asr.AsrBench

/**
 * For now the app is the TinyASR debug screen (task F-3): it runs [AsrBench] over clips pushed with adb and shows
 * each reading. Start it from adb with `--es bench 2b,4` (thread settings), `--ei loop 20` (the temperature run) and
 * `--ez hold true` (keep the models loaded afterwards, for `dumpsys meminfo`), or with the button.
 */
class MainActivity : ComponentActivity() {
    private val lines = mutableStateListOf<String>()
    private val running = mutableStateOf(false)
    private lateinit var bench: AsrBench
    private var worker: Thread? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        bench = AsrBench(applicationContext) { line -> runOnUiThread { lines.add(BenchText.summary(line)) } }
        setContent {
            BenchScreen(
                clips = bench.clips().size,
                running = running.value,
                lines = lines,
                onRun = { start(DEFAULT_CONFIGS, loop = 0, hold = false) },
            )
        }
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        val configs = intent?.getStringExtra(EXTRA_BENCH) ?: return
        start(configs, intent.getIntExtra(EXTRA_LOOP, 0), intent.getBooleanExtra(EXTRA_HOLD, false))
    }

    private fun start(configs: String, loop: Int, hold: Boolean) {
        if (running.value) return
        val parsed = configs.split(',').mapNotNull { AsrBench.Config.parse(it) }.ifEmpty { return }
        running.value = true
        lines.clear()
        // One thread makes every TinyASR call of a run (the library's threads start from it and keep its affinity).
        worker = Thread({
            try {
                bench.run(parsed, loop, hold, if (loop > 0) "loop" else "bench")
            } finally {
                runOnUiThread { running.value = false }
            }
        }, "tinyasr").also { it.start() }
    }

    override fun onDestroy() {
        // A run under way finishes on its own thread; held models are freed with the process when it ends.
        if (worker?.isAlive != true) bench.releaseHeld()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_BENCH = "bench"
        const val EXTRA_LOOP = "loop"
        const val EXTRA_HOLD = "hold"
        const val DEFAULT_CONFIGS = "2b,4"
    }
}
