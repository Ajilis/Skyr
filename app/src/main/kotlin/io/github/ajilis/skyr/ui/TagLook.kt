package io.github.ajilis.skyr.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ChipColors
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import io.github.ajilis.skyr.core.details.TagColors

/**
 * A tag's colours on screen, the same as in the PDF ([TagColors]): its pale fill and dark ink in a light theme,
 * swapped in a dark one (a deep fill, a pale word), so the contrast between them stays the same (6:1 at least).
 */
@Immutable
data class TagLook(val container: Color, val content: Color, val outline: Color)

@Composable
fun tagLook(tag: String): TagLook {
    val swatch = TagColors.of(tag)
    val fill = Color(swatch.fill)
    val ink = Color(swatch.ink)
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return if (dark) TagLook(ink, fill, fill.copy(alpha = 0.5f)) else TagLook(fill, ink, ink.copy(alpha = 0.45f))
}

/** an assist chip in the tag's colours (the details under a meeting's date) */
@Composable
fun tagChipColors(look: TagLook): ChipColors = AssistChipDefaults.assistChipColors(
    containerColor = look.container,
    labelColor = look.content,
    leadingIconContentColor = look.content,
)

@Composable
fun tagChipBorder(look: TagLook) = AssistChipDefaults.assistChipBorder(enabled = true, borderColor = look.outline)

/** a filter chip that takes the tag's colours once chosen; not chosen, no fill, its word and outline in its colour */
@Composable
fun tagFilterColors(look: TagLook): SelectableChipColors = FilterChipDefaults.filterChipColors(
    // dark ink on a light page, pale word on a dark one: readable on the surface either way
    labelColor = look.content,
    selectedContainerColor = look.container,
    selectedLabelColor = look.content,
    selectedLeadingIconColor = look.content,
)

@Composable
fun tagFilterBorder(look: TagLook, selected: Boolean) =
    FilterChipDefaults.filterChipBorder(enabled = true, selected = selected, borderColor = look.outline, selectedBorderColor = look.outline, selectedBorderWidth = 1.dp)

/** a small tag, not touchable: in a meeting's line in the list */
@Composable
fun TagPill(tag: String, modifier: Modifier = Modifier) {
    val look = tagLook(tag)
    Surface(shape = RoundedCornerShape(50), color = look.container, contentColor = look.content, border = BorderStroke(0.75.dp, look.outline), modifier = modifier) {
        Text(tag, style = MaterialTheme.typography.labelMedium, maxLines = 1, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
    }
}
