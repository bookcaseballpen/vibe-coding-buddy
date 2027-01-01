package io.github.bookcaseballpen.vibecodingbuddy.asr

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavTest {
    private val pcm = shortArrayOf(0, 16384, -32768, 32767)

    @Test
    fun readsPcm16MonoAsFloats() {
        val f = Wav.samples(wav(pcm = pcm))
        assertArrayEquals(floatArrayOf(0f, 0.5f, -1f, 32767 / 32768f), f, 1e-6f)
    }

    @Test
    fun skipsAnExtraChunkBeforeAndAfterTheData() {
        // An odd-sized chunk is followed by one pad byte the chunk size doesn't count.
        val before = Wav.samples(wav(pcm = pcm, extraBeforeData = chunk("LIST", byteArrayOf(1, 2, 3))))
        assertEquals(4, before.size)
        assertEquals(0.5f, before[1], 1e-6f)
        val after = Wav.samples(wav(pcm = pcm, extraAfterData = chunk("LIST", byteArrayOf(9, 9, 9, 9))))
        assertEquals(4, after.size)
        assertEquals(-1f, after[2], 1e-6f)
    }

    @Test
    fun anEmptyDataChunkIsAnEmptyClip() {
        assertEquals(0, Wav.samples(wav(pcm = ShortArray(0))).size)
    }

    @Test
    fun aHalfSampleAtTheEndOfTheDataIsDropped() {
        val bytes = wav(pcm = pcm)
        // Claim 7 data bytes (3 samples and a half) and cut the file to match.
        val cut = bytes.copyOf(bytes.size - 1)
        ByteBuffer.wrap(cut).order(ByteOrder.LITTLE_ENDIAN).putInt(DATA_SIZE_AT, 7)
        assertEquals(3, Wav.samples(cut).size)
    }

    @Test
    fun aTruncatedFileIsRefusedNotReadShort() {
        val bytes = wav(pcm = pcm)
        // Cut inside the data: the header still says 8 bytes.
        assertThrows(Wav.FormatException::class.java) { Wav.samples(bytes.copyOf(bytes.size - 1)) }
        assertThrows(Wav.FormatException::class.java) { Wav.samples(bytes.copyOf(bytes.size - 8)) }
        // Cut right after the data chunk's id and size, and inside them.
        assertThrows(Wav.FormatException::class.java) { Wav.samples(bytes.copyOf(DATA_SIZE_AT + 4)) }
        assertThrows(Wav.FormatException::class.java) { Wav.samples(bytes.copyOf(DATA_SIZE_AT + 2)) }
        // Cut inside the fmt chunk, before it, and the empty file.
        assertThrows(Wav.FormatException::class.java) { Wav.samples(bytes.copyOf(30)) }
        assertThrows(Wav.FormatException::class.java) { Wav.samples(bytes.copyOf(12)) }
        assertThrows(Wav.FormatException::class.java) { Wav.samples(bytes.copyOf(11)) }
        assertThrows(Wav.FormatException::class.java) { Wav.samples(ByteArray(0)) }
    }

    @Test
    fun aChunkSizeThatRunsPastTheEndIsRefused() {
        val bytes = wav(pcm = pcm)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(DATA_SIZE_AT, Int.MAX_VALUE)
        assertThrows(Wav.FormatException::class.java) { Wav.samples(bytes) }
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(DATA_SIZE_AT, -1) // 0xFFFFFFFF
        assertThrows(Wav.FormatException::class.java) { Wav.samples(bytes) }
    }

    @Test
    fun aFileWithoutADataChunkIsRefused() {
        val header = wav(pcm = pcm).copyOf(DATA_SIZE_AT - 4) // through the fmt chunk only
        assertThrows(Wav.FormatException::class.java) { Wav.samples(header) }
    }

    @Test
    fun dataBeforeFmtIsRefused() {
        val out = ByteArrayOutputStream()
        out.write("RIFF".toByteArray()); out.write(le(0, 4)); out.write("WAVE".toByteArray())
        out.write(chunk("data", ByteArray(4)))
        out.write(fmt(16000, 1, 16))
        assertThrows(Wav.FormatException::class.java) { Wav.samples(out.toByteArray()) }
    }

    @Test
    fun aShortFmtChunkIsRefusedNotReadPastItsEnd() {
        val out = ByteArrayOutputStream()
        out.write("RIFF".toByteArray()); out.write(le(0, 4)); out.write("WAVE".toByteArray())
        out.write(chunk("fmt ", fmt(16000, 1, 16).copyOfRange(8, 8 + 14))) // 14 of the 16 bytes
        assertThrows(Wav.FormatException::class.java) { Wav.samples(out.toByteArray()) }
    }

    @Test
    fun refusesOtherFormats() {
        assertThrows(Wav.FormatException::class.java) { Wav.samples(wav(rate = 44100, pcm = pcm)) }
        assertThrows(Wav.FormatException::class.java) { Wav.samples(wav(channels = 2, pcm = pcm)) }
        assertThrows(Wav.FormatException::class.java) { Wav.samples(wav(bits = 8, pcm = pcm)) }
        assertThrows(Wav.FormatException::class.java) { Wav.samples(wav(format = 3, pcm = pcm)) }
        assertThrows(Wav.FormatException::class.java) { Wav.samples(ByteArray(10)) }
        val notRiff = wav(pcm = pcm).also { "RIFX".toByteArray().copyInto(it) }
        assertThrows(Wav.FormatException::class.java) { Wav.samples(notRiff) }
        val notWave = wav(pcm = pcm).also { "AVI ".toByteArray().copyInto(it, 8) }
        assertThrows(Wav.FormatException::class.java) { Wav.samples(notWave) }
    }

    private fun le(n: Int, bytes: Int): ByteArray = ByteBuffer.allocate(bytes).order(ByteOrder.LITTLE_ENDIAN).apply {
        if (bytes == 2) putShort(n.toShort()) else putInt(n)
    }.array()

    private fun chunk(id: String, body: ByteArray): ByteArray {
        val pad = if (body.size % 2 == 1) byteArrayOf(0) else ByteArray(0)
        return id.toByteArray() + le(body.size, 4) + body + pad
    }

    /** A whole fmt chunk (id, size and 16 body bytes). */
    private fun fmt(rate: Int, channels: Int, bits: Int, format: Int = 1): ByteArray =
        "fmt ".toByteArray() + le(16, 4) + le(format, 2) + le(channels, 2) + le(rate, 4) +
            le(rate * channels * bits / 8, 4) + le(channels * bits / 8, 2) + le(bits, 2)

    private fun wav(
        rate: Int = 16000,
        channels: Int = 1,
        bits: Int = 16,
        format: Int = 1,
        pcm: ShortArray,
        extraBeforeData: ByteArray = ByteArray(0),
        extraAfterData: ByteArray = ByteArray(0),
    ): ByteArray {
        val data = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply { pcm.forEach { putShort(it) } }.array()
        val out = ByteArrayOutputStream()
        out.write("RIFF".toByteArray()); out.write(le(0, 4)); out.write("WAVE".toByteArray())
        out.write(fmt(rate, channels, bits, format))
        out.write(extraBeforeData)
        out.write(chunk("data", data))
        out.write(extraAfterData)
        return out.toByteArray()
    }

    private companion object {
        /** Offset of the data chunk's size field in a [wav] without an extra chunk: 12 (RIFF header) + 24 (fmt) + 4 (id). */
        const val DATA_SIZE_AT = 40
    }
}
