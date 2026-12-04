package io.github.ajilis.skyr.core.notes

/**
 * The little Markdown the notes use, as blocks a screen can draw: "## " headings, "- " bullets (nested by two spaces),
 * "1. " numbered items and **bold**. Anything else is a plain paragraph, shown as written. No library, no HTML.
 */
sealed interface MdBlock {
    data class Heading(val level: Int, val spans: List<MdSpan>) : MdBlock
    data class Bullet(val depth: Int, val spans: List<MdSpan>, val number: String? = null) : MdBlock
    data class Paragraph(val spans: List<MdSpan>) : MdBlock
}

data class MdSpan(val text: String, val bold: Boolean = false)

object Markdown {
    private val HEADING = Regex("^(#{1,6})\\s+(.*)$")
    private val BULLET = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val NUMBERED = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$")
    private val BOLD = Regex("\\*\\*(.+?)\\*\\*|__(.+?)__")

    fun parse(md: String): List<MdBlock> = md.replace("\r\n", "\n").split("\n").mapNotNull { line ->
        if (line.isBlank()) return@mapNotNull null
        HEADING.matchEntire(line)?.let { m ->
            return@mapNotNull MdBlock.Heading(m.groupValues[1].length, spans(m.groupValues[2].trim()))
        }
        BULLET.matchEntire(line)?.let { m ->
            return@mapNotNull MdBlock.Bullet(depth(m.groupValues[1]), spans(m.groupValues[2].trim()))
        }
        NUMBERED.matchEntire(line)?.let { m ->
            return@mapNotNull MdBlock.Bullet(depth(m.groupValues[1]), spans(m.groupValues[3].trim()), number = m.groupValues[2])
        }
        MdBlock.Paragraph(spans(line.trim()))
    }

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
