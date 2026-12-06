package io.github.ajilis.skyr.core.details

import io.github.ajilis.skyr.core.ask.fold

/**
 * The question that finds a meeting's details in its notes: which of the person's tags fit, and the client or
 * prospect, the project and the place when they are named. Asked right after the notes and their title, it follows
 * on from them (the model has just read the transcript: NotesWriter); for a meeting written before, it carries the
 * notes ([standalone]). The answer is four lines, read by [parse], which keeps only the person's tags.
 */
object DetailsPrompt {
    const val MAX_TOKENS = 80
    private const val MAX_VALUE = 60
    private const val MAX_NOTES = 6_000

    /** what each suggested tag means, for the model; the person's own tags go by their name */
    private val MEANING = mapOf(
        "Projet" to "a project is discussed (plan, milestones, deliverables)",
        "Commercial" to "sales: needs, offers, prices, a deal",
        "Terrain" to "work on site: an intervention, a building site, a visit, an audit",
        "Client" to "with an existing client",
        "Prospect" to "with a possible client, not yet one",
        "Personnel" to "a private matter, not work: family, health, home, the person's own affairs",
    )

    /** the question, following on from the notes the model just wrote */
    fun question(vocabulary: List<String>): String = buildList {
        add("Now say what this meeting is about, from the transcript and the notes. Answer with exactly these four lines and nothing else:")
        add("Tags: the tags that fit, separated by commas, chosen only among: ${vocabulary.joinToString(", ") { t -> MEANING[t]?.let { "$t ($it)" } ?: t }}. NONE if none fits.")
        add("Client: the client's or prospect's organisation, or their name, exactly as said. NONE if not named.")
        add("Project: the project's or deal's name, exactly as said. NONE if not named.")
        add("Place: where the meeting took place or the site it is about, exactly as said. NONE if not named.")
        add("Never guess: a name that was not said is NONE.")
    }.joinToString("\n")

    /** the same question for a meeting whose notes were written earlier: the notes come with it */
    fun standalone(title: String, notes: String, vocabulary: List<String>): String = buildList {
        add("Here are the notes of a meeting titled ${quoted(title)}:")
        add("<notes>")
        add(notes.take(MAX_NOTES).trim())
        add("</notes>")
        add(question(vocabulary).replace("from the transcript and the notes", "from these notes"))
    }.joinToString("\n")

    /** the four lines read back: unknown tags left out, NONE and empty values as nothing */
    fun parse(answer: String, vocabulary: List<String>): Found {
        var found = Found()
        for (raw in answer.lines()) {
            val line = raw.trim().trimStart('-', '*', ' ').replace("**", "")
            val colon = line.indexOf(':').takeIf { it > 0 } ?: continue
            val key = fold(line.substring(0, colon).trim())
            val value = line.substring(colon + 1).trim()
            when (key) {
                "tags", "etiquettes", "tag" -> found = found.copy(tags = value.split(',', ';').mapNotNull { v -> vocabulary.firstOrNull { Tags.same(it, v) } }.distinct())
                "client", "prospect" -> found = found.copy(client = value(value))
                "project", "projet" -> found = found.copy(project = value(value))
                "place", "lieu", "site" -> found = found.copy(place = value(value))
            }
        }
        return found
    }

    private fun value(text: String): String? {
        val v = text.trim().trim('"', '«', '»', ' ', '.').trim()
        val none = fold(v)
        return v.takeIf { it.isNotEmpty() && none !in NONE && !none.startsWith("none") && !none.startsWith("non ") }?.take(MAX_VALUE)
    }

    private val NONE = setOf("none", "aucun", "aucune", "-", "n/a", "na", "unknown", "inconnu", "non precise", "not said", "rien")

    private fun quoted(text: String) = "\"" + text.replace("\"", "'") + "\""
}
