package io.github.bookcaseballpen.vibecodingbuddy.asr

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Random

/**
 * The debug benchmark (tasks F-3 and F-4, docs/benchmarks): fixed 16 kHz WAV clips in files/bench/clips (each
 * `name.wav` with its reference text in `name.txt`, pushed with adb, never in the APK), the models in files/models.
 * For each thread setting it opens [AsrWorker] (the first time twice: cold, then warm) and runs every clip through
 * [Recognizer], the pipeline the app uses: VAD, tinylid between zh and en, only the chosen model loaded, whole-clip
 * beam 4, joining, fix-ups, gate. Optionally it then reads every clip with both models (`dual`, to see whether a
 * low-confidence choice was wrong and what a second reading would win) and times model switches. Every event is one
 * JSON line in files/bench/out and in logcat (tag VcbAsr). Clip texts are fixed test sentences, no user speech.
 */
class AsrBench(private val context: Context, private val report: (String) -> Unit) {
    /** `2b`: 2 threads, calling thread pinned to the big cores; `4`: 4 threads on every core. */
    data class Config(val threads: Int, val pinBig: Boolean) {
        override fun toString() = "$threads${if (pinBig) "b" else ""}"

        fun settings() = AsrSettings(threads, pinBig)

        companion object {
            fun parse(s: String): Config? {
                val t = s.trim()
                val n = t.removeSuffix("b").toIntOrNull() ?: return null
                return if (n in 1..AsrSettings.MAX_THREADS) Config(n, t.endsWith("b")) else null
            }
        }
    }

    /** What to run besides the plain pass over the clips; see [run]. */
    data class Options(
        val loop: Int = 0,
        val hold: Boolean = false,
        val dual: Boolean = false,
        val shuffle: Boolean = false,
        val switches: Int = 0,
    )

    val modelsDir = File(context.filesDir, "models")
    val clipsDir = File(context.filesDir, "bench/clips")
    private val outDir = File(context.filesDir, "bench/out")

    /** The worker kept after a run with `hold`, models loaded, for `dumpsys meminfo`; freed by [releaseHeld]. */
    private var held: AsrWorker? = null

    fun clips(): List<File> = clipsDir.listFiles { f -> f.name.endsWith(".wav") }?.sortedBy { it.name } ?: emptyList()

    /**
     * Runs the benchmark on the calling thread (which only waits: TinyASR runs on the worker's thread). `loop` > 0
     * runs that many readings cycling over the clips with the first config only (the temperature run) instead of each
     * clip once per config. `shuffle` reads the clips in a fixed pseudo-random order (so the language changes often).
     * `dual` adds, after the pass, a reading of every clip by each model. `switches` > 0 then loads the two models
     * alternately that many times and times each load.
     */
    fun run(configs: List<Config>, options: Options, label: String) {
        releaseHeld()
        outDir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val out = File(outDir, "$label-$stamp.jsonl")
        fun emit(o: JSONObject) {
            val line = o.toString()
            out.appendText(line + "\n")
            Log.i(TAG, line)
            report(line)
        }
        var clips = clips()
        if (options.shuffle) clips = clips.shuffled(Random(SHUFFLE_SEED))
        emit(event("start").put("label", label).put("configs", configs.joinToString(",")).put("loop", options.loop)
            .put("clips", clips.size).put("dual", options.dual).put("shuffle", options.shuffle)
            .put("batteryTempC", batteryTempC()).put("vmHwmKb", procStatusKb("VmHWM")))
        try {
            val runConfigs = if (options.loop > 0) configs.take(1) else configs
            for ((index, config) in runConfigs.withIndex()) {
                var worker = open(config, if (index == 0) "cold" else "warm", ::emit)
                if (index == 0) {
                    worker.close()
                    worker = open(config, "warm", ::emit)
                }
                try {
                    val order = if (options.loop > 0) List(options.loop) { clips[it % clips.size] } else clips
                    for ((i, clip) in order.withIndex()) emit(readClip(worker, clip, config, i))
                    emit(event("config-done").put("config", config.toString()).put("vmHwmKb", procStatusKb("VmHWM"))
                        .put("vmRssKb", procStatusKb("VmRSS")).put("batteryTempC", batteryTempC()))
                    if (options.dual && options.loop == 0) dualPass(worker, clips, config, ::emit)
                    if (options.switches > 0 && options.loop == 0) switchPass(worker, config, options.switches, ::emit)
                } finally {
                    if (options.hold && index == runConfigs.lastIndex) held = worker else worker.close()
                }
            }
        } catch (e: Exception) {
            emit(event("error").put("message", e.message ?: e.toString()))
        }
        emit(event("end").put("batteryTempC", batteryTempC()).put("vmHwmKb", procStatusKb("VmHWM"))
            .put("vmRssKb", procStatusKb("VmRSS")).put("held", held != null).put("file", out.name))
    }

