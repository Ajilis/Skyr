package io.github.ajilis.skyr.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ajilis.skyr.R
import io.github.ajilis.skyr.core.export.ExportLabels
import io.github.ajilis.skyr.core.model.MeetingState
import io.github.ajilis.skyr.core.model.Source
import io.github.ajilis.skyr.core.transcript.clock
import io.github.ajilis.skyr.recording.RecorderStatus
import io.github.ajilis.skyr.recording.RecordingService
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeetingScreen(
    vm: MeetingViewModel,
    onBack: () -> Unit,
    /** opened from the Quick Settings tile: start recording at once (asking for the microphone if needed) */
    autoRecord: Boolean = false,
    onAutoRecordHandled: () -> Unit = {},
) {
    val ui by vm.state.collectAsStateWithLifecycle()
    val recorder by vm.recorder.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val meeting = ui.meeting
    // what is typed stays here while the store catches up, so the cursor never jumps
    var typed by remember(vm.id) { mutableStateOf<String?>(null) }
    var micDenied by remember { mutableStateOf(false) }

    val askForMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        micDenied = granted[Manifest.permission.RECORD_AUDIO] != true
        if (!micDenied) RecordingService.start(context, vm.id)
    }
    LaunchedEffect(autoRecord) {
        if (autoRecord) {
            onAutoRecordHandled()
            askForMic.launch(permissions())
        }
    }
    val labels = ExportLabels(
        untitled = stringResource(R.string.untitled),
        myNotes = stringResource(R.string.my_notes),
        notes = stringResource(R.string.notes),
        transcript = stringResource(R.string.transcript),
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(meeting?.title?.ifBlank { null } ?: stringResource(R.string.untitled)) },
                navigationIcon = { TextButton(onClick = onBack) { Text(stringResource(R.string.back)) } },
                actions = {
                    if (meeting != null) {
                        TextButton(onClick = {
                            val date = DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT).format(Date(meeting.startedAt ?: meeting.createdAt))
                            share(context, meeting.title, vm.markdown(date, labels))
                        }) { Text(stringResource(R.string.share)) }
                    }
                },
            )
        },
    ) { padding ->
        if (meeting == null) return@Scaffold
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val rec = recorder
                    when {
                        rec is RecorderStatus.Recording && rec.meetingId == vm.id -> {
                            Text(stringResource(R.string.recording_in_progress, clock(rec.durationMs)), style = MaterialTheme.typography.titleMedium)
                            LinearProgressIndicator(progress = { rec.level }, modifier = Modifier.fillMaxWidth())
                            if (rec.silenced) Text(stringResource(R.string.recording_silenced), color = MaterialTheme.colorScheme.error)
                            if (rec.longSilence) Text(stringResource(R.string.long_silence), style = MaterialTheme.typography.bodyMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { RecordingService.stop(context) }) { Text(stringResource(R.string.stop)) }
                                if (rec.longSilence) OutlinedButton(onClick = { vm.keepRecording(context) }) { Text(stringResource(R.string.keep_going)) }
                            }
                        }
                        rec is RecorderStatus.Recording -> Text(stringResource(R.string.recording_elsewhere))
                        // an imported file is the meeting's whole audio: recording onto the end of it makes no sense
                        meeting.source == Source.AUDIO_FILE -> Text(stringResource(R.string.imported_file), style = MaterialTheme.typography.bodyMedium)
                        else -> {
                            Text(stringResource(R.string.consent_reminder), style = MaterialTheme.typography.bodySmall)
                            if (rec is RecorderStatus.Failed && rec.meetingId == vm.id) {
                                Text(rec.reason, color = MaterialTheme.colorScheme.error)
                            }
                            if (micDenied) Text(stringResource(R.string.mic_denied), color = MaterialTheme.colorScheme.error)
                            val busy = meeting.state == MeetingState.TRANSCRIBING || meeting.state == MeetingState.WRITING_NOTES
                            Button(enabled = !busy, onClick = { askForMic.launch(permissions()) }) {
                                Text(stringResource(if (ui.hasAudio) R.string.resume else R.string.record))
                            }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = typed ?: ui.notes.mine,
                onValueChange = { typed = it; vm.typed(it) },
                label = { Text(stringResource(R.string.my_notes)) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp),
            )

            Progress(meeting.state, meeting.error, onRetry = vm::process)

            ui.notes.enhanced?.let { notes ->
                Section(stringResource(R.string.notes)) {
                    SelectionContainer { MarkdownText(notes) }
                    if (meeting.state == MeetingState.READY) {
                        OutlinedButton(onClick = vm::process) { Text(stringResource(R.string.rewrite_notes)) }
                    }
                }
            }

            if (ui.transcript.isNotEmpty()) {
                Section(stringResource(R.string.transcript)) {
                    SelectionContainer {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            ui.transcript.forEach { s ->
                                val who = s.speaker?.let { "$it: " }.orEmpty()
                                Text("[${clock(s.startMs)}] $who${s.text}", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Progress(state: MeetingState, error: String?, onRetry: () -> Unit) {
    when (state) {
        MeetingState.TRANSCRIBING, MeetingState.WRITING_NOTES -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(stateLabel(state)))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        MeetingState.FAILED -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(error ?: stringResource(R.string.state_failed), color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
            TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
        }
        else -> Unit
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        content()
    }
}

/** the microphone, and on Android 13+ the notification that shows a recording is on */
private fun permissions(): Array<String> = buildList {
    add(Manifest.permission.RECORD_AUDIO)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
}.toTypedArray()

/** the system share sheet: the person picks where it goes, nothing is sent by Skyr itself */
private fun share(context: Context, title: String, markdown: String) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, title)
        .putExtra(Intent.EXTRA_TEXT, markdown)
    context.startActivity(Intent.createChooser(send, null))
}
