package io.github.ajilis.skyr.core.documents

import io.github.ajilis.skyr.core.model.MeetingKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * What to write from a transcript. The built-in ones ([Templates.BUILT_IN]) carry their prompt in DocumentPrompts and
 * take their [name] from the app, in the person's language; one the person makes carries its own [instruction] and
 * [sections] (headings, in order; empty: the model organises it). One from the library or a file (TemplateFormat)
 * describes each of its [parts] (what goes in it, as text, a list or a table) and says when it fits.
 */
@Serializable
data class Template(
    val id: String,
    val name: String,
    /** what the person wants in it; for a library template, its own rule ("ne pas inventer de prix…") */
    val instruction: String = "",
    val sections: List<String> = emptyList(),
    /** the sections in detail, in order; when there are some, they take the place of [sections] */
    val parts: List<TemplateSection> = emptyList(),
    /** its group in the library: "reunions", "projet", "commercial", "terrain" (or a file's own) */
    val category: String = "",
    /** when to choose it, one line: "Gouvernance de projet, jalons, arbitrages et risques" */
    val useWhen: String = "",
    /** the language its headings are written in ("fr"); another meeting language has them translated */
    val language: String = "",
    /** a draft to check before anyone relies on it (minutes of record, audit, procedure): the document says so */
    val toValidate: Boolean = false,
    /** the kinds of conversation it fits: offered first when one of them is chosen */
    val kinds: List<MeetingKind> = emptyList(),
    /** words that, in a meeting's title (often its calendar event's), tick it: "COPIL", "chantier" */
    val keywords: List<String> = emptyList(),
) {
    val builtIn: Boolean get() = id in Templates.BUILT_IN
}

@Serializable
enum class SectionKind {
    @SerialName("text") TEXT,
    @SerialName("list") LIST,
    @SerialName("table") TABLE,
}

/** One section of a template: its heading, what goes in it, and how (a table has its [columns]). */
@Serializable
data class TemplateSection(
    val title: String,
    val kind: SectionKind = SectionKind.TEXT,
    val instruction: String = "",
    val columns: List<String> = emptyList(),
)

object Templates {
    /** Yogurt's notes (NotesWriter): notes.md, with the title */
    const val NOTES = "notes"
    const val MINUTES = "minutes"
    const val INTERVIEW = "interview"
    const val DECISIONS = "decisions"
    const val ACTIONS = "actions"
    const val FOLLOW_UP = "follow-up"

    val BUILT_IN = listOf(NOTES, MINUTES, INTERVIEW, DECISIONS, ACTIONS, FOLLOW_UP)

    /** the templates that fit a kind of conversation, ticked first when the person picks what to write */
    fun suggested(kind: MeetingKind?): List<String> = when (kind) {
        MeetingKind.INTERVIEW, MeetingKind.CALL -> listOf(INTERVIEW)
        MeetingKind.MEETING, MeetingKind.VIDEO -> listOf(NOTES, MINUTES)
        null -> listOf(NOTES)
    }

    /** a template id is a file name too (MeetingStore.document) */
    val ID = Regex("[a-z0-9][a-z0-9-]{0,47}")

    /**
     * The templates among [candidates] whose keywords are in [title], as whole words, whatever the case and accents:
     * "COPIL projet Atlas" ticks the COPIL template, "Réunion de chantier lot 3" the site report.
     */
    fun matching(title: String, candidates: List<Template>): List<Template> {
        val words = " " + fold(title) + " "
        return candidates.filter { t -> t.keywords.any { k -> fold(k).takeIf { it.isNotEmpty() }?.let { words.contains(" $it ") } == true } }
    }

    /** lower case, no accents, words separated by single spaces: "Réunion d'équipe" → "reunion d equipe" */
    private fun fold(text: String): String =
        java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()

    fun newCustomId(): String = "custom-" + UUID.randomUUID().toString().take(8)
}

/** The person's own templates, in `templates.json`: a file they can back up and share. */
class TemplateStore(val file: File) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    private val list = ListSerializer(Template.serializer())
    private val _custom = MutableStateFlow(read())
    val custom: StateFlow<List<Template>> = _custom.asStateFlow()

    /** adds or replaces, by id */
    @Synchronized
    fun save(template: Template) {
        require(Templates.ID.matches(template.id) && !template.builtIn) { "not a custom template id: ${template.id}" }
        require(template.name.isNotBlank()) { "a template needs a name" }
        val now = _custom.value
        val at = now.indexOfFirst { it.id == template.id }
        write(if (at == -1) now + template else now.toMutableList().also { it[at] = template })
    }

    @Synchronized
    fun delete(id: String) = write(_custom.value.filter { it.id != id })

    private fun read(): List<Template> =
        runCatching { json.decodeFromString(list, file.readText()) }.getOrDefault(emptyList())
            .filter { Templates.ID.matches(it.id) && !it.builtIn && it.name.isNotBlank() }

    private fun write(templates: List<Template>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, ".${file.name}.tmp")
        tmp.writeText(json.encodeToString(list, templates))
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        _custom.value = templates
    }
}
