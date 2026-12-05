package io.github.ajilis.skyr.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class RecordedAtTest {
    private val paris = ZoneId.of("Europe/Paris")
    private val now = ZonedDateTime.of(2026, 12, 5, 16, 0, 0, 0, paris).toInstant().toEpochMilli()
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int = 0) = ZonedDateTime.of(y, mo, d, h, mi, s, 0, paris).toInstant().toEpochMilli()

    @Test fun `a phone recorder's file name gives the local time it was made`() {
        assertEquals(at(2026, 11, 30, 9, 32, 48), RecordedAt.fromFileName("20261130_093248.m4a", paris, now))
        assertEquals(at(2026, 11, 30, 9, 32, 48), RecordedAt.fromFileName("Enregistrement 2026-11-30 09.32.48.mp3", paris, now))
        assertEquals(at(2026, 11, 30, 9, 32), RecordedAt.fromFileName("Recording 2026-11-30 0932.wav", paris, now))
        assertNull(RecordedAt.fromFileName("Réunion budget.m4a", paris, now))
        // not a real date, or later than now
        assertNull(RecordedAt.fromFileName("20261340_093248.m4a", paris, now))
        assertNull(RecordedAt.fromFileName("20291130_093248.m4a", paris, now))
    }

    @Test fun `the file's own date is in UTC when it says so, and an empty 1904 is no date`() {
        assertEquals(at(2026, 11, 30, 9, 32, 48), RecordedAt.fromMetadata("20261130T083248.000Z", paris, now))
        assertEquals(at(2026, 11, 30, 9, 32, 48), RecordedAt.fromMetadata("20261130T093248", paris, now))
        assertNull(RecordedAt.fromMetadata("19040101T000000.000Z", paris, now))
        assertNull(RecordedAt.fromMetadata("", paris, now))
        assertNull(RecordedAt.fromMetadata(null, paris, now))
    }
}
