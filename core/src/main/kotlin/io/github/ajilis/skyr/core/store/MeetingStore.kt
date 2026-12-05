package io.github.ajilis.skyr.core.store

import io.github.ajilis.skyr.core.model.DocumentInfo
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
 * The files are the truth. The search index (ask.Library) is a cache rebuilt from them, never the other way round.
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

    /** a document's text (Meeting.documents), or null when it hasn't been written */
    @Synchronized
    fun document(id: String, template: String): String? = documentFile(id, template).takeIf { it.exists() }?.readText()

    /** saves a document and records it on the meeting, in its place if it was written before, else last */
    @Synchronized
    fun setDocument(id: String, info: DocumentInfo, text: String) {
        val file = documentFile(id, info.template)
        file.parentFile.mkdirs()
        write(file, text)
        update(id) { m ->
            val at = m.documents.indexOfFirst { it.template == info.template }
            m.copy(documents = if (at == -1) m.documents + info else m.documents.toMutableList().also { it[at] = info })
        }
    }

    @Synchronized
    fun deleteDocument(id: String, template: String) {
        documentFile(id, template).delete()
        update(id) { m -> m.copy(documents = m.documents.filter { it.template != template }) }
    }

    /** only a template id ([a-z0-9-]) names a file: nothing from outside can point elsewhere */
    private fun documentFile(id: String, template: String): File {
        require(TEMPLATE.matches(template)) { "not a template id: $template" }
        return File(File(dir(id), DOCUMENTS), "$template.md")
    }

    @Synchronized
    fun transcript(id: String): List<Segment> =
        File(dir(id), TRANSCRIPT).takeIf { it.exists() }?.let { json.decodeFromString(segments, it.readText()) }.orEmpty()

    /** changes whenever the transcript does (search makes its pieces again then); null without a transcript */
    @Synchronized
    fun transcriptStamp(id: String): String? =
        File(dir(id), TRANSCRIPT).takeIf { it.exists() }?.let { "${it.lastModified()}:${it.length()}" }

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

    /** meetings were added from outside the store (a backup restored): screens read them again */
    fun reload() = changed()

    companion object {
        const val MEETING = "meeting.json"
        const val MY_NOTES = "my-notes.md"
        const val NOTES = "notes.md"
        const val TRANSCRIPT = "transcript.json"
        const val AUDIO = "audio.wav"
        const val DOCUMENTS = "documents"
        private val TEMPLATE = Regex("[a-z0-9][a-z0-9-]{0,47}")

        /** a UUID and nothing else, so an id from an intent can never point outside the meetings folder */
        private val ID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    }
}
