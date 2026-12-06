package io.github.ajilis.skyr.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.ajilis.skyr.R
import io.github.ajilis.skyr.ui.theme.Dimens
import io.github.ajilis.skyr.core.documents.Template
import io.github.ajilis.skyr.core.documents.Templates
import io.github.ajilis.skyr.core.model.MeetingKind

/** "Visio" for VIDEO, in the person's language */
@StringRes
fun kindName(kind: MeetingKind): Int = when (kind) {
    MeetingKind.MEETING -> R.string.kind_meeting
    MeetingKind.VIDEO -> R.string.kind_video
    MeetingKind.INTERVIEW -> R.string.kind_interview
    MeetingKind.CALL -> R.string.kind_call
}

/** the pictogram of a kind of conversation; a note whose kind isn't chosen yet gets a sheet of paper */
fun kindIcon(kind: MeetingKind?): ImageVector = when (kind) {
    MeetingKind.MEETING -> SkyrIcons.KindMeeting
    MeetingKind.VIDEO -> SkyrIcons.KindVideo
    MeetingKind.INTERVIEW -> SkyrIcons.KindInterview
    MeetingKind.CALL -> SkyrIcons.KindCall
    null -> SkyrIcons.Note
}

/**
 * A meeting's kind at the head of its row in the list: its pictogram in a tonal disc. The kind is written nowhere else
 * on the row, so TalkBack reads it ("Visio"); a note not yet sorted is quieter, and says nothing.
 */
@Composable
fun KindBadge(kind: MeetingKind?) {
    val sorted = kind != null
    Box(
        Modifier
            .size(40.dp)
            .background(if (sorted) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            kindIcon(kind),
            contentDescription = kind?.let { stringResource(kindName(it)) },
            tint = if (sorted) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(Dimens.Icon),
        )
    }
}

/** one line on what a template writes; a template of the person's own shows its instruction */
@Composable
fun templateAbout(t: Template): String = when (t.id) {
    Templates.NOTES -> stringResource(R.string.template_notes_about)
    Templates.MINUTES -> stringResource(R.string.template_minutes_about)
    Templates.INTERVIEW -> stringResource(R.string.template_interview_about)
    Templates.DECISIONS -> stringResource(R.string.template_decisions_about)
    Templates.ACTIONS -> stringResource(R.string.template_actions_about)
    Templates.FOLLOW_UP -> stringResource(R.string.template_follow_up_about)
    // a library or imported template says when to choose it; one of the person's, what they asked for
    else -> t.useWhen.ifBlank { t.instruction.ifBlank { stringResource(R.string.template_custom_about) } }
}

/** the library's groups, in the person's language; a file's own group as it is written */
@Composable
fun categoryName(category: String): String = when (category) {
    "reunions" -> stringResource(R.string.library_reunions)
    "projet" -> stringResource(R.string.library_projet)
    "commercial" -> stringResource(R.string.library_commercial)
    "terrain" -> stringResource(R.string.library_terrain)
    else -> category.replaceFirstChar { it.uppercase() }.ifBlank { stringResource(R.string.library_other) }
}

/** the library's groups in the order they are shown */
val LIBRARY_ORDER = listOf("reunions", "projet", "commercial", "terrain")