    fun releaseHeld() {
        held?.close()
        held = null
    }

    private fun open(config: Config, kind: String, emit: (JSONObject) -> Unit): AsrWorker {
        val worker = AsrWorker.open(modelsDir, config.settings())
        emit(event("load").put("config", config.toString()).put("kind", kind).put("lidMs", worker.lidLoadMs)
            .put("vmRssKb", procStatusKb("VmRSS")))
        return worker
    }

    private fun readClip(worker: AsrWorker, clip: File, config: Config, index: Int): JSONObject {
        val pcm = Wav.samples(clip.readBytes())
        val audioMs = pcm.size * 1000L / SpeechRules.SAMPLE_RATE
        val reference = referenceOf(clip)
        val r = worker.recognize(pcm)
        val t = r.timings
        return event("clip").put("config", config.toString()).put("i", index).put("clip", clip.name)
            .put("audioMs", audioMs).put("speechMs", r.speechMs).put("lang", r.language ?: "")
            .put("p", r.probability.toDouble()).put("low", r.lowConfidence).put("fallback", r.fallback).put("model", r.model ?: "")
            .put("vadMs", t.vadMs).put("lidMs", t.detectMs).put("loadMs", t.loadMs).put("decodeMs", t.decodeMs)
            .put("totalMs", t.totalMs).put("rtf", if (audioMs > 0) t.totalMs.toDouble() / audioMs else 0.0)
            .put("gate", r.blocked ?: "").put("text", r.text ?: "").put("ref", reference)
            .put("err", if (reference.isEmpty()) JSONObject.NULL else TextScore.errorRate(reference, r.text ?: ""))
            .put("vmRssKb", procStatusKb("VmRSS")).put("batteryTempC", batteryTempC())
    }

    /** Every clip read by the zh model, then by the en model (so each is loaded once), whatever tinylid chose. */
    private fun dualPass(worker: AsrWorker, clips: List<File>, config: Config, emit: (JSONObject) -> Unit) {
        for (language in listOf("zh", "en")) {
            for (clip in clips) {
                val pcm = Wav.samples(clip.readBytes())
                val (text, loadMs, decodeMs) = worker.call { it.readWith(pcm, language) }
                val reference = referenceOf(clip)
                emit(event("dual").put("config", config.toString()).put("clip", clip.name).put("model", language)
                    .put("loadMs", loadMs).put("decodeMs", decodeMs).put("text", text).put("ref", reference)
                    .put("err", if (reference.isEmpty()) JSONObject.NULL else TextScore.errorRate(reference, text)))
            }
        }
    }

    /** Loads zh and en alternately `count` times: what replacing the one loaded model costs, and the memory after. */
    private fun switchPass(worker: AsrWorker, config: Config, count: Int, emit: (JSONObject) -> Unit) {
        for (i in 0 until count) {
            // Always the model that is not loaded now, so every pass really replaces one.
            val language = worker.call { if (it.loadedLanguage == "zh") "en" else "zh" }
            val (_, loadMs, _) = worker.call { it.readWith(ShortSilence, language) }
            emit(event("switch").put("config", config.toString()).put("i", i).put("to", language).put("ms", loadMs)
                .put("vmRssKb", procStatusKb("VmRSS")).put("vmHwmKb", procStatusKb("VmHWM")))
        }
    }

    private fun referenceOf(clip: File): String =
        File(clip.path.removeSuffix(".wav") + ".txt").takeIf { it.isFile }?.readText()?.trim() ?: ""

    private fun event(type: String) = JSONObject().put("type", type).put("t", System.currentTimeMillis())

    private fun batteryTempC(): Double {
        val intent: Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        return if (tenths == Int.MIN_VALUE) -1.0 else tenths / 10.0 // JSON has no NaN
    }

    companion object {
        const val TAG = "VcbAsr"
        const val SHUFFLE_SEED = 42L

        /** 0.1 s of silence: what the switch pass reads, so the timed part is the model load plus a trivial decode. */
        private val ShortSilence = FloatArray(1600)

        /** A field of /proc/self/status in kB (VmHWM: the process's peak resident memory), -1 when unreadable. */
        fun procStatusKb(field: String): Long = runCatching {
            File("/proc/self/status").readLines().firstOrNull { it.startsWith("$field:") }
                ?.removePrefix("$field:")?.trim()?.removeSuffix("kB")?.trim()?.toLong()
        }.getOrNull() ?: -1
    }
}
