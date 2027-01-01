package io.github.bookcaseballpen.vibecodingbuddy.asr

import java.io.File
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * A [Recognizer] on its own thread: every TinyASR call, from loading to freeing, runs on the one "tinyasr" thread,
 * which is pinned to the big cores when [AsrSettings.pinBigCores] (the library's extra threads inherit that). Calls
 * come from any thread, run one after another, and block until done; a recognition is never interleaved with another.
 */
class AsrWorker private constructor(private val executor: ExecutorService, val recognizer: Recognizer, val lidLoadMs: Long) {
    /** Runs `block` on the worker thread and returns its result; what it throws is rethrown here. */
    fun <T> call(block: (Recognizer) -> T): T {
        val future = executor.submit<T> { block(recognizer) }
        try {
            return future.get()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    fun recognize(pcm: FloatArray): Recognizer.Recognition = call { it.recognize(pcm) }

    /** Frees the models on the worker thread and ends it; safe to call twice. */
    fun close() {
        if (executor.isShutdown) return
        try {
            executor.submit { recognizer.release() }.get()
        } finally {
            executor.shutdown()
            executor.awaitTermination(10, TimeUnit.SECONDS)
        }
    }

    companion object {
        /** Loads tinylid and the VAD from `dir` on a new worker thread (no recognition model yet). */
        fun open(dir: File, settings: AsrSettings = AsrSettings()): AsrWorker = create { TinyAsr.open(dir, settings) }

        /** A worker over the engine `factory` makes; the factory runs on the worker thread (that is where the engine must live). */
        fun create(factory: () -> AsrEngine): AsrWorker {
            val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "tinyasr") }
            try {
                val engine = executor.submit<AsrEngine> { factory() }.get()
                return AsrWorker(executor, Recognizer(engine), (engine as? TinyAsr)?.lidLoadMs ?: 0)
            } catch (e: ExecutionException) {
                executor.shutdown()
                throw e.cause ?: e
            }
        }
    }
}
