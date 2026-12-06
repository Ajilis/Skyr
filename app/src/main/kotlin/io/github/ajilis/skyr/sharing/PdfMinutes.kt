package io.github.ajilis.skyr.sharing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.StyleSpan
import io.github.ajilis.skyr.core.details.TagColors
import io.github.ajilis.skyr.core.export.ExportSection
import io.github.ajilis.skyr.core.notes.Markdown
import io.github.ajilis.skyr.core.notes.MdBlock
import io.github.ajilis.skyr.core.notes.MdSpan
import java.io.File

/** The words a PDF shows that aren't the meeting's, in the person's language. */
data class PdfLabels(
    /** "MEETING MINUTES", over the title */
    val kicker: String,
    /** "Page %1$d / %2$d" */
    val page: String,
    /** at the foot of every page; **bold** parts as in Markdown */
    val footer: String,
    /** over the meeting's tags, in the facts band */
    val tags: String = "Tags",
)

/** One PDF: an optional [header] (a company, a team), the title, the facts and tags in a band, then the chosen sections. */
data class PdfInput(
    val header: String?,
    val title: String,
    /** ("Date", "30 November 2026"), ("Length", "42 min")… at most nine, in rows of three */
    val facts: List<Pair<String, String>>,
    val sections: List<ExportSection>,
    /** the transcript, if chosen: an annex on pages of its own, in smaller type */
    val annex: ExportSection? = null,
    /** the logo picked in Settings, top right of the first page */
    val logo: Bitmap? = null,
    /** the meeting's tags, each in its colour ([TagColors]), on the last line of the facts band */
    val tags: List<String> = emptyList(),
)

/**
 * Meeting minutes as an A4 PDF, drawn on the phone with Android's own PdfDocument: no library, no network, nothing
 * leaves the phone until the person shares the file. The Markdown of each section (headings, bullets, numbered
 * items, tables, bold) becomes the page's type; text runs on from page to page, a table repeats its header row.
 * Laid out twice: once to count the pages, once to draw them with "Page n / total" at the foot.
 */
class PdfMinutes(private val labels: PdfLabels) {

    fun write(input: PdfInput, out: File) {
        val total = count(input)
        val doc = PdfDocument()
        try {
            var page: PdfDocument.Page? = null
            layOut(input, total, open = { n -> doc.startPage(PdfDocument.PageInfo.Builder(W, H, n).create()).also { page = it }.canvas }) {
                page?.let(doc::finishPage)
                page = null
            }
            out.parentFile?.mkdirs()
            out.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    /** the first page as an image, [scale] pixels per point: what [write] puts on it (for the screenshots) */
    fun firstPage(input: PdfInput, scale: Float = 2f): Bitmap {
        val total = count(input)
        val image = Bitmap.createBitmap((W * scale).toInt(), (H * scale).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image).apply { drawColor(Color.WHITE); scale(scale, scale) }
        layOut(input, total, open = { n -> canvas.takeIf { n == 1 } }) {}
        return image
    }

    private fun count(input: PdfInput) = layOut(input, 0, open = { null }) {}

    /** lays the pages out on what [open] gives for each (null: only counts); returns the number of pages */
    private fun layOut(input: PdfInput, total: Int, open: (Int) -> Canvas?, close: () -> Unit): Int {
        val pager = Pager(total, labels, open, close)
        pager.newPage()
        pager.header(input)
        for (section in input.sections) {
            if (section.markdown.isBlank()) continue
            pager.section(section.heading)
            pager.markdown(section.markdown, small = false)
        }
        input.annex?.takeIf { it.markdown.isNotBlank() }?.let { annex ->
            pager.newPage()
            pager.section(annex.heading)
            pager.markdown(annex.markdown, small = true)
        }
        pager.finishPage()
        return pager.pages
    }
}

/** A4 in points, margins of about 0.75 in */
private const val W = 595
private const val H = 842
private const val LEFT = 54f
private const val RIGHT = W - 54f
private const val TOP = 54f
/** the text stops here; the footer sits below */
private const val BOTTOM = H - 64f
private const val CONTENT = RIGHT - LEFT
/** the logo's largest size, in points */
private const val LOGO_W = 130f
private const val LOGO_H = 44f
/** the facts band on the first page holds this many at most */
/** three rows of three: date and hours, length and kind, client, project and place, who wrote it */
private const val MAX_FACTS = 9
/** a tag's pill: height, room each side of its word, space between two */
private const val PILL_H = 14f
private const val PILL_PAD = 7f
private const val PILL_GAP = 5f

private val INK = Color.rgb(0x1A, 0x1A, 0x1E)
private val MUTED = Color.rgb(0x55, 0x55, 0x5E)
private val ACCENT = Color.rgb(0x2B, 0x3A, 0x8C)
private val RULE = Color.rgb(0xC9, 0xCB, 0xD6)
private val TINT = Color.rgb(0xF3, 0xF4, 0xF8)

private val SERIF_BOLD: Typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)

private fun paint(size: Float, color: Int = INK, typeface: Typeface = Typeface.DEFAULT) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    textSize = size
    this.color = color
    this.typeface = typeface
}

