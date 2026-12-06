package io.github.ajilis.skyr.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.ajilis.skyr.R
import io.github.ajilis.skyr.core.model.Meeting
import io.github.ajilis.skyr.importing.AudioImporter

/** a file recorded before the meeting began, by this much at least, is put before it unless the person says otherwise */
private const val BEFORE_MARGIN_MS = 60_000L

/** whether [file] was recorded before [meeting], going by their dates; false when one isn't known */
fun recordedBefore(file: AudioImporter.Peek, meeting: Meeting): Boolean {
    val start = file.startedAt ?: return false
    val length = file.durationMs ?: return false
    val meetingStart = meeting.startedAt?.takeIf { !meeting.timesGuessed } ?: return false
    return start + length <= meetingStart + BEFORE_MARGIN_MS
}

/**
 * Where to put a recording added to a meeting: after the current one (the usual case: a second part) or before it.
 * Its date picks the answer offered; the person confirms. Says what happens next: only this file is transcribed, then
 * the voices and documents are done again over the whole.
 */
@Composable
fun AddRecordingDialog(file: AudioImporter.Peek, meeting: Meeting, onDismiss: () -> Unit, onAdd: (first: Boolean) -> Unit) {
    val datedBefore = remember(file, meeting) { recordedBefore(file, meeting) }
    var first by remember { mutableStateOf(datedBefore) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_recording)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val name = file.name ?: stringResource(R.string.untitled)
                Text(file.durationMs?.let { "$name · ${spoken(it)}" } ?: name, style = MaterialTheme.typography.titleSmall)
                Column(Modifier.selectableGroup()) {
                    listOf(false to R.string.add_recording_after, true to R.string.add_recording_before).forEach { (before, label) ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .selectable(selected = first == before, role = Role.RadioButton, onClick = { first = before }),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = first == before, onClick = null)
                            Text(stringResource(label), modifier = Modifier.padding(start = 12.dp))
                        }
                    }
                }
                if (datedBefore) Text(stringResource(R.string.add_recording_dated_before), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.add_recording_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(first) }) { Text(stringResource(R.string.add_recording_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
