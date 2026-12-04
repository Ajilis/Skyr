package io.github.ajilis.skyr.core.store

import io.github.ajilis.skyr.core.model.Meeting
import io.github.ajilis.skyr.core.model.MeetingState
import io.github.ajilis.skyr.core.model.Notes
import io.github.ajilis.skyr.core.model.Segment
import io.github.ajilis.skyr.core.model.Source
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Meetings as plain files, one folder each, so a person (or a backup) can read them without the app:
 *
 * ```
 * meetings/<id>/meeting.json      what Meeting holds
 * meetings/<id>/my-notes.md       what the person typed
 * meetings/<id>/notes.md          what the model wrote
 * meetings/<id>/transcript.json   the lines, in order
 * meetings/<id>/audio.wav         16 kHz mono 16-bit PCM
 * ```
 *
 * The files are the truth. A search index (milestone M4) is a cache rebuilt from them, never the other way round.
 * Every write goes to a temporary file first and is then moved over the old one, so a crash never leaves half a file.
 */
class MeetingStore(
    private val root: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    private val segments = ListSerializer(Segment.serializer())

    private val _version = MutableStateFlow(0L)
    /** bumps after every change, so screens know to read again */
    val version: StateFlow<Long> = _version.asStateFlow()

    init { root.mkdirs() }

    fun dir(id: String): File {
        require(ID.matches(id)) { "not a meeting id: $id" }
        return File(root, id)
    }

    fun audioFile(id: String) = File(dir(id), AUDIO)

    @Synchronized
    fun create(title: String = "", source: Source = Source.RECORDING): Meeting {
        val meeting = Meeting(id = UUID.randomUUID().toString(), title = title, createdAt = now(), source = source)
        dir(meeting.id).mkdirs()
        write(File(dir(meeting.id), MEETING), json.encodeToString(Meeting.serializer(), meeting))
        changed()
        return meeting
    }

    /** newest first; meetings in the trash only when asked */
    @Synchronized
    fun list(includeTrashed: Boolean = false): List<Meeting> =
        (root.listFiles() ?: emptyArray())
            .filter { it.isDirectory && ID.matches(it.name) }
            .mapNotNull { read(it.name) }
            .filter { includeTrashed || it.trashedAt == null }
            .sortedByDescending { it.startedAt ?: it.createdAt }

    @Synchronized
    fun get(id: String): Meeting? = read(id)

    @Synchronized
    fun update(id: String, change: (Meeting) -> Meeting): Meeting {
        val before = read(id) ?: error("no meeting $id")
        val after = change(before).copy(id = before.id)
        write(File(dir(id), MEETING), json.encodeToString(Meeting.serializer(), after))
        changed()
        return after
    }

    fun setState(id: String, state: MeetingState, error: String? = null) = update(id) { it.copy(state = state, error = error) }

    @Synchronized
    fun notes(id: String) = Notes(
        mine = File(dir(id), MY_NOTES).takeIf { it.exists() }?.readText().orEmpty(),
        enhanced = File(dir(id), NOTES).takeIf { it.exists() }?.readText(),
    )

    @Synchronized
    fun setMyNotes(id: String, text: String) { write(File(dir(id), MY_NOTES), text); changed() }

    @Synchronized
    fun setEnhancedNotes(id: String, markdown: String) { write(File(dir(id), NOTES), markdown); changed() }

    @Synchronized
    fun transcript(id: String): List<Segment> =
        File(dir(id), TRANSCRIPT).takeIf { it.exists() }?.let { json.decodeFromString(segments, it.readText()) }.orEmpty()

    @Synchronized
    fun setTranscript(id: String, lines: List<Segment>) {
        write(File(dir(id), TRANSCRIPT), json.encodeToString(segments, lines)); changed()
    }

    fun trash(id: String) = update(id) { it.copy(trashedAt = now()) }
    fun restore(id: String) = update(id) { it.copy(trashedAt = null) }

    @Synchronized
    fun deleteForever(id: String) { dir(id).deleteRecursively(); changed() }

    private fun read(id: String): Meeting? {
        val file = File(dir(id), MEETING)
        if (!file.exists()) return null
        return runCatching { json.decodeFromString(Meeting.serializer(), file.readText()) }.getOrNull()
    }

    private fun write(file: File, text: String) {
        val tmp = File(file.parentFile, ".${file.name}.tmp")
        tmp.writeText(text)
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun changed() { _version.value = _version.value + 1 }

    companion object {
        const val MEETING = "meeting.json"
        const val MY_NOTES = "my-notes.md"
        const val NOTES = "notes.md"
        const val TRANSCRIPT = "transcript.json"
        const val AUDIO = "audio.wav"

        /** a UUID and nothing else, so an id from an intent can never point outside the meetings folder */
        private val ID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    }
}
