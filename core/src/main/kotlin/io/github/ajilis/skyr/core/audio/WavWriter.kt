package io.github.ajilis.skyr.core.audio

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Writes 16 kHz mono 16-bit PCM WAV: the format Yogurt's phone companion sends and whisper.cpp reads without converting.
 *
 * The header's sizes are rewritten every few seconds ([flushHeader]), so a recording cut short by a crash is still a
 * valid file up to the last flush; [repair] fixes the sizes of one left behind entirely.
 */
class WavWriter(
    file: File,
    private val sampleRate: Int = SAMPLE_RATE,
    append: Boolean = false,
) : Closeable {
    private val out = RandomAccessFile(file, "rw")
    private var dataBytes: Long
    private var bytes = ByteBuffer.allocate(0).order(ByteOrder.LITTLE_ENDIAN)

    init {
        if (append && isCanonical(file, sampleRate)) {
            dataBytes = (out.length() - HEADER_BYTES) and 1L.inv()
            out.seek(HEADER_BYTES + dataBytes)
        } else {
            dataBytes = 0
            out.setLength(0)
            out.write(header(0, sampleRate))
        }
    }

    /** milliseconds of audio written so far */
    val durationMs: Long get() = dataBytes / 2 * 1000 / sampleRate

    fun write(samples: ShortArray, count: Int = samples.size) {
        require(count in 0..samples.size)
        if (bytes.capacity() < count * 2) bytes = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN)
        bytes.clear()
        for (i in 0 until count) bytes.putShort(samples[i])
        out.write(bytes.array(), 0, count * 2)
        dataBytes += count * 2L
    }

    fun flushHeader() {
        val at = out.filePointer
        out.seek(0)
        out.write(header(dataBytes, sampleRate))
        out.seek(at)
        out.fd.sync()
    }

    override fun close() {
        flushHeader()
        out.close()
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val HEADER_BYTES = 44L

        /** a canonical 44-byte header: PCM, one channel, 16-bit, the data chunk right after `fmt ` */
        fun header(dataBytes: Long, sampleRate: Int = SAMPLE_RATE): ByteArray {
            val b = ByteBuffer.allocate(HEADER_BYTES.toInt()).order(ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray(Charsets.US_ASCII))
            b.putInt((36 + dataBytes).coerceAtMost(UInt.MAX_VALUE.toLong()).toInt())
            b.put("WAVE".toByteArray(Charsets.US_ASCII))
            b.put("fmt ".toByteArray(Charsets.US_ASCII))
            b.putInt(16)
            b.putShort(1) // PCM
            b.putShort(1) // mono
            b.putInt(sampleRate)
            b.putInt(sampleRate * 2) // byte rate
            b.putShort(2) // block align
            b.putShort(16) // bits per sample
            b.put("data".toByteArray(Charsets.US_ASCII))
            b.putInt(dataBytes.coerceAtMost(UInt.MAX_VALUE.toLong()).toInt())
            return b.array()
        }

        /** Port of Yogurt's phoneWavOk: the exact layout this app writes and the transcriber expects. */
        fun isCanonical(file: File, sampleRate: Int = SAMPLE_RATE): Boolean {
            if (!file.exists() || file.length() < HEADER_BYTES) return false
            val h = ByteArray(HEADER_BYTES.toInt())
            RandomAccessFile(file, "r").use { it.readFully(h) }
            val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
            fun ascii(at: Int) = String(h, at, 4, Charsets.US_ASCII)
            return ascii(0) == "RIFF" && ascii(8) == "WAVE" && ascii(12) == "fmt " &&
                b.getShort(20).toInt() == 1 && b.getShort(22).toInt() == 1 && b.getInt(24) == sampleRate &&
                b.getShort(34).toInt() == 16 && ascii(36) == "data"
        }

        /** Rewrites the sizes from the file's length: for a recording whose app died before it closed the file. */
        fun repair(file: File, sampleRate: Int = SAMPLE_RATE): Boolean {
            if (!isCanonical(file, sampleRate)) return false
            RandomAccessFile(file, "rw").use { f ->
                val data = (f.length() - HEADER_BYTES) and 1L.inv()
                f.setLength(HEADER_BYTES + data)
                f.seek(0)
                f.write(header(data, sampleRate))
            }
            return true
        }

        /** Milliseconds of audio in a canonical file, from its length. */
        fun durationMs(file: File, sampleRate: Int = SAMPLE_RATE): Long =
            if (!file.exists()) 0 else ((file.length() - HEADER_BYTES).coerceAtLeast(0) / 2) * 1000 / sampleRate
    }
}
