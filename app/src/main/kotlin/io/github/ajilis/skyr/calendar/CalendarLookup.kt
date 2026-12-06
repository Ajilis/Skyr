package io.github.ajilis.skyr.calendar

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.util.Log
import io.github.ajilis.skyr.core.model.Person

/** an event of the phone's calendar: its title, when, and who was invited */
data class CalendarEvent(
    val id: Long,
    val title: String,
    val begin: Long,
    val end: Long,
    val people: List<Person>,
    /** where it takes place, as the calendar says (a room, an address, a video link): the meeting's place */
    val location: String? = null,
)

/**
 * The phone's own calendar, read on the phone (READ_CALENDAR, asked when the person turns it on in Settings): the event
 * a meeting was held in gives its title and the people invited. Nothing is written to the calendar, nothing leaves.
 */
class CalendarLookup(private val context: Context) {
    fun allowed(): Boolean = context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /**
     * The timed event (not a whole day) a meeting from [start] to [end] was held in: the one that overlaps it most, or
     * one starting within a quarter of an hour of it. Null without the permission or such an event.
     */
    fun eventFor(start: Long, end: Long): CalendarEvent? {
        if (!allowed()) return null
        val stop = maxOf(end, start + MIN_MS)
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { b ->
            ContentUris.appendId(b, start - MARGIN_MS)
            ContentUris.appendId(b, stop + MARGIN_MS)
        }.build()
        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION,
        )
        class Found(val id: Long, val title: String, val begin: Long, val end: Long, val score: Long, val location: String?)
        val found = mutableListOf<Found>()
        try {
            context.contentResolver.query(uri, projection, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    if (c.getInt(4) != 0) continue
                    val title = c.getString(1)?.trim().orEmpty()
                    if (title.isEmpty()) continue
                    val begin = c.getLong(2)
                    val finish = c.getLong(3)
                    val overlap = minOf(stop, finish) - maxOf(start, begin)
                    val near = kotlin.math.abs(begin - start) <= MARGIN_MS
                    if (overlap <= 0 && !near) continue
                    // overlapping time first; a near start counts a little
                    val location = c.getString(5)?.trim()?.takeIf { it.isNotEmpty() }
                    found += Found(c.getLong(0), title, begin, finish, maxOf(overlap, 0) + if (near) MARGIN_MS - kotlin.math.abs(begin - start) else 0, location)
                }
            }
        } catch (e: SecurityException) {
            return null
        } catch (e: Exception) {
            Log.w(TAG, "reading the calendar failed", e)
            return null
        }
        val best = found.maxByOrNull { it.score } ?: return null
        return CalendarEvent(best.id, best.title, best.begin, best.end, attendees(best.id), best.location)
    }

    /** the people invited, by name (or the start of their email address) */
    private fun attendees(eventId: Long): List<Person> = try {
        context.contentResolver.query(
            CalendarContract.Attendees.CONTENT_URI,
            arrayOf(CalendarContract.Attendees.ATTENDEE_NAME, CalendarContract.Attendees.ATTENDEE_EMAIL),
            "${CalendarContract.Attendees.EVENT_ID} = ?",
            arrayOf(eventId.toString()),
            null,
        )?.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val email = c.getString(1)?.trim()?.takeIf { it.isNotEmpty() }
                    val name = c.getString(0)?.trim()?.takeIf { it.isNotEmpty() } ?: email?.substringBefore('@')
                    if (name != null) add(Person(name, email))
                }
            }.distinctBy { it.email ?: it.name }
        }.orEmpty()
    } catch (e: Exception) {
        emptyList()
    }

    private companion object {
        const val TAG = "SkyrCalendar"
        /** an event starting this close to the meeting is the meeting's */
        const val MARGIN_MS = 15 * 60_000L
        /** a meeting still recording: its first minutes */
        const val MIN_MS = 5 * 60_000L
    }
}
