package io.github.ajilis.skyr.core.audio

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Reads the 16 kHz mono 16-bit WAV files Skyr writes ([WavWriter]), a piece at a time: a meeting of an hour is 115 MB
 * of audio, too much to hold at once on a phone.
 */
class WavReader(file: File) : Closeable {
    init {
        require(WavWriter.isCanonical(file)) { "not a 16 kHz mono 16-bit WAV file: ${file.name}" }
    }

    private val input = RandomAccessFile(file, "r")

    /** samples in the file */
    val samples: Long = (input.length() - WavWriter.HEADER_BYTES) / 2

    /** [count] samples from [start], as floats in -1..1, the form the speech models read */
    fun read(start: Long, count: Int): FloatArray {
        require(start >= 0 && count >= 0 && start + count <= samples)
        val bytes = ByteArray(count * 2)
        input.seek(WavWriter.HEADER_BYTES + start * 2)
        input.readFully(bytes)
        val shorts = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return FloatArray(count) { shorts.get(it) / 32768f }
    }

    /** loudness of each [frameSamples]-long frame (100 ms by default), 0..1 of full scale, reading the file once */
    fun frameLoudness(frameSamples: Int = FRAME_SAMPLES): FloatArray {
        val frames = ((samples + frameSamples - 1) / frameSamples).toInt()
        val out = FloatArray(frames)
        val buffer = ByteArray(frameSamples * 2 * 64)
        input.seek(WavWriter.HEADER_BYTES)
        var frame = 0
        var sum = 0.0
        var inFrame = 0
        var left = samples * 2
        while (left > 0) {
            val n = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
            if (n <= 0) break
            left -= n
            var i = 0
            while (i + 1 < n) {
                val s = ((buffer[i + 1].toInt() shl 8) or (buffer[i].toInt() and 0xff)).toShort().toDouble()
                sum += s * s
                inFrame++
                if (inFrame == frameSamples) {
                    out[frame++] = (sqrt(sum / inFrame) / Short.MAX_VALUE).toFloat()
                    sum = 0.0
                    inFrame = 0
                }
                i += 2
            }
        }
        if (inFrame > 0 && frame < frames) out[frame] = (sqrt(sum / inFrame) / Short.MAX_VALUE).toFloat()
        return out
    }

    override fun close() = input.close()

    companion object {
        /** 100 ms at 16 kHz */
        const val FRAME_SAMPLES = WavWriter.SAMPLE_RATE / 10
    }
}
