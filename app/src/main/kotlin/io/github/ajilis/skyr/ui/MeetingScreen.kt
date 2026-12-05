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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ajilis.skyr.R
import io.github.ajilis.skyr.core.engine.MissingModelException
import io.github.ajilis.skyr.core.export.ExportLabels
import io.github.ajilis.skyr.core.model.MeetingState
import io.github.ajilis.skyr.core.model.Source
import io.github.ajilis.skyr.core.transcript.clock
import io.github.ajilis.skyr.recording.RecorderStatus
import io.github.ajilis.skyr.recording.RecordingService
import io.github.ajilis.skyr.llm.LocalLlm
import io.github.ajilis.skyr.speech.LocalTranscriber
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeetingScreen(
    vm: MeetingViewModel,
    onBack: () -> Unit,
    /** opened from the Quick Settings tile: start recording at once (asking for the microphone if needed) */
    autoRecord: Boolean = false,
    onAutoRecordHandled: () -> Unit = {},
    /** opens the settings, where the speech model is downloaded */
    onSettings: () -> Unit = {},
) {
    val ui by vm.state.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val liveNotes by vm.liveNotes.collectAsStateWithLifecycle()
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

            Progress(meeting.state, progress, meeting.error, onRetry = vm::process, onSettings = onSettings, modelName = vm::modelName)

            // while the model writes, its notes as they come; then the saved ones
            val writing = meeting.state == MeetingState.WRITING_NOTES
            val live = liveNotes
            (if (writing && !live.isNullOrBlank()) live else ui.notes.enhanced)?.let { notes ->
                Section(stringResource(R.string.notes)) {
                    meeting.notesRun?.takeIf { !writing && it.tookMs > 0 }?.let { run ->
                        val text = stringResource(R.string.notes_written_in, spoken(run.tookMs))
                        Text(
                            run.model?.let { "$text · $it" } ?: text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    SelectionContainer { MarkdownText(notes) }
                    if (meeting.state == MeetingState.READY) {
                        OutlinedButton(onClick = vm::process) { Text(stringResource(R.string.rewrite_notes)) }
                    }
                }
            }

            val done = meeting.state == MeetingState.READY || meeting.state == MeetingState.FAILED
            if (ui.transcript.isNotEmpty() || (done && ui.hasAudio)) {
                Section(stringResource(R.string.transcript)) {
                    meeting.transcription?.takeIf { it.tookMs > 0 && it.audioMs > 0 }?.let { run ->
                        val speed = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(run.audioMs.toDouble() / run.tookMs)
                        val text = stringResource(R.string.transcribed_in, spoken(run.audioMs), spoken(run.tookMs), speed)
                        Text(
                            run.model?.let { "$text · $it" } ?: text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    SelectionContainer {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            ui.transcript.forEach { s ->
                                val who = s.speaker?.let { "$it: " }.orEmpty()
                                Text("[${clock(s.startMs)}] $who${s.text}", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    // another language, another model, or the stand-in transcripts of earlier preview builds
                    if (done && ui.hasAudio) OutlinedButton(onClick = vm::retranscribe) { Text(stringResource(R.string.retranscribe)) }
                }
            }
        }
    }
}

@Composable
private fun Progress(
    state: MeetingState,
    progress: Float?,
    error: String?,
    onRetry: () -> Unit,
    onSettings: () -> Unit,
    modelName: (String) -> String,
) {
    when (state) {
        MeetingState.TRANSCRIBING -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (progress != null) {
                Text(stringResource(R.string.transcribing_percent, (progress * 100).roundToInt()))
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            } else {
                Text(stringResource(stateLabel(state)))
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        MeetingState.WRITING_NOTES -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(stateLabel(state)))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        MeetingState.FAILED -> {
            val missingModel = error?.takeIf { it.startsWith(MissingModelException.MISSING_MODEL) }?.removePrefix(MissingModelException.MISSING_MODEL)
            // a phone that can't run an engine: trying again won't help
            val cannot = error == LocalTranscriber.UNAVAILABLE || error == LocalLlm.UNAVAILABLE
            val text = when {
                missingModel != null -> stringResource(R.string.error_model_missing, modelName(missingModel))
                error == LocalTranscriber.UNAVAILABLE -> stringResource(R.string.speech_unavailable)
                error == LocalLlm.UNAVAILABLE -> stringResource(R.string.notes_unavailable)
                else -> error ?: stringResource(R.string.state_failed)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(text, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                when {
                    missingModel != null -> Button(onClick = onSettings) { Text(stringResource(R.string.download)) }
                    !cannot -> TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
                }
            }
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

/** "1 h 02 min", "6 min 12 s", "45 s" */
private fun spoken(ms: Long): String {
    val total = (ms + 500) / 1000
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    return when {
        h > 0 -> "$h h ${"%02d".format(m)} min"
        m > 0 -> "$m min ${"%02d".format(s)} s"
        else -> "$s s"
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
