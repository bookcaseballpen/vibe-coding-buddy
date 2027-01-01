package io.github.bookcaseballpen.vibecodingbuddy.asr

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A 16 kHz mono 16-bit PCM WAV file as floats in [-1, 1], the only format TinyASR's calls here take. */
object Wav {
    class FormatException(message: String) : Exception(message)

    fun samples(bytes: ByteArray): FloatArray {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (bytes.size < 12 || String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF" ||
            String(bytes, 8, 4, Charsets.US_ASCII) != "WAVE"
        ) throw FormatException("not a RIFF/WAVE file")
        var pos = 12
        var fmtOk = false
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = b.getInt(pos + 4)
            val body = pos + 8
            // Compared as a remainder: body + size overflows for a size near Int.MAX_VALUE and would pass.
            if (size < 0 || size > bytes.size - body) throw FormatException("chunk $id runs past the end")
            if (id == "fmt ") {
                if (size < 16) throw FormatException("fmt chunk is $size bytes, need 16")
                val format = b.getShort(body).toInt() and 0xffff
                val channels = b.getShort(body + 2).toInt()
                val rate = b.getInt(body + 4)
                val bits = b.getShort(body + 14).toInt()
                if (format != 1 || channels != 1 || rate != SpeechRules.SAMPLE_RATE || bits != 16) {
                    throw FormatException("need PCM 16 kHz mono 16-bit, got format $format, $channels ch, $rate Hz, $bits bit")
                }
                fmtOk = true
            } else if (id == "data") {
                if (!fmtOk) throw FormatException("data before fmt")
                val n = size / 2
                return FloatArray(n) { b.getShort(body + 2 * it) / 32768f }
            }
            pos = body + size + (size and 1)
        }
        throw FormatException("no data chunk")
    }
}
