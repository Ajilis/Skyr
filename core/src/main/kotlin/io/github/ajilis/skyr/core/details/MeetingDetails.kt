package io.github.ajilis.skyr.core.details

import io.github.ajilis.skyr.core.ask.fold
import io.github.ajilis.skyr.core.documents.Template
import io.github.ajilis.skyr.core.model.Meeting

/**
 * A meeting's details beyond its transcript: tags, the client or prospect, the project, the place. The person types
 * them; Skyr also finds some, by rules (a title's words, a library template's group, the calendar event's location)
 * and by asking the notes model once the notes are written ([DetailsPrompt]). What is found never replaces what the
 * person typed, and a tag is only ever added: they remove what they don't want.
 */
data class Found(
    val tags: List<String> = emptyList(),
    val client: String? = null,
    val project: String? = null,
    val place: String? = null,
) {
    operator fun plus(other: Found) = Found(
        tags = Tags.merge(tags, other.tags),
        client = client ?: other.client,
        project = project ?: other.project,
        place = place ?: other.place,
    )
}

object Tags {
    /** offered from the start; the person's own come after (those already on a meeting) */
    val SUGGESTED = listOf("Projet", "Commercial", "Terrain", "Client", "Prospect", "Personnel")
    const val MAX_LENGTH = 30

    /** a tag as kept: trimmed, one space between words, a capital first, not too long; empty when nothing is left */
    fun clean(tag: String): String =
        tag.trim().replace(Regex("\\s+"), " ").take(MAX_LENGTH).trim().replaceFirstChar { it.uppercase() }

    /** [existing] then the [added] it doesn't hold yet, whatever their case and accents */
    fun merge(existing: List<String>, added: List<String>): List<String> {
        val out = existing.toMutableList()
        for (t in added.map(::clean).filter { it.isNotEmpty() }) if (out.none { same(it, t) }) out += t
        return out
    }

    fun same(a: String, b: String) = fold(a.trim()) == fold(b.trim())

    /** the tags to offer and to let the model choose from: the suggested ones, then those in use, once each */
    fun vocabulary(inUse: List<String>): List<String> = merge(SUGGESTED, inUse)
}

/** The details found without a model: words in a title, the groups of the library templates written. */
object DetailsRules {
    /** the words that, in a title, add a tag: whole words, whatever the case and accents */
    private val WORDS = mapOf(
        "Projet" to listOf("projet", "copil", "lancement", "kick-off", "kickoff", "jalon", "jalons", "cadrage", "comité de pilotage"),
        "Commercial" to listOf("commercial", "commerciale", "vente", "devis", "offre", "négociation", "tarif", "tarifs", "contrat"),
        "Terrain" to listOf("chantier", "intervention", "terrain", "maintenance", "dépannage", "visite de site", "audit"),
        "Client" to listOf("client", "clients", "cliente"),
        "Prospect" to listOf("prospect", "prospects", "prospection", "découverte"),
        // "perso" only: "personnel" in a title is as often the staff ("réunion du personnel")
        "Personnel" to listOf("perso"),
    )

    /** a library group's tag: a COPIL is about a project, a site report is work on site */
    private val GROUPS = mapOf("projet" to "Projet", "commercial" to "Commercial", "terrain" to "Terrain")

    fun fromTitle(title: String): Found {
        val words = " " + words(title) + " "
        return Found(tags = WORDS.filter { (_, list) -> list.any { words.contains(" " + words(it) + " ") } }.keys.toList())
    }

    fun fromTemplates(templates: List<Template>): Found = Found(tags = templates.mapNotNull { GROUPS[it.category] }.distinct())

    private fun words(text: String) = fold(text).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
}

/** [found] added to the meeting: the tags it lacks, and only the client, project and place it doesn't have yet */
fun Meeting.withFound(found: Found): Meeting = copy(
    tags = Tags.merge(tags, found.tags),
    client = client?.takeIf { it.isNotBlank() } ?: found.client,
    project = project?.takeIf { it.isNotBlank() } ?: found.project,
    place = place?.takeIf { it.isNotBlank() } ?: found.place,
)

/** the words around the details when they are written in a line ([detailsLine]) */
data class DetailsLabels(val client: String, val project: String, val place: String, val tags: String, val colon: String = ": ") {
    companion object {
        /** for the model's prompts, which are in English */
        val ENGLISH = DetailsLabels("Client", "Project", "Place", "Tags")
    }
}

/** the details in one line, for the documents' prompts and the search: "Client: Dupont SA. Project: Atlas. …" */
fun Meeting.detailsLine(labels: DetailsLabels = DetailsLabels.ENGLISH): String = listOfNotNull(
    client?.takeIf { it.isNotBlank() }?.let { labels.client + labels.colon + it },
    project?.takeIf { it.isNotBlank() }?.let { labels.project + labels.colon + it },
    place?.takeIf { it.isNotBlank() }?.let { labels.place + labels.colon + it },
    tags.takeIf { it.isNotEmpty() }?.let { labels.tags + labels.colon + it.joinToString(", ") },
).joinToString(". ")
