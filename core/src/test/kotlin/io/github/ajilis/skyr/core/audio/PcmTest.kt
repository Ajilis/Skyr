package io.github.ajilis.skyr.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class PcmTest {

    private fun tone(rate: Int, hz: Double, seconds: Double, amplitude: Double = 0.5) =
        ShortArray((rate * seconds).toInt()) { i -> (amplitude * 32767 * sin(2 * PI * hz * i / rate)).toInt().toShort() }

    /** decoded audio arrives in pieces of whatever size the decoder likes */
    private fun resample(input: ShortArray, from: Int, chunk: Int = 1_153): ShortArray {
        val r = Resampler(from)
        val parts = input.toList().chunked(chunk).map { r.process(it.toShortArray()) } + listOf(r.flush())
        return parts.fold(ShortArray(0)) { acc, p -> acc + p }
    }

    private fun rmsOf(s: ShortArray) = sqrt(s.sumOf { it.toDouble() * it } / s.size)

    @Test fun `stereo becomes mono by averaging`() {
        assertEquals(listOf<Short>(150, -50), toMono(shortArrayOf(100, 200, -100, 0), 4, 2).toList())
    }

    @Test fun `one second at 48 kHz becomes one second at 16 kHz`() {
        assertEquals(16_000, resample(tone(48_000, 440.0, 1.0), 48_000).size)
        assertEquals(16_000, resample(tone(44_100, 440.0, 1.0), 44_100).size)
        assertEquals(16_000, resample(tone(8_000, 440.0, 1.0), 8_000).size)
    }

    @Test fun `speech frequencies keep their loudness and pitch`() {
        val input = tone(44_100, 1_000.0, 2.0)
        val output = resample(input, 44_100)
        // away from the edges, where the filter reads silence
        val middle = output.copyOfRange(1_600, output.size - 1_600)
        val ratio = rmsOf(middle) / rmsOf(input)
        assertTrue("loudness kept, ratio $ratio", abs(ratio - 1) < 0.02)
        val crossings = (1 until middle.size).count { (middle[it - 1] < 0) != (middle[it] < 0) }
        val hz = crossings / 2.0 / (middle.size / 16_000.0)
        assertTrue("pitch kept, $hz Hz", abs(hz - 1_000) < 10)
    }

    @Test fun `sound above 8 kHz doesn't fold back into speech`() {
        val input = tone(48_000, 10_000.0, 1.0)
        val output = resample(input, 48_000)
        val middle = output.copyOfRange(800, output.size - 800)
        assertTrue("aliasing left: ${rmsOf(middle) / rmsOf(input)}", rmsOf(middle) / rmsOf(input) < 0.01)
    }

    @Test fun `16 kHz goes through untouched`() {
        val input = tone(16_000, 300.0, 0.1)
        assertEquals(input.toList(), resample(input, 16_000).toList())
    }

    @Test fun `five minutes of quiet makes it silent, a sound resets it`() {
        val d = SilenceDetector(afterMs = 1_000)
        repeat(9) { assertFalse(d.feed(0.001f, 100)) }
        assertTrue("changed", d.feed(0.001f, 100))
        assertTrue(d.silent)
        assertTrue("changed back", d.feed(0.2f, 100))
        assertFalse(d.silent)
        repeat(10) { d.feed(0.001f, 100) }
        d.reset()
        assertFalse(d.silent)
    }
}
