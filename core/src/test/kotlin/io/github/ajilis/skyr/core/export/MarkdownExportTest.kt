package io.github.ajilis.skyr.core.export

import io.github.ajilis.skyr.core.model.Segment
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownExportTest {
    @Test fun `only the chosen parts, each under its heading, the documents' own headings one level down`() {
        val transcript = MarkdownExport.transcriptMarkdown(listOf(Segment(65_000, 70_000, " On livre en mars. ")), ExportLabels(unnamedSpeaker = "Audio"))
        val md = MarkdownExport.renderSelection(
            title = "Point projet", date = "30 nov. 2026", meta = "Visio · 42 min",
            sections = listOf(
                ExportSection("Compte rendu", "## Décisions\n- Livraison en mars"),
                ExportSection("Mes notes", "  "),
                ExportSection("Transcription", transcript),
            ),
        )
        assertEquals(
            "# Point projet\n\n30 nov. 2026 · Visio · 42 min\n\n## Compte rendu\n\n### Décisions\n- Livraison en mars\n\n## Transcription\n\n[1:05] **Audio:** On livre en mars.\n",
            md,
        )
    }
}
