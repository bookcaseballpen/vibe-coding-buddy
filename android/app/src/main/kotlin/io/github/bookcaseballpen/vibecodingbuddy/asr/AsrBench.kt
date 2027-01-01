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

/**
 * The debug benchmark (task F-3, docs/benchmarks/2027-01-mi11lite.md): fixed 16 kHz WAV clips in
 * files/bench/clips (each `name.wav` with its reference text in `name.txt`, pushed with adb, never in the APK),
 * the models in files/models. For each thread setting it loads the models (the first time twice: cold, then warm),
 * then per clip runs what the desktop helper runs: Silero VAD speech, tinylid between zh and en, that one model over
 * the whole clip with beam 4. Every event is one JSON line in files/bench/out and in logcat (tag VcbAsr).
 * Clip texts are the fixed test sentences, no user speech.
 */
class AsrBench(private val context: Context, private val report: (String) -> Unit) {
    /** `2b`: 2 threads, calling thread pinned to the big cores; `4`: 4 threads on every core. */
    data class Config(val threads: Int, val pinBig: Boolean) {
        override fun toString() = "$threads${if (pinBig) "b" else ""}"

        companion object {
            fun parse(s: String): Config? {
                val t = s.trim()
                val n = t.removeSuffix("b").toIntOrNull() ?: return null
                return if (n in 1..8) Config(n, t.endsWith("b")) else null
            }
        }
    }

    val modelsDir = File(context.filesDir, "models")
    val clipsDir = File(context.filesDir, "bench/clips")
    private val outDir = File(context.filesDir, "bench/out")

    /** The loaded models kept after a run with `hold`, for `dumpsys meminfo`; freed by [releaseHeld]. */
    private var held: TinyAsr? = null

    fun clips(): List<File> = clipsDir.listFiles { f -> f.name.endsWith(".wav") }?.sortedBy { it.name } ?: emptyList()

    /**
     * Runs the benchmark on the calling thread (it must be the only thread calling TinyASR). `loop` > 0 runs that many
     * readings cycling over the clips with the first config only (the temperature run) instead of each clip once per config.
     */
    fun run(configs: List<Config>, loop: Int, hold: Boolean, label: String) {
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
        val clips = clips()
        emit(event("start").put("label", label).put("configs", configs.joinToString(",")).put("loop", loop)
            .put("clips", clips.size).put("batteryTempC", batteryTempC()).put("vmHwmKb", procStatusKb("VmHWM")))
        try {
            val runConfigs = if (loop > 0) configs.take(1) else configs
            for ((index, config) in runConfigs.withIndex()) {
                var asr = load(config, if (index == 0) "cold" else "warm", ::emit)
                if (index == 0) {
                    asr.release()
                    asr = load(config, "warm", ::emit)
                }
                try {
                    val order = if (loop > 0) List(loop) { clips[it % clips.size] } else clips
                    for ((i, clip) in order.withIndex()) emit(readClip(asr, clip, config, i))
                    emit(event("config-done").put("config", config.toString()).put("vmHwmKb", procStatusKb("VmHWM"))
                        .put("vmRssKb", procStatusKb("VmRSS")).put("batteryTempC", batteryTempC()))
                } finally {
                    if (hold && index == runConfigs.lastIndex) {
                        held = asr
                    } else {
                        asr.release()
                    }
                }
            }
        } catch (e: Exception) {
            emit(event("error").put("message", e.message ?: e.toString()))
        }
        emit(event("end").put("batteryTempC", batteryTempC()).put("vmHwmKb", procStatusKb("VmHWM"))
            .put("vmRssKb", procStatusKb("VmRSS")).put("held", held != null).put("file", out.name))
    }

    fun releaseHeld() {
        held?.release()
        held = null
    }

    private fun load(config: Config, kind: String, emit: (JSONObject) -> Unit): TinyAsr {
        val asr = TinyAsr.load(modelsDir, config.threads, config.pinBig)
        emit(event("load").put("config", config.toString()).put("kind", kind).put("lidMs", asr.loadMs.lidMs)
            .put("zhMs", asr.loadMs.zhMs).put("enMs", asr.loadMs.enMs).put("totalMs", asr.loadMs.totalMs)
            .put("zhCode", asr.zhCode).put("enCode", asr.enCode).put("vmRssKb", procStatusKb("VmRSS")))
        return asr
    }

    private fun readClip(asr: TinyAsr, clip: File, config: Config, index: Int): JSONObject {
        val pcm = Wav.samples(clip.readBytes())
        val audioMs = pcm.size * 1000L / SpeechRules.SAMPLE_RATE
        val reference = File(clip.path.removeSuffix(".wav") + ".txt").takeIf { it.isFile }?.readText()?.trim() ?: ""
        val t0 = System.nanoTime()
        val det = asr.detect(pcm)
        var text: String? = null
        var decodeMs = 0L
        val chosen = SpeechRules.model(det.language)
        if (det.language != null && det.speechMs >= SpeechRules.MIN_SPEECH_MS) {
            val t1 = System.nanoTime()
            text = asr.read(pcm, chosen)
            decodeMs = (System.nanoTime() - t1) / 1_000_000
        }
        val totalMs = (System.nanoTime() - t0) / 1_000_000
        val gate = SpeechRules.gate(det.speechMs, text)
        return event("clip").put("config", config.toString()).put("i", index).put("clip", clip.name)
            .put("audioMs", audioMs).put("speechMs", det.speechMs).put("lang", det.language ?: "")
            .put("p", det.probability.toDouble()).put("model", if (text == null) "" else chosen)
            .put("vadMs", det.speechMsTook).put("lidMs", det.detectMsTook).put("decodeMs", decodeMs)
            .put("totalMs", totalMs).put("rtf", if (audioMs > 0) totalMs.toDouble() / audioMs else 0.0)
            .put("gate", gate ?: "").put("text", text ?: "").put("ref", reference)
            .put("err", if (reference.isEmpty()) JSONObject.NULL else TextScore.errorRate(reference, if (gate == null) text ?: "" else ""))
            .put("batteryTempC", batteryTempC())
    }

    private fun event(type: String) = JSONObject().put("type", type).put("t", System.currentTimeMillis())

    private fun batteryTempC(): Double {
        val intent: Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        return if (tenths == Int.MIN_VALUE) -1.0 else tenths / 10.0 // JSON has no NaN
    }

    companion object {
        const val TAG = "VcbAsr"

        /** A field of /proc/self/status in kB (VmHWM: the process's peak resident memory), -1 when unreadable. */
        fun procStatusKb(field: String): Long = runCatching {
            File("/proc/self/status").readLines().firstOrNull { it.startsWith("$field:") }
                ?.removePrefix("$field:")?.trim()?.removeSuffix("kB")?.trim()?.toLong()
        }.getOrNull() ?: -1
    }
}
