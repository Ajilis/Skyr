package io.github.ajilis.skyr.core.notes

/**
 * The little Markdown the notes and documents use, as blocks a screen (or a PDF page) can draw: "## " headings, "- "
 * bullets (nested by two spaces), "1. " numbered items, "| a | b |" tables and **bold**. Anything else is a plain
 * paragraph, shown as written. No library, no HTML.
 */
sealed interface MdBlock {
    data class Heading(val level: Int, val spans: List<MdSpan>) : MdBlock
    data class Bullet(val depth: Int, val spans: List<MdSpan>, val number: String? = null) : MdBlock
    data class Paragraph(val spans: List<MdSpan>) : MdBlock
    /** [header]'s cells, then each row's, every row as wide as the header */
    data class Table(val header: List<List<MdSpan>>, val rows: List<List<List<MdSpan>>>) : MdBlock
}

data class MdSpan(val text: String, val bold: Boolean = false)

object Markdown {
    private val HEADING = Regex("^(#{1,6})\\s+(.*)$")
    private val BULLET = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val NUMBERED = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$")
    private val BOLD = Regex("\\*\\*(.+?)\\*\\*|__(.+?)__")

    private val TABLE_ROW = Regex("^\\s*\\|.*$")
    private val RULE_CELL = Regex("^:?-+:?$")

    fun parse(md: String): List<MdBlock> {
        val lines = md.replace("\r\n", "\n").split("\n")
        val out = mutableListOf<MdBlock>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (TABLE_ROW.matches(line)) {
                // a run of "| … |" lines is one table; its "|---|" line only separates the header
                val rows = mutableListOf<List<String>>()
                while (i < lines.size && TABLE_ROW.matches(lines[i])) rows += cells(lines[i++])
                val kept = rows.filterNot { row -> row.all { RULE_CELL.matches(it) } }
                if (kept.isNotEmpty()) {
                    val width = kept.first().size
                    fun fit(row: List<String>) = (row + List(maxOf(0, width - row.size)) { "" }).take(width).map { spans(it) }
                    out += MdBlock.Table(fit(kept.first()), kept.drop(1).map(::fit))
                }
                continue
            }
            i++
            if (line.isBlank()) continue
            out += HEADING.matchEntire(line)?.let { m -> MdBlock.Heading(m.groupValues[1].length, spans(m.groupValues[2].trim())) }
                ?: BULLET.matchEntire(line)?.let { m -> MdBlock.Bullet(depth(m.groupValues[1]), spans(m.groupValues[2].trim())) }
                ?: NUMBERED.matchEntire(line)?.let { m -> MdBlock.Bullet(depth(m.groupValues[1]), spans(m.groupValues[3].trim()), number = m.groupValues[2]) }
                ?: MdBlock.Paragraph(spans(line.trim()))
        }
        return out
    }

    /** "| a | b |" → ["a", "b"] */
    private fun cells(line: String): List<String> =
        line.trim().removePrefix("|").removeSuffix("|").split("|").map { it.trim() }

    /** text with its **bold** parts marked */
    fun spans(text: String): List<MdSpan> {
        val out = mutableListOf<MdSpan>()
        var at = 0
        for (m in BOLD.findAll(text)) {
            if (m.range.first > at) out += MdSpan(text.substring(at, m.range.first))
            out += MdSpan(m.groupValues[1].ifEmpty { m.groupValues[2] }, bold = true)
            at = m.range.last + 1
        }
        if (at < text.length) out += MdSpan(text.substring(at))
        return out
    }

    /** two spaces (or a tab) a level, at most three levels deep */
    private fun depth(indent: String): Int = (indent.replace("\t", "  ").length / 2).coerceAtMost(3)
}
