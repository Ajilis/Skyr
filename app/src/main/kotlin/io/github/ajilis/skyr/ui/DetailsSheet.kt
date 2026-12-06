package io.github.ajilis.skyr.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.ajilis.skyr.DetailsEdit
import io.github.ajilis.skyr.R
import io.github.ajilis.skyr.core.details.Tags
import io.github.ajilis.skyr.core.model.FollowUp
import io.github.ajilis.skyr.core.model.Meeting

/** "En cours" for IN_PROGRESS, in the person's language */
@StringRes
fun followUpName(f: FollowUp): Int = when (f) {
    FollowUp.TO_DO -> R.string.follow_up_to_do
    FollowUp.IN_PROGRESS -> R.string.follow_up_in_progress
    FollowUp.DONE -> R.string.follow_up_done
}

fun followUpIcon(f: FollowUp): ImageVector = when (f) {
    FollowUp.TO_DO -> SkyrIcons.ToDo
    FollowUp.IN_PROGRESS -> SkyrIcons.InProgress
    FollowUp.DONE -> SkyrIcons.Done
}

/**
 * A meeting's details under its date line, as chips: where its follow-up stands, its client, project and place, the
 * nature its library documents give it ([natures]), its tags. Touching one opens the sheet that edits them; with none,
 * a single chip invites to add them.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DetailsRow(meeting: Meeting, natures: List<String>, onEdit: () -> Unit) {
    val edit = stringResource(R.string.details_edit)
    @Composable
    fun Chip(text: String, icon: ImageVector?, look: TagLook? = null) = AssistChip(
        onClick = onEdit,
        label = { Text(text, maxLines = 1) },
        leadingIcon = icon?.let { { Icon(it, contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize)) } },
        colors = look?.let { tagChipColors(it) } ?: AssistChipDefaults.assistChipColors(),
        border = look?.let { tagChipBorder(it) } ?: AssistChipDefaults.assistChipBorder(enabled = true),
    )
    val empty = meeting.followUp == null && meeting.client.isNullOrBlank() && meeting.project.isNullOrBlank() &&
        meeting.place.isNullOrBlank() && meeting.tags.isEmpty() && natures.isEmpty()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (empty) {
            Chip(stringResource(R.string.details_add), SkyrIcons.Add)
        } else {
            meeting.followUp?.let { Chip(stringResource(followUpName(it)), followUpIcon(it)) }
            meeting.client?.takeIf { it.isNotBlank() }?.let { Chip(it, SkyrIcons.Client) }
            meeting.project?.takeIf { it.isNotBlank() }?.let { Chip(it, SkyrIcons.Project) }
            meeting.place?.takeIf { it.isNotBlank() }?.let { Chip(it, SkyrIcons.Place) }
            natures.forEach { Chip(it, null) }
            // each tag in its colour, as in the PDF
            meeting.tags.forEach { Chip(it, SkyrIcons.Tag, tagLook(it)) }
            // the way to edit, said for TalkBack and shown as a pencil
            Chip(edit, SkyrIcons.Edit)
        }
    }
}

/**
 * The sheet that edits a meeting's details: client or prospect, project, place, tags (those offered, [vocabulary], and
 * new ones) and follow-up. "Discover" saves what is typed, then has Skyr look for the rest in the meeting's notes; the
 * fields show what it found as it comes in.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DetailsSheet(
    meeting: Meeting,
    vocabulary: List<String>,
    discovering: Boolean,
    /** the meeting has notes, a document or the person's notes to look in, and isn't being processed */
    canDiscover: Boolean,
    onDismiss: () -> Unit,
    onSave: (DetailsEdit) -> Unit,
    onDiscover: (DetailsEdit) -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // the meeting's values, again whenever they change (what "Discover" found comes in)
    var client by remember(meeting.client) { mutableStateOf(meeting.client.orEmpty()) }
    var project by remember(meeting.project) { mutableStateOf(meeting.project.orEmpty()) }
    var place by remember(meeting.place) { mutableStateOf(meeting.place.orEmpty()) }
    var tags by remember(meeting.tags) { mutableStateOf(meeting.tags) }
    var followUp by remember(meeting.followUp) { mutableStateOf(meeting.followUp) }
    var newTag by remember { mutableStateOf("") }
    fun edit() = DetailsEdit(client, project, place, tags, followUp)
    fun addTag() {
        tags = Tags.merge(tags, listOf(newTag))
        newTag = ""
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.details_title), style = MaterialTheme.typography.titleLarge)
            @Composable
            fun Field(value: String, onChange: (String) -> Unit, @StringRes label: Int, icon: ImageVector) = OutlinedTextField(
                value = value,
                onValueChange = onChange,
                label = { Text(stringResource(label)) },
                leadingIcon = { Icon(icon, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Field(client, { client = it }, R.string.detail_client_field, SkyrIcons.Client)
            Field(project, { project = it }, R.string.detail_project_field, SkyrIcons.Project)
            Field(place, { place = it }, R.string.detail_place, SkyrIcons.Place)

            Text(stringResource(R.string.detail_tags), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tags.merge(vocabulary, tags).forEach { t ->
                    val on = tags.any { Tags.same(it, t) }
                    val look = tagLook(t)
                    FilterChip(
                        selected = on,
                        onClick = { tags = if (on) tags.filterNot { Tags.same(it, t) } else tags + t },
                        label = { Text(t) },
                        colors = tagFilterColors(look),
                        border = tagFilterBorder(look, on),
                        leadingIcon = if (on) {
                            { Icon(SkyrIcons.Check, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }
                        } else null,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newTag,
                    onValueChange = { newTag = it.take(Tags.MAX_LENGTH) },
                    label = { Text(stringResource(R.string.details_new_tag)) },
                    leadingIcon = { Icon(SkyrIcons.Tag, contentDescription = null) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { addTag() }),
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = ::addTag, enabled = newTag.isNotBlank()) {
                    Icon(SkyrIcons.Add, contentDescription = stringResource(R.string.details_add_tag))
                }
            }

            Text(stringResource(R.string.details_follow_up), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FollowUp.entries.forEach { f ->
                    FilterChip(
                        selected = followUp == f,
                        onClick = { followUp = if (followUp == f) null else f },
                        label = { Text(stringResource(followUpName(f))) },
                        leadingIcon = { Icon(followUpIcon(f), contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) },
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { onDiscover(edit()) }, enabled = canDiscover && !discovering) {
                    if (discovering) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(SkyrIcons.Discover, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.details_discover), modifier = Modifier.padding(start = 8.dp))
                }
                Button(onClick = { onSave(edit()) }) { Text(stringResource(R.string.save)) }
            }
            Text(stringResource(R.string.details_discover_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
