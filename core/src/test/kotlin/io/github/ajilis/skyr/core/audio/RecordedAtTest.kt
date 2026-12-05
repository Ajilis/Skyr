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

    @Test fun `the file's own date is the end of the recording, a date in its name the start`() {
        val hour = 60 * 60 * 1000L
        // recorded 9:00 to 10:00: the M4A says 10:00 (9:00 UTC), when the recorder closed it
        assertEquals(at(2026, 11, 30, 9, 0), RecordedAt.start("20261130T090000.000Z", "Réunion budget.m4a", null, hour, paris, now))
        // the recorder named it as it started
        assertEquals(at(2026, 11, 30, 9, 0), RecordedAt.start(null, "20261130_090000.m4a", null, hour, paris, now))
        // both: the file's date, to the second
        assertEquals(at(2026, 11, 30, 9, 0, 3), RecordedAt.start("20261130T090003.000Z", "20261130_090000.m4a", null, hour, paris, now))
        assertNull(RecordedAt.start("19040101T000000.000Z", "Réunion budget.m4a", null, hour, paris, now))
    }

    @Test fun `with no date inside nor in the name, the date the file picker shows is the end`() {
        val hour = 60 * 60 * 1000L
        assertEquals(at(2026, 11, 28, 14, 0), RecordedAt.start(null, "Réunion budget.m4a", at(2026, 11, 28, 15, 0), hour, paris, now))
        assertNull(RecordedAt.start(null, "Réunion budget.m4a", 0L, hour, paris, now))
        assertNull(RecordedAt.start(null, "Réunion budget.m4a", null, hour, paris, now))
    }

    @Test fun `a copy made to share the file gives way to an older date`() {
        val hour = 60 * 60 * 1000L
        // an app shared a copy of a recording 2 minutes before the import: the copy's date isn't the meeting's
        val copy = "20261205T145800.000Z"
        assertEquals(at(2026, 11, 30, 9, 0), RecordedAt.start(copy, "20261130_090000.m4a", null, hour, paris, now))
        assertEquals(at(2026, 11, 28, 14, 0), RecordedAt.start(copy, "Réunion budget.m4a", at(2026, 11, 28, 15, 0), hour, paris, now))
        // nothing older: a meeting just recorded, that ended 2 minutes ago
        assertEquals(at(2026, 12, 5, 14, 58), RecordedAt.start(copy, "Réunion budget.m4a", null, hour, paris, now))
    }
}