private class Pager(
    private val total: Int,
    private val labels: PdfLabels,
    private val open: (Int) -> Canvas?,
    private val close: () -> Unit,
) {
    var pages = 0
        private set
    private var opened = false
    private var canvas: Canvas? = null
    private var y = TOP

    private val body = paint(11f)
    private val small = paint(9f)
    private val h2 = paint(12.5f, INK, Typeface.DEFAULT_BOLD)
    private val h3 = paint(11f, INK, Typeface.DEFAULT_BOLD)
    private val sectionPaint = paint(15f, ACCENT, SERIF_BOLD)
    private val titlePaint = paint(22f, INK, SERIF_BOLD)
    private val kickerPaint = paint(8.5f, ACCENT, Typeface.DEFAULT_BOLD).apply { letterSpacing = 0.12f }
    private val metaLabel = paint(8.5f, MUTED)
    private val metaValue = paint(9.5f, INK, Typeface.DEFAULT_BOLD)
    private val footerPaint = paint(8f, MUTED)
    private val tablePaint = paint(9.5f)
    private val tableHead = paint(9.5f, INK, Typeface.DEFAULT_BOLD)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = RULE; strokeWidth = 0.75f; style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tagPaint = paint(8.5f, INK, Typeface.DEFAULT_BOLD)
    private val pillLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 0.6f; style = Paint.Style.STROKE }
    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    fun newPage() {
        finishPage()
        pages++
        canvas = open(pages)
        opened = true
        y = TOP
    }

    fun finishPage() {
        if (pages == 0 || !opened) return
        canvas?.let { c ->
            c.drawLine(LEFT, H - 46f, RIGHT, H - 46f, line)
            val number = String.format(labels.page, pages, maxOf(total, pages))
            val numberWidth = footerPaint.measureText(number)
            c.drawText(number, RIGHT - numberWidth, H - 34f, footerPaint)
            val foot = layout(Markdown.spans(labels.footer), footerPaint, (CONTENT - numberWidth - 24f).toInt())
            c.save(); c.translate(LEFT, H - 42f); foot.draw(c); c.restore()
        }
        close()
        opened = false
        canvas = null
    }

    /** the kicker, the person's header line and logo, a rule, the title, then the facts in a tinted band */
    fun header(input: PdfInput) {
        val c = canvas
        val kicker = labels.kicker.uppercase()
        // the logo top right, within LOGO_W × LOGO_H; the kicker and header line sit on its bottom edge
        var right = RIGHT
        var band = 16f
        input.logo?.let { logo ->
            val scale = minOf(LOGO_H / logo.height, LOGO_W / logo.width)
            val w = logo.width * scale
            val h = logo.height * scale
            c?.drawBitmap(logo, null, RectF(RIGHT - w, y, RIGHT, y + h), imagePaint)
            right = RIGHT - w - 12f
            band = maxOf(band, h + 4f)
        }
        val baseline = y + band - 7f
        c?.drawText(kicker, LEFT, baseline, kickerPaint)
        input.header?.trim()?.takeIf { it.isNotEmpty() }?.let { h ->
            val room = right - LEFT - kickerPaint.measureText(kicker) - 24f
            if (room > 20f) {
                val text = TextUtils.ellipsize(h, metaLabel, room, TextUtils.TruncateAt.END).toString()
                c?.drawText(text, right - metaLabel.measureText(text), baseline, metaLabel)
            }
        }
        y += band
        fill.color = ACCENT
        c?.drawRect(LEFT, y, RIGHT, y + 1.5f, fill)
        y += 14f
        text(layout(input.title, titlePaint, CONTENT.toInt()), LEFT)
        y += 10f
        val tags = input.tags.map { it.trim() }.filter { it.isNotEmpty() }
        if (input.facts.isNotEmpty() || tags.isNotEmpty()) {
            // balanced rows of at most three: Date | Début | Fin over Durée | Type | Rédigé par;
            // a value runs to two lines rather than being cut
            val facts = input.facts.take(MAX_FACTS)
            val rows = maxOf(1, (facts.size + 2) / 3)
            val cols = maxOf(1, (facts.size + rows - 1) / rows)
            val col = (CONTENT - 20f) / cols
            val width = col - 8f
            val cells = facts.map { (label, value) ->
                TextUtils.ellipsize(label, metaLabel, width, TextUtils.TruncateAt.END).toString() to
                    StaticLayout.Builder.obtain(value, 0, value.length, metaValue, width.toInt().coerceAtLeast(1))
                        .setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).build()
            }
            val lines = cells.chunked(cols)
            val heights = lines.map { row -> 15f + row.maxOf { it.second.height } + 5f }
            // the tags under the facts: their label, then pills that wrap
            val pills = pills(tags, CONTENT - 20f)
            val tagsHeight = if (pills.isEmpty()) 0f else 15f + pills.size * PILL_H + (pills.size - 1) * PILL_GAP + 6f
            val height = 4f + heights.sum() + tagsHeight + 2f
            fill.color = TINT
            c?.drawRoundRect(LEFT, y, RIGHT, y + height, 4f, 4f, fill)
            var top = y + 4f
            lines.forEachIndexed { r, row ->
                row.forEachIndexed { i, (label, value) ->
                    val x = LEFT + 10f + i * col
                    c?.drawText(label, x, top + 10f, metaLabel)
                    c?.let { it.save(); it.translate(x, top + 14f); value.draw(it); it.restore() }
                }
                top += heights[r]
            }
            if (pills.isNotEmpty()) {
                val x = LEFT + 10f
                c?.drawText(TextUtils.ellipsize(labels.tags, metaLabel, CONTENT - 20f, TextUtils.TruncateAt.END).toString(), x, top + 10f, metaLabel)
                var lineTop = top + 15f
                for (line in pills) {
                    var left = x
                    for ((tag, word, width) in line) {
                        val swatch = TagColors.of(tag)
                        val box = RectF(left, lineTop, left + width, lineTop + PILL_H)
                        fill.color = swatch.fill
                        c?.drawRoundRect(box, PILL_H / 2, PILL_H / 2, fill)
                        pillLine.color = swatch.ink
                        pillLine.alpha = 0x70
                        c?.drawRoundRect(box, PILL_H / 2, PILL_H / 2, pillLine)
                        tagPaint.color = swatch.ink
                        c?.drawText(word, left + PILL_PAD, lineTop + PILL_H / 2 - (tagPaint.ascent() + tagPaint.descent()) / 2, tagPaint)
                        left += width + PILL_GAP
                    }
                    lineTop += PILL_H + PILL_GAP
                }
            }
            y += height
        }
        y += 18f
    }

    /** the tags as pills, line after line within [width]: the tag, the word drawn (cut if too long), the pill's width */
    private fun pills(tags: List<String>, width: Float): List<List<Triple<String, String, Float>>> {
        val lines = mutableListOf<MutableList<Triple<String, String, Float>>>()
        var used = 0f
        for (tag in tags) {
            val word = TextUtils.ellipsize(tag, tagPaint, width - 2 * PILL_PAD, TextUtils.TruncateAt.END).toString()
            val w = tagPaint.measureText(word) + 2 * PILL_PAD
            if (lines.isEmpty() || used + PILL_GAP + w > width) {
                lines += mutableListOf<Triple<String, String, Float>>()
                used = w
            } else {
                used += PILL_GAP + w
            }
            lines.last() += Triple(tag, word, w)
        }
        return lines
    }

    /** a document's name over its content, kept with what follows it */
    fun section(heading: String) {
        val l = layout(heading, sectionPaint, CONTENT.toInt())
        ensure(l.height + 6f + 3 * 15f)
        if (y > TOP) y += 6f
        text(l, LEFT)
        y += 3f
        canvas?.drawLine(LEFT, y, RIGHT, y, line)
        y += 10f
    }

    fun markdown(md: String, small: Boolean) {
        val p = if (small) this.small else body
        for (block in Markdown.parse(md)) {
            when (block) {
                is MdBlock.Heading -> {
                    val l = layout(block.spans, if (block.level <= 2) h2 else h3, CONTENT.toInt())
                    // a heading never ends a page alone
                    ensure(l.height + 6f + 2 * p.fontSpacing)
                    y += 6f
                    text(l, LEFT)
                    y += 3f
                }
                is MdBlock.Bullet -> {
                    val indent = 14f + block.depth * 14f
                    val l = layout(block.spans, p, (CONTENT - indent).toInt())
                    ensure((l.getLineBottom(0) - l.getLineTop(0)).toFloat())
                    val mark = block.number?.let { "$it." } ?: if (block.depth == 0) "•" else "◦"
                    canvas?.drawText(mark, LEFT + indent - 12f - (if (block.number != null) p.measureText(mark) - 6f else 0f), y + l.getLineBaseline(0), p)
                    text(l, LEFT + indent)
                    y += 2.5f
                }
                is MdBlock.Paragraph -> {
                    text(layout(block.spans, p, CONTENT.toInt()), LEFT)
                    y += 4f
                }
                is MdBlock.Table -> table(block)
            }
        }
        y += 8f
    }

    /** columns as wide as their longest words allow; rows split onto the next page with the header again */
    private fun table(t: MdBlock.Table) {
        val columns = t.header.size
        if (columns == 0) return
        fun length(cell: List<MdSpan>) = cell.sumOf { it.text.length }
        val weights = (0 until columns).map { c ->
            maxOf(length(t.header[c]), t.rows.maxOfOrNull { r -> length(r[c]) } ?: 0).coerceIn(6, 60).toFloat()
        }
        val widths = weights.map { it / weights.sum() * CONTENT }
        val pad = 5f
        fun cells(row: List<List<MdSpan>>, p: TextPaint) = row.mapIndexed { c, cell -> layout(cell, p, (widths[c] - 2 * pad).toInt().coerceAtLeast(10)) }
        fun height(cells: List<StaticLayout>) = cells.maxOf { it.height } + 2 * pad
        val head = cells(t.header, tableHead)
        val headHeight = height(head)

        fun drawRow(cells: List<StaticLayout>, h: Float, tinted: Boolean) {
            val c = canvas
            var x = LEFT
            cells.forEachIndexed { i, l ->
                if (tinted) { fill.color = TINT; c?.drawRect(x, y, x + widths[i], y + h, fill) }
                c?.drawRect(x, y, x + widths[i], y + h, line)
                c?.save(); c?.translate(x + pad, y + pad); c?.let { l.draw(it) }; c?.restore()
                x += widths[i]
            }
            y += h
        }

        y += 4f
        ensure(headHeight + if (t.rows.isEmpty()) 0f else height(cells(t.rows.first(), tablePaint)))
        drawRow(head, headHeight, tinted = true)
        for (row in t.rows) {
            val r = cells(row, tablePaint)
            val h = height(r)
            if (y + h > BOTTOM) {
                newPage()
                drawRow(head, headHeight, tinted = true)
            }
            drawRow(r, h, tinted = false)
        }
        y += 8f
    }

    /** a new page unless [height] still fits on this one */
    private fun ensure(height: Float) {
        if (y + height > BOTTOM && y > TOP) newPage()
    }

    /** draws a laid-out text at [x], line by line onto the following pages when it runs past the bottom */
    private fun text(l: StaticLayout, x: Float) {
        var first = 0
        while (first < l.lineCount) {
            var last = first
            val top = l.getLineTop(first).toFloat()
            while (last < l.lineCount && y + (l.getLineBottom(last) - top) <= BOTTOM) last++
            if (last == first) {
                // not one more line here: on to the next page (a page always holds at least one line)
                if (y <= TOP) last = first + 1 else { newPage(); continue }
            }
            val bottom = l.getLineBottom(last - 1).toFloat()
            canvas?.let { c ->
                c.save()
                c.translate(x, y - top)
                c.clipRect(0f, top, l.width.toFloat(), bottom)
                l.draw(c)
                c.restore()
            }
            y += bottom - top
            first = last
            if (first < l.lineCount) newPage()
        }
    }

    private fun layout(spans: List<MdSpan>, p: TextPaint, width: Int): StaticLayout {
        val s = SpannableStringBuilder()
        for (span in spans) {
            val start = s.length
            s.append(span.text)
            if (span.bold) s.setSpan(StyleSpan(Typeface.BOLD), start, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return layout(s, p, width)
    }

    private fun layout(text: CharSequence, p: TextPaint, width: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, p, width.coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.25f)
            .setIncludePad(false)
            .build()
}
