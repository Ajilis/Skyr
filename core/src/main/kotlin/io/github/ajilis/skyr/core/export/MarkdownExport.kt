package io.github.ajilis.skyr.core.export

import io.github.ajilis.skyr.core.details.DetailsLabels
import io.github.ajilis.skyr.core.details.detailsLine
import io.github.ajilis.skyr.core.model.Meeting
import io.github.ajilis.skyr.core.model.Notes
import io.github.ajilis.skyr.core.model.Segment
import io.github.ajilis.skyr.core.transcript.Speakers
import io.github.ajilis.skyr.core.transcript.clock

/** The words a Markdown export shows; the app passes them in the person's language. */
data class ExportLabels(
    val untitled: String = "Untitled",
    val myNotes: String = "My notes",
    val notes: String = "Notes",
    val transcript: String = "Transcript",
    /** how a line nobody was told apart on is shown */
    val unnamedSpeaker: String = "Audio",
    /** how a voice told apart is shown ("Speaker 2" in the transcript): "Personne %1${'$'}d" */
    val voice: String = "Speaker %1${'$'}d",
    /** the meeting's details under its date (MeetingDetails): "Client : Dupont SA. Lieu : Lyon" */
    val details: DetailsLabels = DetailsLabels.ENGLISH,
) {
    /** the name shown for a line's speaker */
    fun speaker(s: Segment): String {
        if (s.speaker == null) return unnamedSpeaker
        val n = io.github.ajilis.skyr.core.voices.LABEL.matchEntire(s.speaker)?.groupValues?.get(1)?.toIntOrNull()
        return if (n != null) String.format(java.util.Locale.ROOT, voice, n) else Speakers.label(s)
    }
}

/** One part of a share: a document, the person's notes or the transcript, under its [heading]. */
data class ExportSection(val heading: String, val markdown: String)

/** A meeting as one Markdown file: its notes, the person's own notes, then the transcript with times. */
object MarkdownExport {
    fun render(meeting: Meeting, notes: Notes, transcript: List<Segment>, date: String, labels: ExportLabels = ExportLabels()): String =
        buildString {
            appendLine("# ${meeting.title.ifBlank { labels.untitled }}")
            appendLine()
            appendLine(date)
            meeting.detailsLine(labels.details).takeIf { it.isNotEmpty() }?.let { appendLine(); appendLine(it) }
            notes.enhanced?.takeIf { it.isNotBlank() }?.let {
                appendLine(); appendLine("## ${labels.notes}"); appendLine(); appendLine(demoteHeadings(it.trim()))
            }
            notes.mine.takeIf { it.isNotBlank() }?.let {
                appendLine(); appendLine("## ${labels.myNotes}"); appendLine(); appendLine(it.trim())
            }
            if (transcript.isNotEmpty()) {
                appendLine(); appendLine("## ${labels.transcript}"); appendLine()
                for (s in transcript) {
                    appendLine("[${clock(s.startMs)}] **${labels.speaker(s)}:** ${s.text.trim()}")
                    appendLine()
                }
            }
        }.trimEnd() + "\n"

    /**
     * What the person chose to share, as one Markdown text: the title, the date (and [meta], like "Visio · 42 min"),
     * then each [sections] under its own "## " heading. For the text and .md shares; the PDF draws the same sections.
     */
    fun renderSelection(title: String, date: String, meta: String?, sections: List<ExportSection>, labels: ExportLabels = ExportLabels()): String =
        buildString {
            appendLine("# ${title.ifBlank { labels.untitled }}")
            appendLine()
            appendLine(listOfNotNull(date, meta?.takeIf { it.isNotBlank() }).joinToString(" · "))
            for (section in sections) {
                if (section.markdown.isBlank()) continue
                appendLine(); appendLine("## ${section.heading}"); appendLine(); appendLine(demoteHeadings(section.markdown.trim()))
            }
        }.trimEnd() + "\n"

    /** the transcript as Markdown lines: "[4:05] **Audio:** words" */
    fun transcriptMarkdown(transcript: List<Segment>, labels: ExportLabels = ExportLabels()): String =
        transcript.joinToString("\n\n") { s ->
            "[${clock(s.startMs)}] **${labels.speaker(s)}:** ${s.text.trim()}"
        }

    /** the notes' "## " topics become "### " under the export's own "## Notes" */
    private fun demoteHeadings(md: String) = md.lines().joinToString("\n") { if (it.startsWith("#")) "#$it" else it }
}
