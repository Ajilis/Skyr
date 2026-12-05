package io.github.ajilis.skyr.core.notes

import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownTest {

    @Test fun `the shape the notes use becomes blocks`() {
        val blocks = Markdown.parse(
            """
            ## Budget 2027

            - Decided: **12 000 €** for the launch
              - only if the client signs by **Friday**
            1. First step
            Plain line
            """.trimIndent(),
        )
        assertEquals(
            listOf(
                MdBlock.Heading(2, listOf(MdSpan("Budget 2027"))),
                MdBlock.Bullet(0, listOf(MdSpan("Decided: "), MdSpan("12 000 €", bold = true), MdSpan(" for the launch"))),
                MdBlock.Bullet(1, listOf(MdSpan("only if the client signs by "), MdSpan("Friday", bold = true))),
                MdBlock.Bullet(0, listOf(MdSpan("First step")), number = "1"),
                MdBlock.Paragraph(listOf(MdSpan("Plain line"))),
            ),
            blocks,
        )
    }

    @Test fun `a next step's owner is bold`() {
        assertEquals(
            listOf(MdSpan("Claire:", bold = true), MdSpan(" send the quote, by Monday")),
            Markdown.spans("**Claire:** send the quote, by Monday"),
        )
    }

    @Test fun `a lone star is just a star`() {
        assertEquals(listOf(MdSpan("5 * 3 = 15")), Markdown.spans("5 * 3 = 15"))
    }

    @Test fun `a table is one block, its rule line dropped, its rows as wide as the header`() {
        val blocks = Markdown.parse("## Actions\n| Qui | Quoi | Pour quand |\n|---|:---:|---|\n| Claire | **Devis** | mars |\n| Marc | Relance\nFin.")
        assertEquals(3, blocks.size)
        val table = blocks[1] as MdBlock.Table
        assertEquals(listOf("Qui", "Quoi", "Pour quand"), table.header.map { it.joinToString("") { s -> s.text } })
        assertEquals(2, table.rows.size)
        assertEquals(MdSpan("Devis", bold = true), table.rows[0][1].single())
        assertEquals(listOf("Marc", "Relance", ""), table.rows[1].map { it.joinToString("") { s -> s.text } })
        assertEquals(MdBlock.Paragraph(listOf(MdSpan("Fin."))), blocks[2])
    }
}
