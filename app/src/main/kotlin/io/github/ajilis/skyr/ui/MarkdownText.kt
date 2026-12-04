package io.github.ajilis.skyr.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.ajilis.skyr.core.notes.Markdown
import io.github.ajilis.skyr.core.notes.MdBlock
import io.github.ajilis.skyr.core.notes.MdSpan

/** The notes as the model wrote them: "## " topics, "- " bullets nested by depth, **bold**. */
@Composable
fun MarkdownText(markdown: String, modifier: Modifier = Modifier) {
    val blocks = remember(markdown) { Markdown.parse(markdown) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEachIndexed { i, block ->
            when (block) {
                is MdBlock.Heading -> Text(
                    annotated(block.spans),
                    style = if (block.level <= 2) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = if (i == 0) 0.dp else 10.dp),
                )
                is MdBlock.Bullet -> Row(Modifier.padding(start = (block.depth * 18).dp)) {
                    Text(block.number?.let { "$it." } ?: if (block.depth == 0) "•" else "◦", modifier = Modifier.width(22.dp))
                    Text(annotated(block.spans), style = MaterialTheme.typography.bodyMedium)
                }
                is MdBlock.Paragraph -> Text(annotated(block.spans), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

private fun annotated(spans: List<MdSpan>): AnnotatedString = buildAnnotatedString {
    for (span in spans) {
        if (span.bold) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(span.text) } else append(span.text)
    }
}
