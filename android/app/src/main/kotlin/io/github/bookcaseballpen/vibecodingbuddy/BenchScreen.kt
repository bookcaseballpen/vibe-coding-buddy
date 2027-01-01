package io.github.bookcaseballpen.vibecodingbuddy

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/** One benchmark event (a JSON line of AsrBench) as a short line for the screen. */
object BenchText {
    fun summary(line: String): String {
        val o = runCatching { JSONObject(line) }.getOrNull() ?: return line
        return when (o.optString("type")) {
            "clip" -> {
                val text = o.optString("text").ifEmpty { "（${o.optString("gate")}）" }
                "[${o.optString("config")}] ${o.optString("clip")} ${o.optString("lang")} " +
                    "${o.optLong("totalMs")} ms / ${o.optLong("audioMs")} ms · $text"
            }
            "load" -> "[${o.optString("config")}] load ${o.optString("kind")}: tinylid+VAD ${o.optLong("lidMs")} ms"
            "switch" -> "[${o.optString("config")}] switch to ${o.optString("to")}: ${o.optLong("ms")} ms"
            "dual" -> "[${o.optString("config")}] ${o.optString("clip")} ${o.optString("model")} model: ${o.optString("text")}"
            "error" -> "error: ${o.optString("message")}"
            else -> "${o.optString("type")}: " + o.keys().asSequence()
                .filter { it != "type" && it != "t" }.joinToString(", ") { "$it=${o.opt(it)}" }
        }
    }
}

@Composable
fun BenchScreen(clips: Int, running: Boolean, lines: List<String>, onRun: () -> Unit) {
    MaterialTheme {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.bench_hint, clips), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            Button(onClick = onRun, enabled = !running && clips > 0) {
                Text(stringResource(if (running) R.string.bench_running else R.string.bench_run))
            }
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.fillMaxSize()) {
                items(lines) { line ->
                    Text(line, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp))
                }
            }
        }
    }
}
