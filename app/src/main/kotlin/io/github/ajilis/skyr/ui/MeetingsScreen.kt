package io.github.ajilis.skyr.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ajilis.skyr.ImportStatus
import io.github.ajilis.skyr.R
import io.github.ajilis.skyr.core.model.Meeting
import io.github.ajilis.skyr.core.model.MeetingState
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeetingsScreen(vm: MeetingsViewModel, onOpen: (String) -> Unit, onSettings: () -> Unit) {
    val meetings by vm.meetings.collectAsStateWithLifecycle()
    val missingModel by vm.missingSpeechModel.collectAsStateWithLifecycle()
    val imports by vm.imports.collectAsStateWithLifecycle()
    // the system file picker: Skyr sees only the file the person picks, and needs no storage permission
    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::importAudio) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    TextButton(enabled = imports !is ImportStatus.Running, onClick = { pickAudio.launch(arrayOf("audio/*")) }) {
                        Text(stringResource(R.string.import_file))
                    }
                    TextButton(onClick = onSettings) { Text(stringResource(R.string.settings)) }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { vm.newMeeting(onOpen) }) { Text(stringResource(R.string.new_note)) }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            missingModel?.let { model ->
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.model_missing_banner, gigabytes(model)))
                        Button(onClick = onSettings) { Text(stringResource(R.string.download)) }
                    }
                }
            }
            if (vm.notesAreStandIn) {
                Text(
                    stringResource(R.string.notes_stand_in),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            when (val status = imports) {
                is ImportStatus.Running -> Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(stringResource(R.string.importing, (status.progress * 100).roundToInt()), style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(progress = { status.progress }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                }
                is ImportStatus.Failed -> Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.import_failed, status.reason), color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                    TextButton(onClick = vm::dismissImportError) { Text(stringResource(R.string.close)) }
                }
                ImportStatus.Idle -> Unit
            }
            if (meetings.isEmpty()) {
                Column(
                    Modifier.fillMaxSize().padding(32.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(R.string.empty_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.empty_body), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn {
                    items(meetings, key = { it.id }) { meeting ->
                        MeetingRow(meeting, onClick = { onOpen(meeting.id) })
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun MeetingRow(meeting: Meeting, onClick: () -> Unit) {
    val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(meeting.startedAt ?: meeting.createdAt))
    ListItem(
        headlineContent = { Text(meeting.title.ifBlank { stringResource(R.string.untitled) }) },
        supportingContent = { Text("$date · ${stringResource(stateLabel(meeting.state))}") },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@StringRes
fun stateLabel(state: MeetingState): Int = when (state) {
    MeetingState.DRAFT -> R.string.state_draft
    MeetingState.RECORDING -> R.string.state_recording
    MeetingState.STOPPED -> R.string.state_stopped
    MeetingState.TRANSCRIBING -> R.string.state_transcribing
    MeetingState.WRITING_NOTES -> R.string.state_writing_notes
    MeetingState.READY -> R.string.state_ready
    MeetingState.FAILED -> R.string.state_failed
}
