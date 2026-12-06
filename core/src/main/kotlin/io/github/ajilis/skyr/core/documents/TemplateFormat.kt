package io.github.ajilis.skyr.core.documents

import io.github.ajilis.skyr.core.model.MeetingKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Templates written as files: the format of the "Professional Document Generator" package (one JSON object per
 * template: id, title, use_when, specific_rule, sections with their kind and columns), which Skyr's own library
 * (`library-templates.json` in this module) uses too, with three fields of its own: kinds, keywords, to_validate.
 *
 * What a phone's model can write well decides the rest: at most [MAX_TABLES] tables and [MAX_COLUMNS] columns each,
 * the tables after that becoming lists that name the same details; at most [MAX_SECTIONS] sections.
 */
object TemplateFormat {
    const val MAX_TABLES = 2
    const val MAX_COLUMNS = 4
    const val MAX_SECTIONS = 8
    private const val MAX_TEXT = 400
    private const val MAX_TITLE = 80

    private val json = Json { isLenient = true }

    /** Skyr's library: the templates for meetings, projects, sales and work on site, in French */
    val library: List<Template> by lazy {
        val text = TemplateFormat::class.java.getResourceAsStream("/library-templates.json")!!.bufferedReader().use { it.readText() }
        parse(text)
    }

    /**
     * The templates in a JSON text: one object, or a list of them. Those that can't be used (no id, no title, no
     * section) are left out; the others are fitted to the phone (see the class).
     */
    fun parse(text: String): List<Template> {
        val root: JsonElement = json.parseToJsonElement(text)
        val objects = when (root) {
            is JsonArray -> root.filterIsInstance<JsonObject>()
            is JsonObject -> listOf(root)
            else -> emptyList()
        }
        return objects.mapNotNull { runCatching { toTemplate(it) }.getOrNull() }
    }

    /**
     * The templates in a ZIP archive, such as the package itself: every `.json` file that holds templates (its
     * catalogue and examples hold none). [maxBytes] keeps a huge file from filling the memory.
     */
    fun parseZip(input: InputStream, maxBytes: Long = 4L * 1024 * 1024): List<Template> {
        val found = mutableListOf<Template>()
        var read = 0L
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory || !entry.name.endsWith(".json", ignoreCase = true)) continue
                val bytes = zip.readBytes()
                read += bytes.size
                if (read > maxBytes) break
                runCatching { parse(bytes.decodeToString()) }.getOrNull()?.let(found::addAll)
            }
        }
        return found.distinctBy { it.id }
    }

    /** The same templates as a JSON list, in the file format: to share them, or to keep them in a test. */
    fun write(templates: List<Template>): String = Json { prettyPrint = true }.encodeToString(
        JsonArray.serializer(),
        JsonArray(templates.map { t ->
            buildJsonObject {
                put("id", t.id)
                put("title", t.name)
                put("category", t.category)
                put("use_when", t.useWhen)
                put("specific_rule", t.instruction)
                put("language", t.language)
                put("to_validate", t.toValidate)
                put("kinds", JsonArray(t.kinds.map { JsonPrimitive(it.name.lowercase()) }))
                put("keywords", JsonArray(t.keywords.map(::JsonPrimitive)))
                put("sections", JsonArray(t.parts.map { part ->
                    buildJsonObject {
                        put("title", part.title)
                        put("kind", part.kind.name.lowercase())
                        put("instruction", part.instruction)
                        if (part.columns.isNotEmpty()) put("columns", JsonArray(part.columns.map(::JsonPrimitive)))
                    }
                }))
            }
        }),
    )

    private fun JsonObject.text(key: String): String = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
    private fun JsonObject.texts(key: String): List<String> =
        (get(key) as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
    private fun JsonObject.flag(key: String): Boolean = (get(key) as? JsonPrimitive)?.booleanOrNull ?: false

    private fun toTemplate(o: JsonObject): Template? {
        val id = o.text("id").trim().lowercase()
        val name = o.text("title").trim().take(MAX_TITLE)
        if (!Templates.ID.matches(id) || name.isEmpty()) return null
        val language = o.text("language").trim().lowercase().take(8).ifEmpty { "fr" }
        val sections = (o["sections"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull(::toSection)
        val parts = fitted(sections, french = language == "fr")
        if (parts.isEmpty()) return null
        return Template(
            id = id,
            name = name,
            instruction = o.text("specific_rule").trim().take(MAX_TEXT),
            parts = parts,
            category = o.text("category").trim().take(MAX_TITLE),
            useWhen = o.text("use_when").trim().take(MAX_TEXT),
            language = language,
            toValidate = o.flag("to_validate"),
            kinds = o.texts("kinds").mapNotNull { k -> MeetingKind.entries.firstOrNull { it.name.equals(k.trim(), ignoreCase = true) } }.distinct(),
            keywords = o.texts("keywords").map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(12),
        )
    }

    private fun toSection(o: JsonObject): TemplateSection? {
        val title = o.text("title").trim().take(MAX_TITLE)
        if (title.isEmpty()) return null
        val columns = o.texts("columns").map { it.trim().take(MAX_TITLE) }.filter { it.isNotEmpty() }
        val kind = when (o.text("kind").trim().lowercase()) {
            "table" -> if (columns.size >= 2) SectionKind.TABLE else SectionKind.LIST
            "list" -> SectionKind.LIST
            else -> SectionKind.TEXT
        }
        return TemplateSection(title, kind, o.text("instruction").trim().take(MAX_TEXT), if (kind == SectionKind.TABLE) columns else emptyList())
    }

    /**
     * At most [MAX_SECTIONS] sections and [MAX_TABLES] tables, the last ones kept (the follow-up actions come last);
     * a table turned into a list asks for the same details in each item, and a table keeps [MAX_COLUMNS] columns.
     */
    private fun fitted(sections: List<TemplateSection>, french: Boolean): List<TemplateSection> {
        val kept = sections.take(MAX_SECTIONS)
        val tables = kept.withIndex().filter { it.value.kind == SectionKind.TABLE }.map { it.index }
        val asLists = tables.dropLast(MAX_TABLES).toSet()
        return kept.mapIndexed { i, s ->
            when {
                i in asLists -> s.copy(
                    kind = SectionKind.LIST,
                    instruction = listOf(s.instruction, (if (french) "Chaque élément : " else "Each item: ") + s.columns.joinToString(", ") { it.lowercase() } + ".")
                        .filter { it.isNotBlank() }.joinToString(" "),
                    columns = emptyList(),
                )
                s.kind == SectionKind.TABLE -> s.copy(columns = s.columns.take(MAX_COLUMNS))
                else -> s
            }
        }
    }
}
