package io.github.ajilis.skyr.core.audio

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * When an imported file was recorded, so the meeting (and its PDF) carries that date rather than the day of the import:
 * from the file's own metadata, else from its name, as phone recorders write it ("20261130_093248.m4a").
 */
object RecordedAt {
    /** "20261130_093248", "2026-11-30 09.32.48", "Recording 2026-11-30 0932": the time on the phone that made it */
    private val IN_NAME = Regex("(?<!\\d)(20\\d{2})[-_.]?(\\d{2})[-_.]?(\\d{2})[ _T.-]{0,3}(\\d{2})[-_.:h]?(\\d{2})(?:[-_.:m]?(\\d{2}))?(?!\\d)")

    fun fromFileName(name: String, zone: ZoneId = ZoneId.systemDefault(), now: Long = System.currentTimeMillis()): Long? {
        val m = IN_NAME.find(name) ?: return null
        val (y, mo, d, h, mi) = m.destructured
        val s = m.groupValues[6].ifEmpty { "0" }
        return runCatching {
            LocalDateTime.of(y.toInt(), mo.toInt(), d.toInt(), h.toInt(), mi.toInt(), s.toInt()).atZone(zone).toInstant().toEpochMilli()
        }.getOrNull()?.takeIf { plausible(it, now) }
    }

    /** Android's METADATA_KEY_DATE: "20261130T093248.000Z" in UTC, or without the Z in local time */
    fun fromMetadata(value: String?, zone: ZoneId = ZoneId.systemDefault(), now: Long = System.currentTimeMillis()): Long? {
        val v = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val utc = v.endsWith("Z")
        val text = v.removeSuffix("Z").substringBefore('.')
        return runCatching {
            LocalDateTime.parse(text, DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss"))
                .atZone(if (utc) ZoneOffset.UTC else zone).toInstant().toEpochMilli()
        }.getOrNull()?.takeIf { plausible(it, now) }
    }

    /** some files say 1904 (an empty date) or a clock far ahead: neither is a recording time */
    private fun plausible(ms: Long, now: Long) = ms > YEAR_2000 && ms < now + 24 * 60 * 60 * 1000L

    private const val YEAR_2000 = 946_684_800_000L
}
