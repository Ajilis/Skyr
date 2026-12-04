package io.github.ajilis.skyr.core.audio

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Interleaved 16-bit samples of [channels] channels, averaged into one. */
fun toMono(interleaved: ShortArray, count: Int, channels: Int): ShortArray {
    require(channels >= 1)
    if (channels == 1) return interleaved.copyOf(count)
    val frames = count / channels
    return ShortArray(frames) { f ->
        var sum = 0
        for (c in 0 until channels) sum += interleaved[f * channels + c]
        (sum / channels).toShort()
    }
}

/** Loudness of [count] samples, 0..1 of full scale. */
fun rms(samples: ShortArray, count: Int = samples.size): Float {
    if (count == 0) return 0f
    var sum = 0.0
    for (i in 0 until count) sum += samples[i].toDouble() * samples[i]
    return (sqrt(sum / count) / Short.MAX_VALUE).toFloat()
}

/**
 * Converts a stream of mono 16-bit samples from [fromRate] to [toRate] (16 kHz by default, what the speech models read).
 *
 * A windowed-sinc filter (Blackman window, [zeroCrossings] zero crossings each side) with its coefficients precomputed
 * for [PHASES] fractional positions. When the rate goes down, the filter's cutoff goes down with it, below the new
 * Nyquist frequency, so that sound above it (cymbals, a 10 kHz whistle) doesn't fold back into speech as noise.
 *
 * Feed it with [process] as audio is decoded, then call [flush] once at the end for the last few samples.
 */
class Resampler(
    val fromRate: Int,
    val toRate: Int = WavWriter.SAMPLE_RATE,
    zeroCrossings: Int = 16,
) {
    private val passthrough = fromRate == toRate
    /** cutoff as a share of the input's Nyquist frequency, a little under the output's */
    private val cutoff = minOf(1.0, toRate.toDouble() / fromRate) * 0.92
    /** half the filter's length, in input samples */
    private val half = ceil(zeroCrossings / cutoff).toInt()
    private val table: Array<FloatArray> = Array(PHASES + 1) { p ->
        val frac = p.toDouble() / PHASES
        val row = DoubleArray(2 * half) { j ->
            // distance between input sample (floor(t) - half + 1 + j) and the output instant t
            val x = (j - half + 1) - frac
            cutoff * sinc(cutoff * x) * blackman(x / half)
        }
        val sum = row.sum()
        FloatArray(row.size) { (row[it] / sum).toFloat() }
    }

    private var buf = FloatArray(8192)
    private var len = 0
    /** absolute index, in input samples, of buf[0]; earlier samples are gone (or, before 0, silence) */
    private var bufStart = 0L
    /** input samples received */
    private var total = 0L
    /**
     * output samples written. The next one falls at produced × fromRate / toRate input samples, worked out in whole
     * numbers: a running sum of a fractional step drifts, and an hour of audio would gain or lose samples.
     */
    private var produced = 0L

    fun process(input: ShortArray, count: Int = input.size): ShortArray {
        require(count in 0..input.size)
        if (passthrough) return input.copyOf(count)
        if (len + count > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, len + count))
        for (i in 0 until count) buf[len + i] = input[i] / 32768f
        len += count
        total += count
        return produce(flushing = false)
    }

    /** the output instants left before the end, reading silence past it */
    fun flush(): ShortArray = if (passthrough) ShortArray(0) else produce(flushing = true)

    private fun produce(flushing: Boolean): ShortArray {
        // no boxing: an hour of audio is tens of millions of samples
        val out = ShortArray(maxOf(0L, (total * toRate - produced * fromRate) / fromRate).toInt() + 2)
        var n = 0
        while (true) {
            val num = produced * fromRate // the output instant, in input samples × toRate
            val base = num / toRate
            if (flushing) { if (num >= total * toRate) break } else if (base + half >= total) break
            val frac = (num % toRate).toDouble() / toRate
            val row = table[(frac * PHASES).roundToInt()]
            val first = base - half + 1
            val at = (first - bufStart).toInt()
            var acc = 0f
            if (at >= 0 && at + row.size <= len) {
                for (j in row.indices) acc += row[j] * buf[at + j]
            } else {
                for (j in row.indices) {
                    val i = at + j
                    if (i in 0 until len) acc += row[j] * buf[i]
                }
            }
            out[n++] = (acc * 32768f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            produced++
        }
        // drop what no later output instant reads
        val keepFrom = produced * fromRate / toRate - half + 1
        val drop = (keepFrom - bufStart).coerceIn(0, len.toLong()).toInt()
        if (drop > 0) {
            System.arraycopy(buf, drop, buf, 0, len - drop)
            len -= drop
            bufStart += drop
        }
        return out.copyOf(n)
    }

    private companion object {
        const val PHASES = 256
        fun sinc(x: Double) = if (x == 0.0) 1.0 else sin(PI * x) / (PI * x)
        fun blackman(u: Double) = if (u <= -1.0 || u >= 1.0) 0.0 else 0.42 + 0.5 * cos(PI * u) + 0.08 * cos(2 * PI * u)
    }
}
