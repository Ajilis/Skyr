package io.github.ajilis.skyr.core.export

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
)

/** A meeting as one Markdown file: its notes, the person's own notes, then the transcript with times. */
object MarkdownExport {
    fun render(meeting: Meeting, notes: Notes, transcript: List<Segment>, date: String, labels: ExportLabels = ExportLabels()): String =
        buildString {
            appendLine("# ${meeting.title.ifBlank { labels.untitled }}")
            appendLine()
            appendLine(date)
            notes.enhanced?.takeIf { it.isNotBlank() }?.let {
                appendLine(); appendLine("## ${labels.notes}"); appendLine(); appendLine(demoteHeadings(it.trim()))
            }
            notes.mine.takeIf { it.isNotBlank() }?.let {
                appendLine(); appendLine("## ${labels.myNotes}"); appendLine(); appendLine(it.trim())
            }
            if (transcript.isNotEmpty()) {
                appendLine(); appendLine("## ${labels.transcript}"); appendLine()
                for (s in transcript) {
                    val who = if (s.speaker == null) labels.unnamedSpeaker else Speakers.label(s)
                    appendLine("[${clock(s.startMs)}] **$who:** ${s.text.trim()}")
                    appendLine()
                }
            }
        }.trimEnd() + "\n"

    /** the notes' "## " topics become "### " under the export's own "## Notes" */
    private fun demoteHeadings(md: String) = md.lines().joinToString("\n") { if (it.startsWith("#")) "#$it" else it }
}
