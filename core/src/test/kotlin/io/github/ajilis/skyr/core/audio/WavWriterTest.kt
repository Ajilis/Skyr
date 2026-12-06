package io.github.ajilis.skyr.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class WavWriterTest {
    private val file: File = Files.createTempFile("skyr", ".wav").toFile()

    @Test fun `one second of audio makes a canonical 16 kHz mono file`() {
        WavWriter(file).use { it.write(ShortArray(16_000) { (it % 100).toShort() }) }
        assertEquals(44L + 32_000, file.length())
        assertTrue(WavWriter.isCanonical(file))
        assertEquals(1_000L, WavWriter.durationMs(file))
        val header = ByteBuffer.wrap(file.readBytes(), 0, 44).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(32_000, header.getInt(40))
        assertEquals(36 + 32_000, header.getInt(4))
    }

    @Test fun `a resumed recording appends to the same file`() {
        WavWriter(file).use { it.write(ShortArray(16_000)) }
        WavWriter(file, append = true).use { it.write(ShortArray(8_000)) }
        assertEquals(1_500L, WavWriter.durationMs(file))
        assertEquals(24_000 * 2, ByteBuffer.wrap(file.readBytes(), 40, 4).order(ByteOrder.LITTLE_ENDIAN).int)
    }

    @Test fun `a file left open by a crash is repaired from its length`() {
        // what a killed app leaves: a header written at the start, then data it never counted
        file.writeBytes(WavWriter.header(0) + ByteArray(6_401))
        assertTrue(WavWriter.repair(file))
        assertEquals(44L + 6_400, file.length())
        assertEquals(6_400, ByteBuffer.wrap(file.readBytes(), 40, 4).order(ByteOrder.LITTLE_ENDIAN).int)
    }

    @Test fun `anything else is not taken for one of ours`() {
        file.writeBytes(ByteArray(100))
        assertFalse(WavWriter.isCanonical(file))
        assertFalse(WavWriter.repair(file))
    }

    @Test fun `two recordings join into one, a silence between them`() {
        val dir = Files.createTempDirectory("skyr-join").toFile()
        val a = File(dir, "a.wav").also { f -> WavWriter(f).use { it.write(ShortArray(16_000) { 100 }) } }
        val b = File(dir, "b.wav").also { f -> WavWriter(f).use { it.write(ShortArray(8_000) { 200 }) } }
        val out = File(dir, "out.wav")
        WavWriter.join(a, b, 500, out)
        assertTrue(WavWriter.isCanonical(out))
        assertEquals(1_000L + 500 + 500, WavWriter.durationMs(out))
        WavReader(out).use { r ->
            assertEquals(16_000L + 8_000 + 8_000, r.samples)
            assertEquals(100 / 32768f, r.read(15_999, 1)[0])
            assertEquals(0f, r.read(16_000, 1)[0])
            assertEquals(0f, r.read(23_999, 1)[0])
            assertEquals(200 / 32768f, r.read(24_000, 1)[0])
            assertEquals(200 / 32768f, r.read(31_999, 1)[0])
        }
    }
}