/**
 * "What to do with this transcript?": the kind of conversation, which ticks the templates that fit it, the templates
 * to write, who took part and an instruction for this time. Several at once: the transcript is read only once.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalComposeUiApi::class)
@Composable
fun ChooseSheet(
    templates: List<Template>,
    /** the templates this meeting already has */
    written: Set<String>,
    /** the whole library: one the title names is offered even when not turned on, the others a tap away */
    library: List<Template> = emptyList(),
    /** the meeting's title, often its calendar event's: its words tick the library templates they name */
    title: String = "",
    kind: MeetingKind?,
    attendees: String,
    onKind: (MeetingKind?) -> Unit,
    onDismiss: () -> Unit,
    onWrite: (templateIds: List<String>, attendees: String, instruction: String) -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // "COPIL Atlas" names the COPIL: it is ticked with the notes, in place of the general minutes
    val named = remember(title, templates, library) { Templates.matching(title, (templates + library).distinctBy { it.id }) }
    fun suggested(k: MeetingKind?) = (if (named.isNotEmpty()) listOf(Templates.NOTES) + named.map { it.id } else Templates.suggested(k))
        .filter { it !in written }.toSet()
    val shown = templates + named.filter { n -> templates.none { it.id == n.id } }
    val rest = library.filter { t -> shown.none { it.id == t.id } }
    var libraryOpen by remember { mutableStateOf(false) }
    var everyKind by remember { mutableStateOf(false) }
    var chosenKind by remember { mutableStateOf(kind) }
    var selected by remember { mutableStateOf(suggested(kind)) }
    var people by remember { mutableStateOf(attendees) }
    var instruction by remember { mutableStateOf("") }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.choose_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.choose_help), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Text(stringResource(R.string.kind_question), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MeetingKind.entries.forEach { k ->
                    FilterChip(
                        selected = chosenKind == k,
                        onClick = {
                            val next = if (chosenKind == k) null else k
                            chosenKind = next
                            onKind(next)
                            selected = suggested(next)
                        },
                        label = { Text(stringResource(kindName(k))) },
                        leadingIcon = { Icon(kindIcon(k), contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) },
                    )
                }
            }

            @Composable
            fun TemplateRow(t: Template) {
                val on = t.id in selected
                Row(
                    Modifier
                        .fillMaxWidth()
                        .toggleable(value = on, role = Role.Checkbox, onValueChange = { selected = if (it) selected + t.id else selected - t.id })
                        .heightIn(min = Dimens.TouchTarget)
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Checkbox(checked = on, onCheckedChange = null)
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (t.id in written) stringResource(R.string.template_written, t.name) else t.name,
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(templateAbout(t), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                    }
                }
            }

            Column { shown.forEach { TemplateRow(it) } }

            // the rest of the library, by group: those that fit the kind of conversation, or all of them
            if (rest.isNotEmpty()) {
                TextButton(onClick = { libraryOpen = !libraryOpen }) {
                    Text(stringResource(if (libraryOpen) R.string.library_hide else R.string.library_show, rest.size))
                }
                if (libraryOpen) {
                    val fitting = chosenKind?.takeIf { !everyKind }?.let { k -> rest.filter { k in it.kinds } } ?: rest
                    val groups = fitting.groupBy { it.category }.toList().sortedBy { (c, _) -> LIBRARY_ORDER.indexOf(c).let { if (it == -1) LIBRARY_ORDER.size else it } }
                    groups.forEach { (category, list) ->
                        Text(categoryName(category), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
                        Column { list.forEach { TemplateRow(it) } }
                    }
                    if (fitting.size < rest.size) {
                        TextButton(onClick = { everyKind = true }) { Text(stringResource(R.string.library_every_kind, rest.size)) }
                    }
                }
            }

            OutlinedTextField(
                value = people,
                onValueChange = { people = it },
                label = { Text(stringResource(R.string.attendees)) },
                placeholder = { Text(stringResource(R.string.attendees_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = instruction,
                onValueChange = { instruction = it },
                label = { Text(stringResource(R.string.instruction)) },
                placeholder = { Text(stringResource(R.string.instruction_hint)) },
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                enabled = selected.isNotEmpty(),
                onClick = { onWrite((shown + rest).map { it.id }.filter { it in selected }, people, instruction) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(pluralStringResource(R.plurals.write_documents, selected.size, selected.size)) }
            Text(stringResource(R.string.choose_once), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

enum class ShareFormat { PDF, TEXT, MARKDOWN }

/** "Share": which parts, then in which form; a PDF gets a header line and can be looked at first. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ShareSheet(
    /** what can be shared, by id, with its label */
    choices: List<Pair<String, String>>,
    initial: Set<String>,
    pdfHeader: String,
    onDismiss: () -> Unit,
    onShare: (chosen: Set<String>, format: ShareFormat, header: String, preview: Boolean) -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var chosen by remember { mutableStateOf(initial) }
    var format by remember { mutableStateOf(ShareFormat.PDF) }
    var header by remember { mutableStateOf(pdfHeader) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.share), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.share_what), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column {
                choices.forEach { (id, label) ->
                    val on = id in chosen
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .toggleable(value = on, role = Role.Checkbox, onValueChange = { chosen = if (it) chosen + id else chosen - id })
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Checkbox(checked = on, onCheckedChange = null)
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }

            Text(stringResource(R.string.share_how), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(ShareFormat.PDF to R.string.format_pdf, ShareFormat.TEXT to R.string.format_text, ShareFormat.MARKDOWN to R.string.format_markdown)
                    .forEach { (f, label) -> FilterChip(selected = format == f, onClick = { format = f }, label = { Text(stringResource(label)) }) }
            }
            Text(
                stringResource(
                    when (format) {
                        ShareFormat.PDF -> R.string.format_pdf_about
                        ShareFormat.TEXT -> R.string.format_text_about
                        ShareFormat.MARKDOWN -> R.string.format_markdown_about
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (format == ShareFormat.PDF) {
                OutlinedTextField(
                    value = header,
                    onValueChange = { header = it },
                    label = { Text(stringResource(R.string.pdf_header)) },
                    placeholder = { Text(stringResource(R.string.pdf_header_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (format == ShareFormat.PDF) {
                    OutlinedButton(enabled = chosen.isNotEmpty(), onClick = { onShare(chosen, format, header, true) }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.preview))
                    }
                }
                Button(enabled = chosen.isNotEmpty(), onClick = { onShare(chosen, format, header, false) }, modifier = Modifier.weight(1.4f)) {
                    Text(stringResource(R.string.share_now))
                }
            }
            Text(stringResource(R.string.share_android), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
