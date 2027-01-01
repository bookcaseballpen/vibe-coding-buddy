package io.github.bookcaseballpen.vibecodingbuddy

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import io.github.bookcaseballpen.vibecodingbuddy.asr.AsrBench
import io.github.bookcaseballpen.vibecodingbuddy.asr.AsrSettingsStore

/**
 * For now the app is the TinyASR debug screen (tasks F-3, F-4): it runs [AsrBench] over clips pushed with adb and
 * shows each reading. Start it from adb with `--es bench 2b,4` (thread settings), `--ei loop 20` (the temperature
 * run), `--ez hold true` (keep the models loaded afterwards, for `dumpsys meminfo`), `--ez dual true` (also read
 * every clip with both models), `--ez shuffle true` (clips in a fixed shuffled order) and `--ei switches 6` (time
 * model switches), or with the button (the default 2 threads, pinned to the big cores).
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
                onRun = {
                    val s = AsrSettingsStore(applicationContext).load()
                    start(AsrBench.Config(s.threads, s.pinBigCores).toString(), AsrBench.Options())
                },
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
        val options = AsrBench.Options(
            loop = intent.getIntExtra(EXTRA_LOOP, 0),
            hold = intent.getBooleanExtra(EXTRA_HOLD, false),
            dual = intent.getBooleanExtra(EXTRA_DUAL, false),
            shuffle = intent.getBooleanExtra(EXTRA_SHUFFLE, false),
            switches = intent.getIntExtra(EXTRA_SWITCHES, 0),
        )
        start(configs, options)
    }

    private fun start(configs: String, options: AsrBench.Options) {
        if (running.value) return
        val parsed = configs.split(',').mapNotNull { AsrBench.Config.parse(it) }.ifEmpty { return }
        running.value = true
        lines.clear()
        // The bench thread only waits: AsrWorker runs every TinyASR call on its own pinned thread.
        worker = Thread({
            try {
                bench.run(parsed, options, if (options.loop > 0) "loop" else "bench")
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
        const val EXTRA_DUAL = "dual"
        const val EXTRA_SHUFFLE = "shuffle"
        const val EXTRA_SWITCHES = "switches"
    }
}
