package io.github.ajilis.skyr.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One meeting, stored as `meeting.json` in its own folder (see MeetingStore). The file is meant to stay readable by a
 * person: plain names, lowercase states, no ids for anything that has a name.
 */
@Serializable
data class Meeting(
    val id: String,
    val title: String = "",
    val titleSource: TitleSource = TitleSource.GENERIC,
    val createdAt: Long,
    val startedAt: Long? = null,
    val endedAt: Long? = null,
    /** an imported file that didn't say when it was recorded: [startedAt] and [endedAt] are only a guess
     *  (it ended when imported), good for sorting and the day but not to print as the meeting's hours */
    val timesGuessed: Boolean = false,
    val state: MeetingState = MeetingState.DRAFT,
    val source: Source = Source.RECORDING,
    /** ISO 639-1 code of the spoken language, or null for Auto (the language is heard, not guessed from settings) */
    val language: String? = null,
    val folderId: String? = null,
    val attendees: List<Person> = emptyList(),
    val trashedAt: Long? = null,
    /** what went wrong last time, shown to the person; null when nothing did */
    val error: String? = null,
    /** how long the last transcription took, to compare phones and models; null before the first one */
    val transcription: TranscriptionRun? = null,
    /** how long the notes took to write, last time, and with which model */
    val notesRun: NotesRun? = null,
    /** the last time voices were told apart */
    val voicesRun: VoicesRun? = null,
    /** the calendar event the meeting was linked to (its title and people taken), or [NO_EVENT] when the person said no */
    val calendarEvent: Long? = null,
    /** what kind of conversation it was (a meeting, a video call…): the documents say so, and it picks their templates */
    val kind: MeetingKind? = null,
    /** the documents written from the transcript besides the notes (notes.md), in the order they were first written */
    val documents: List<DocumentInfo> = emptyList(),
    /** the person's labels ("Commercial", "Prospect"…), some found by Skyr (MeetingDetails), in the order added */
    val tags: List<String> = emptyList(),
    /** the client's or prospect's organisation (or name), typed or found in the meeting */
    val client: String? = null,
    /** the project or deal it belongs to */
    val project: String? = null,
    /** where it took place: a site, a town, a room (the calendar event's location, or found in the meeting) */
    val place: String? = null,
    /** where the follow-up stands, set by the person */
    val followUp: FollowUp? = null,
) {
    val durationMs: Long? get() = if (startedAt != null && endedAt != null) endedAt - startedAt else null

    companion object {
        /** [calendarEvent] when the person said the event offered wasn't this meeting's */
        const val NO_EVENT = -1L
    }
}

@Serializable
data class Person(val name: String, val email: String? = null)

/** One transcription: [audioMs] of audio took [tookMs] on this phone, with [model] (null for the stand-in). */
@Serializable
data class TranscriptionRun(val audioMs: Long, val tookMs: Long, val model: String? = null)

/** Writing the notes (and the title) took [tookMs] on this phone, with [model] (null for the stand-in). */
@Serializable
data class NotesRun(val tookMs: Long, val model: String? = null)

/** how many voices were told apart in the transcript, and how long it took */
@Serializable
data class VoicesRun(val voices: Int, val tookMs: Long, val model: String? = null)

/** Where the follow-up of a meeting stands. */
@Serializable
enum class FollowUp {
    @SerialName("to-do") TO_DO,
    @SerialName("in-progress") IN_PROGRESS,
    @SerialName("done") DONE,
}

/** What kind of conversation was recorded. */
@Serializable
enum class MeetingKind {
    /** people in a room */
    @SerialName("meeting") MEETING,
    @SerialName("video") VIDEO,
    /** two or three people face to face: a job interview, a client, a patient… */
    @SerialName("interview") INTERVIEW,
    @SerialName("call") CALL,
}

/**
 * A document written from a meeting with a template ("minutes", "actions", a template of the person's own…), its text
 * in `documents/<template>.md` (MeetingStore.document). [name] is the template's name when it was written.
 */
@Serializable
data class DocumentInfo(
    val template: String,
    val name: String,
    val writtenAt: Long = 0,
    val tookMs: Long = 0,
    val model: String? = null,
    /** the person's own instruction for this one, if any */
    val instruction: String? = null,
)

/** Who wrote the title: a typed one is never replaced by the model, a generic or model-written one can be. */
@Serializable
enum class TitleSource {
    @SerialName("generic") GENERIC,
    @SerialName("auto") AUTO,
    @SerialName("user") USER,
}

@Serializable
enum class MeetingState {
    @SerialName("draft") DRAFT,
    @SerialName("recording") RECORDING,
    @SerialName("stopped") STOPPED,
    @SerialName("transcribing") TRANSCRIBING,
    /** after the transcript, before the notes: who said what, by voice */
    @SerialName("telling-voices-apart") VOICES,
    @SerialName("writing-notes") WRITING_NOTES,
    @SerialName("ready") READY,
    @SerialName("failed") FAILED,
}

@Serializable
enum class Source {
    @SerialName("recording") RECORDING,
    @SerialName("audio-file") AUDIO_FILE,
}

/**
 * One line of the transcript. A phone hears the room on one microphone, so a line has no "You" or "Them" track like
 * Yogurt's desktop: [speaker] is null until voices are told apart ("Speaker 1", "Speaker 2"…), or a name the person typed.
 */
@Serializable
data class Segment(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val speaker: String? = null,
)

/** The person's own notes (typed before or during the meeting) and the notes the model wrote from them and the transcript. */
@Serializable
data class Notes(
    val mine: String = "",
    val enhanced: String? = null,
)
