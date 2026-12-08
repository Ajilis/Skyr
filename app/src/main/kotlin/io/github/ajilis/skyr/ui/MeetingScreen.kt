package io.github.ajilis.skyr.ui

import android.Manifest
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.ajilis.skyr.canDelete
import io.github.ajilis.skyr.graph
import io.github.ajilis.skyr.R
import io.github.ajilis.skyr.importing.AudioImporter
import io.github.ajilis.skyr.ui.theme.readingWidth
import io.github.ajilis.skyr.ui.theme.Dimens
import io.github.ajilis.skyr.core.details.DetailsLabels
import io.github.ajilis.skyr.core.documents.Templates
import io.github.ajilis.skyr.core.engine.MissingModelException
import io.github.ajilis.skyr.core.export.ExportLabels
import io.github.ajilis.skyr.core.export.MarkdownExport
import io.github.ajilis.skyr.core.model.Meeting
import io.github.ajilis.skyr.core.model.MeetingState
import io.github.ajilis.skyr.core.model.Source
import io.github.ajilis.skyr.core.transcript.Speakers
import io.github.ajilis.skyr.core.transcript.clock
import io.github.ajilis.skyr.core.voices.LABEL
import io.github.ajilis.skyr.calendar.CalendarEvent
import io.github.ajilis.skyr.llm.LocalLlm
import io.github.ajilis.skyr.recording.RecorderStatus
import io.github.ajilis.skyr.recording.RecordingService
import io.github.ajilis.skyr.sharing.PdfInput
import io.github.ajilis.skyr.sharing.PdfLabels
import io.github.ajilis.skyr.sharing.PdfMinutes
import io.github.ajilis.skyr.sharing.Sharing
import io.github.ajilis.skyr.speech.LocalTranscriber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import kotlin.math.roundToInt

private const val TAB_DOCUMENTS = 0
private const val TAB_TRANSCRIPT = 1
private const val TAB_ASK = 2
private const val TAB_MINE = 3
/** a meeting with no end and no audio: an hour, until the person says */
private const val DEFAULT_LENGTH_MS = 60 * 60_000L

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalComposeUiApi::class)
@Composable
fun MeetingScreen(
    vm: MeetingViewModel,
    onBack: () -> Unit,
    /** puts the meeting in the trash and goes back to the list, where "Undo" shows (the button beside the swipe) */
    onDelete: (Meeting) -> Unit = {},
    /** opened from the Quick Settings tile: start recording at once (asking for the microphone if needed) */
    autoRecord: Boolean = false,
    onAutoRecordHandled: () -> Unit = {},
    /** opens the settings, where the models are downloaded */
    onSettings: () -> Unit = {},
    /** a tab, document or moment of the transcript to show at once (a search result, a source Ask cited) */
    openAt: OpenAt? = null,
    onOpenAtHandled: () -> Unit = {},
) {
    val ui by vm.state.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val adding by vm.adding.collectAsStateWithLifecycle()
    val writing by vm.writing.collectAsStateWithLifecycle()
    val addError by vm.addError.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    val templates by vm.templates.collectAsStateWithLifecycle()
    val pdfHeader by vm.pdfHeader.collectAsStateWithLifecycle()
    val recorder by vm.recorder.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val meeting = ui.meeting
    // what is typed stays here while the store catches up, so the cursor never jumps
    var typed by remember(vm.id) { mutableStateOf<String?>(null) }
    var micDenied by remember { mutableStateOf(false) }
    var tab by rememberSaveable { mutableIntStateOf(-1) }
    var selectedDoc by rememberSaveable { mutableStateOf<String?>(null) }
    var choosing by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }
    var rewriting by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    /** the day and hours of the meeting being set by hand */
    var editingTimes by remember { mutableStateOf(false) }
    /** the details sheet open */
    var editingDetails by remember { mutableStateOf(false) }
    /** the voice being given a name ("Speaker 1"), and the name typed */
    var renaming by remember { mutableStateOf<String?>(null) }
    var newName by remember { mutableStateOf("") }
    val canSeparateVoices by vm.canSeparateVoices.collectAsStateWithLifecycle()
    /** the moment of the transcript to show, marked, and whether to scroll to it */
    var highlightMs by rememberSaveable { mutableStateOf<Long?>(null) }
    var scrollToLine by remember { mutableStateOf(false) }
    var lineY by remember { mutableStateOf<Float?>(null) }
    var viewportY by remember { mutableFloatStateOf(0f) }
    val scroll = rememberScrollState()
    val graph = context.graph
    val askVm = viewModel(key = "ask-${vm.id}") { AskViewModel(graph, vm.id) }

    LaunchedEffect(openAt) {
        val at = openAt ?: return@LaunchedEffect
        tab = when (at.tab) {
            MeetingTab.DOCUMENTS -> TAB_DOCUMENTS
            MeetingTab.TRANSCRIPT -> TAB_TRANSCRIPT
            MeetingTab.ASK -> TAB_ASK
            MeetingTab.MINE -> TAB_MINE
        }
        at.template?.let { selectedDoc = it }
        highlightMs = at.atMs
        scrollToLine = at.atMs != null
        onOpenAtHandled()
    }
    // once the marked line is laid out, bring it into view, a little below the top
    LaunchedEffect(lineY, scrollToLine) {
        val y = lineY ?: return@LaunchedEffect
        if (!scrollToLine) return@LaunchedEffect
        scrollToLine = false
        scroll.animateScrollBy(y - viewportY - 160f)
    }

    /** a recording picked to add to this meeting, with what its file says, while the person says where it goes */
    var toAdd by remember { mutableStateOf<Pair<Uri, AudioImporter.Peek>?>(null) }
    val pickRecording = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { u -> scope.launch { toAdd = u to vm.peekAudio(u) } }
    }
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
    // a document starting to be written is the one shown
    LaunchedEffect(live?.template) { live?.template?.let { selectedDoc = it; if (tab != TAB_MINE) tab = TAB_DOCUMENTS } }

    // the details' words, in the PDF's facts and under the date of a Markdown export
    val detailLabels = DetailsLabels(
        client = stringResource(R.string.detail_client),
        project = stringResource(R.string.detail_project),
        place = stringResource(R.string.detail_place),
        tags = stringResource(R.string.detail_tags),
        colon = stringResource(R.string.details_colon),
    )
    val labels = ExportLabels(
        untitled = stringResource(R.string.untitled),
        myNotes = stringResource(R.string.my_notes),
        notes = stringResource(R.string.template_notes),
        transcript = stringResource(R.string.transcript),
        voice = stringResource(R.string.voice_label),
        details = detailLabels,
    )
    val pdfLabels = PdfLabels(kicker = stringResource(R.string.pdf_kicker), page = stringResource(R.string.pdf_page), footer = stringResource(R.string.pdf_footer))
    val factLabels = listOf(stringResource(R.string.pdf_date), stringResource(R.string.pdf_length), stringResource(R.string.pdf_kind), stringResource(R.string.pdf_written_by))
    val startLabel = stringResource(R.string.pdf_start)
    val endLabel = stringResource(R.string.pdf_end)
    val writtenBy = stringResource(R.string.pdf_written_by_value)
    val kindLabel = meeting?.kind?.let { stringResource(kindName(it)) }
    val noViewer = stringResource(R.string.no_pdf_viewer)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(meeting?.title?.ifBlank { null } ?: stringResource(R.string.untitled), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(SkyrIcons.Back, contentDescription = stringResource(R.string.back)) } },
                actions = {
                    if (meeting != null) IconButton(onClick = { sharing = true }) { Icon(SkyrIcons.Share, contentDescription = stringResource(R.string.share)) }
                    // not while it records or is processed, as in the list
                    if (meeting != null && canDelete(meeting, if (progress != null) setOf(meeting.id) else emptySet())) {
                        IconButton(onClick = { onDelete(meeting) }) { Icon(SkyrIcons.Trash, contentDescription = stringResource(R.string.delete_meeting)) }
                    }
                },
            )
        },
    ) { padding ->
        if (meeting == null) return@Scaffold
        val busy = meeting.state == MeetingState.TRANSCRIBING || meeting.state == MeetingState.VOICES || meeting.state == MeetingState.WRITING_NOTES
        val rec = recorder
        val recordingHere = rec is RecorderStatus.Recording && rec.meetingId == vm.id
        // the documents this meeting has, the notes first, and the one being written
        val docs = buildList {
            if (ui.notes.enhanced != null) add(Templates.NOTES)
            addAll(meeting.documents.map { it.template })
            live?.template?.let { if (it !in this) add(it) }
        }
        fun nameOf(id: String) = templates.firstOrNull { it.id == id }?.name ?: meeting.documents.firstOrNull { it.template == id }?.name ?: id
        val current = selectedDoc?.takeIf { it in docs } ?: docs.firstOrNull()
        val shownTab = if (tab >= 0) tab else if (ui.transcript.isEmpty() && docs.isEmpty()) TAB_MINE else TAB_DOCUMENTS

        Column(
            Modifier.padding(padding).fillMaxSize()
                .onGloballyPositioned { viewportY = it.positionInRoot().y }
                .verticalScroll(scroll).readingWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // the day and hours, set by hand by touching them (not while recording: the recorder sets them)
            val canEditTimes = meeting.state != MeetingState.RECORDING && !recordingHere
            Row(
                // a touch target of 48 dp at least, the line itself being small text
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = canEditTimes, onClickLabel = stringResource(R.string.times_edit)) { editingTimes = true },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (meeting.kind != null) Icon(kindIcon(meeting.kind), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(Dimens.IconSmall))
                Text(
                    metaLine(meeting, kindLabel, if (meeting.source == Source.AUDIO_FILE) stringResource(R.string.meta_imported) else null),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (canEditTimes) Icon(SkyrIcons.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(Dimens.IconSmall))
            }
            if (editingTimes) {
                val start = meeting.startedAt ?: meeting.createdAt
                TimesDialog(
                    startMs = start,
                    endMs = meeting.endedAt ?: (start + (meeting.transcription?.audioMs ?: DEFAULT_LENGTH_MS)),
                    onDismiss = { editingTimes = false },
                    onSave = { from, to -> vm.setTimes(from, to); editingTimes = false },
                )
            }

            toAdd?.let { (uri, file) ->
                AddRecordingDialog(file, meeting, onDismiss = { toAdd = null }, onAdd = { first -> vm.addRecording(uri, first); toAdd = null })
            }

            // its details: follow-up, client, project, place, the nature its library documents give, tags
            val natures = meeting.documents.filter { d -> vm.templateLibrary.any { it.id == d.template } }.map { it.name }
            DetailsRow(meeting, natures, onEdit = { editingDetails = true })
            if (editingDetails) {
                val vocabulary by vm.vocabulary.collectAsStateWithLifecycle()
                val discovering by vm.discovering.collectAsStateWithLifecycle()
                DetailsSheet(
                    meeting = meeting,
                    vocabulary = vocabulary,
                    discovering = discovering,
                    canDiscover = progress == null && (ui.notes.enhanced?.isNotBlank() == true || meeting.documents.isNotEmpty() || ui.notes.mine.isNotBlank()),
                    onDismiss = { editingDetails = false },
                    onSave = { vm.setDetails(it); editingDetails = false },
                    onDiscover = vm::discover,
                )
            }

            // the calendar event the meeting was held in: its title and people, if the person wants them
            var event by remember(meeting.id) { mutableStateOf<CalendarEvent?>(null) }
            LaunchedEffect(meeting.id, meeting.startedAt, meeting.calendarEvent) { event = vm.event(meeting) }
            event?.takeIf { meeting.calendarEvent == null }?.let { e ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val time = DateFormat.getTimeInstance(DateFormat.SHORT)
                        Text(stringResource(R.string.calendar_offer_title), style = MaterialTheme.typography.labelLarge)
                        Text("${e.title} · ${time.format(Date(e.begin))}–${time.format(Date(e.end))}", style = MaterialTheme.typography.titleSmall)
                        if (e.people.isNotEmpty()) Text(e.people.joinToString(", ") { it.name }, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { vm.linkEvent(e); event = null }) { Text(stringResource(R.string.calendar_use)) }
                            TextButton(onClick = { vm.linkEvent(null); event = null }) { Text(stringResource(R.string.calendar_not_this)) }
                        }
                    }
                }
            }

            // the recorder, while there is something to record: an imported file is the meeting's whole audio
            if (rec is RecorderStatus.Recording || (meeting.source == Source.RECORDING && ui.transcript.isEmpty() && !busy)) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        when {
                            recordingHere -> {
                                rec as RecorderStatus.Recording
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
                            else -> {
                                Text(stringResource(R.string.consent_reminder), style = MaterialTheme.typography.bodySmall)
                                if (rec is RecorderStatus.Failed && rec.meetingId == vm.id) Text(rec.reason, color = MaterialTheme.colorScheme.error)
                                if (micDenied) Text(stringResource(R.string.mic_denied), color = MaterialTheme.colorScheme.error)
                                Button(onClick = { askForMic.launch(permissions()) }) {
                                    Text(stringResource(if (ui.hasAudio) R.string.resume else R.string.record))
                                }
                            }
                        }
                    }
                }
            }

            Progress(meeting.state, progress, meeting.error, onRetry = vm::process, onSettings = onSettings, writing = writing)
            // a recording being added: read first, then transcribed (the progress above)
            adding?.let { p ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.add_recording_reading, (p * 100).roundToInt()))
                    LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                }
            }
            addError?.let { reason ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.add_recording_failed, reason), color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                    TextButton(onClick = vm::dismissAddError) { Text(stringResource(R.string.ok)) }
                }
            }

            // each tab as wide as its word, never cut in two by large type: the row scrolls instead
            PrimaryScrollableTabRow(selectedTabIndex = shownTab, edgePadding = 0.dp) {
                Tab(selected = shownTab == TAB_DOCUMENTS, onClick = { tab = TAB_DOCUMENTS }, text = { Text(stringResource(R.string.tab_documents), maxLines = 1, softWrap = false) })
                Tab(selected = shownTab == TAB_TRANSCRIPT, onClick = { tab = TAB_TRANSCRIPT }, text = { Text(stringResource(R.string.transcript), maxLines = 1, softWrap = false) })
                Tab(selected = shownTab == TAB_ASK, onClick = { tab = TAB_ASK }, text = { Text(stringResource(R.string.tab_ask), maxLines = 1, softWrap = false) })
                Tab(selected = shownTab == TAB_MINE, onClick = { tab = TAB_MINE }, text = { Text(stringResource(R.string.my_notes), maxLines = 1, softWrap = false) })
            }

            when (shownTab) {
                TAB_DOCUMENTS -> {
                    val canWrite = (ui.transcript.isNotEmpty() || ui.notes.mine.isNotBlank()) && !busy
                    if (docs.isEmpty()) {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(stringResource(if (canWrite) R.string.no_documents else R.string.no_documents_yet), style = MaterialTheme.typography.bodyMedium)
                                if (canWrite) Button(onClick = { choosing = true }) { Text(stringResource(R.string.choose_title)) }
                            }
                        }
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            docs.forEach { id -> FilterChip(selected = id == current, onClick = { selectedDoc = id; editing = null }, label = { Text(nameOf(id)) }) }
                            if (canWrite) AssistChip(onClick = { choosing = true }, label = { Text(stringResource(R.string.other_document)) })
                        }
                        current?.let { id ->
                            val writingThis = live?.template == id
                            val info = meeting.documents.firstOrNull { it.template == id }
                            if (!writingThis) {
                                val (took, model) = if (id == Templates.NOTES) (meeting.notesRun?.tookMs ?: 0L) to meeting.notesRun?.model else (info?.tookMs ?: 0L) to info?.model
                                if (took > 0) {
                                    val text = stringResource(R.string.document_written_in, spoken(took))
                                    Text(model?.let { "$text · $it" } ?: text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                info?.instruction?.let { Text(stringResource(R.string.document_instruction, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                            val text = if (writingThis) live?.text.orEmpty() else if (id == Templates.NOTES) ui.notes.enhanced.orEmpty() else ui.documents[id].orEmpty()
                            if (editing == id) {
                                OutlinedTextField(value = draft, onValueChange = { draft = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { vm.saveDocument(id, draft); editing = null }) { Text(stringResource(R.string.save)) }
                                    TextButton(onClick = { editing = null }) { Text(stringResource(R.string.cancel)) }
                                }
                            } else {
                                if (writingThis && text.isBlank()) Text(stringResource(R.string.state_writing_notes), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                SelectionContainer { MarkdownText(text) }
                                if (!busy) {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(onClick = { draft = text; editing = id }) { Text(stringResource(R.string.edit)) }
                                        OutlinedButton(onClick = { rewriting = id }) { Text(stringResource(R.string.rewrite_with)) }
                                        if (id != Templates.NOTES) TextButton(onClick = { deleting = id }) { Text(stringResource(R.string.delete)) }
                                    }
                                }
                            }
                        }
                    }
                }
                TAB_TRANSCRIPT -> {
                    meeting.transcription?.takeIf { it.tookMs > 0 && it.audioMs > 0 }?.let { run ->
                        val speed = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(run.audioMs.toDouble() / run.tookMs)
                        val text = stringResource(R.string.transcribed_in, spoken(run.audioMs), spoken(run.tookMs), speed)
                        Text(modelWord(graph.catalog, run.model)?.let { "$text · $it" } ?: text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (ui.transcript.isEmpty()) Text(stringResource(R.string.no_transcript), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    // the voices told apart, with how many lines each said: a tap gives one a name
                    val speakers = ui.transcript.mapNotNull { it.speaker?.takeIf { s -> s != Speakers.AUDIO } }.groupingBy { it }.eachCount()
                    if (speakers.isNotEmpty()) {
                        Text(stringResource(R.string.speakers_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            speakers.forEach { (raw, lines) ->
                                AssistChip(onClick = { renaming = raw; newName = "" }, label = { Text("${speakerName(raw)} · $lines") })
                            }
                        }
                    }
                    meeting.voicesRun?.takeIf { it.voices > 0 }?.let { run ->
                        Text(
                            pluralStringResource(R.plurals.voices_found, run.voices, run.voices, spoken(run.tookMs)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    // the line a search or a citation pointed at: the last one started by then
                    val marked = highlightMs?.let { at -> ui.transcript.indexOfLast { it.startMs <= at }.takeIf { it >= 0 } }
                    val markColor = MaterialTheme.colorScheme.secondaryContainer
                    SelectionContainer {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ui.transcript.forEachIndexed { i, s ->
                                val who = s.speaker?.takeIf { it != Speakers.AUDIO }?.let { "${speakerName(it)}: " }.orEmpty()
                                Text(
                                    "[${clock(s.startMs)}] $who${s.text}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = if (i == marked) {
                                        // the mark drawn around the line, outside it: the text doesn't move when marked
                                        Modifier
                                            .fillMaxWidth()
                                            .drawBehind {
                                                val x = 8.dp.toPx()
                                                val y = 4.dp.toPx()
                                                drawRoundRect(markColor, topLeft = Offset(-x, -y), size = Size(size.width + 2 * x, size.height + 2 * y), cornerRadius = CornerRadius(x))
                                            }
                                            .onGloballyPositioned { lineY = it.positionInRoot().y }
                                    } else Modifier,
                                )
                            }
                        }
                    }
                    val done = meeting.state == MeetingState.READY || meeting.state == MeetingState.FAILED
                    if (done && ui.hasAudio && adding == null) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            // another language, another model
                            OutlinedButton(onClick = vm::retranscribe) { Text(stringResource(R.string.retranscribe)) }
                            if (canSeparateVoices) OutlinedButton(onClick = vm::separateVoices) { Text(stringResource(R.string.separate_voices)) }
                            if (meeting.source == Source.RECORDING && rec !is RecorderStatus.Recording) {
                                OutlinedButton(onClick = { askForMic.launch(permissions()) }) { Text(stringResource(R.string.resume)) }
                            }
                            // another file of the same meeting (a second part, a second phone): one transcript, one report
                            if (rec !is RecorderStatus.Recording) {
                                OutlinedButton(onClick = { pickRecording.launch(arrayOf("audio/*")) }) {
                                    Icon(SkyrIcons.AddFile, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                                    Text(stringResource(R.string.add_recording), modifier = Modifier.padding(start = ButtonDefaults.IconSpacing))
                                }
                            }
                        }
                    }
                }
                TAB_ASK -> {
                    if (ui.transcript.isEmpty() && ui.notes.mine.isBlank()) {
                        Text(stringResource(R.string.ask_meeting_needs_transcript), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        AskThread(askVm, library = false, onOpenSource = {}, onSettings = onSettings)
                        AskBox(askVm, library = false)
                        val conversation by askVm.conversation.collectAsStateWithLifecycle()
                        val asking by askVm.live.collectAsStateWithLifecycle()
                        if (conversation?.turns?.isNotEmpty() == true && asking == null) {
                            TextButton(onClick = askVm::startOver) { Text(stringResource(R.string.ask_new)) }
                        }
                    }
                }
                else -> {
                    OutlinedTextField(
                        value = typed ?: ui.notes.mine,
                        onValueChange = { typed = it; vm.typed(it) },
                        label = { Text(stringResource(R.string.my_notes)) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp),
                    )
                    var people by remember(meeting.id) { mutableStateOf(meeting.attendees.joinToString(", ") { it.name }) }
                    OutlinedTextField(
                        value = people,
                        onValueChange = { people = it; vm.typedAttendees(it) },
                        label = { Text(stringResource(R.string.attendees)) },
                        placeholder = { Text(stringResource(R.string.attendees_hint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        renaming?.let { raw ->
            AlertDialog(
                onDismissRequest = { renaming = null },
                title = { Text(stringResource(R.string.speaker_rename_title, speakerName(raw))) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.speaker_rename_help), style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(value = newName, onValueChange = { newName = it }, singleLine = true, placeholder = { Text(stringResource(R.string.speaker_rename_hint)) })
                    }
                },
                confirmButton = {
                    TextButton(enabled = newName.isNotBlank(), onClick = { vm.renameSpeaker(raw, newName); renaming = null }) { Text(stringResource(R.string.save)) }
                },
                dismissButton = { TextButton(onClick = { renaming = null }) { Text(stringResource(R.string.cancel)) } },
            )
        }

        if (choosing) {
            ChooseSheet(
                templates = templates,
                written = docs.toSet(),
                library = vm.templateLibrary,
                title = meeting.title,
                kind = meeting.kind,
                attendees = meeting.attendees.joinToString(", ") { it.name },
                onKind = vm::setKind,
                onDismiss = { choosing = false },
                onWrite = { ids, people, instruction ->
                    choosing = false
                    vm.setAttendees(people)
                    vm.write(ids, instruction)
                    tab = TAB_DOCUMENTS
                },
            )
        }

        if (sharing) {
            val choices = docs.filter { it != live?.template }.map { it to nameOf(it) } +
                listOfNotNull(
                    (MeetingViewModel.MY_NOTES to labels.myNotes).takeIf { ui.notes.mine.isNotBlank() },
                    (MeetingViewModel.TRANSCRIPT to labels.transcript).takeIf { ui.transcript.isNotEmpty() },
                )
            ShareSheet(
                choices = choices,
                initial = setOfNotNull(current?.takeIf { it != live?.template } ?: choices.firstOrNull()?.first),
                pdfHeader = pdfHeader,
                onDismiss = { sharing = false },
                onShare = { chosen, format, header, preview ->
                    if (!preview) sharing = false
                    val names = docs.associateWith { nameOf(it) }
                    val title = meeting.title.ifBlank { labels.untitled }
                    val date = DateFormat.getDateInstance(DateFormat.LONG).format(Date(meeting.startedAt ?: meeting.createdAt))
                    val length = (meeting.durationMs ?: meeting.transcription?.audioMs)?.let { spoken(it) }
                    val app = context.applicationContext
                    when (format) {
                        ShareFormat.TEXT, ShareFormat.MARKDOWN -> {
                            val md = MarkdownExport.renderSelection(title, date, listOfNotNull(kindLabel, length).joinToString(" · "), vm.sections(chosen, names, labels), labels)
                            if (format == ShareFormat.TEXT) Sharing.sendText(context, title, md)
                            else scope.launch {
                                val file = withContext(Dispatchers.IO) { Sharing.file(app, title, "md").also { it.writeText(md) } }
                                Sharing.sendFile(context, file, "text/markdown", title)
                            }
                        }
                        ShareFormat.PDF -> {
                            vm.setPdfHeader(header)
                            val sections = vm.sections(chosen - MeetingViewModel.TRANSCRIPT, names, labels)
                            val annex = vm.sections(chosen.intersect(setOf(MeetingViewModel.TRANSCRIPT)), names, labels).firstOrNull()
                            // when the meeting began and ended, if known (a recording, or a file that says when it was made)
                            val time = DateFormat.getTimeInstance(DateFormat.SHORT)
                            val day = DateFormat.getDateInstance(DateFormat.SHORT)
                            val started = meeting.startedAt?.takeUnless { meeting.timesGuessed }
                            val ended = meeting.endedAt?.takeUnless { meeting.timesGuessed }?.takeIf { started == null || it >= started }
                            val endText = ended?.let { e ->
                                // past midnight, the end says which day
                                if (started != null && day.format(Date(started)) != day.format(Date(e))) "${day.format(Date(e))} ${time.format(Date(e))}"
                                else time.format(Date(e))
                            }
                            val facts = listOfNotNull(
                                factLabels[0] to date,
                                started?.let { startLabel to time.format(Date(it)) },
                                endText?.let { endLabel to it },
                                length?.let { factLabels[1] to it },
                                kindLabel?.let { factLabels[2] to it },
                                meeting.client?.takeIf { it.isNotBlank() }?.let { detailLabels.client to it },
                                meeting.project?.takeIf { it.isNotBlank() }?.let { detailLabels.project to it },
                                meeting.place?.takeIf { it.isNotBlank() }?.let { detailLabels.place to it },
                                factLabels[3] to writtenBy,
                            )
                            // one document alone gives the PDF its name ("DÉCISIONS"); several make meeting minutes
                            val kicker = sections.singleOrNull()?.heading ?: pdfLabels.kicker
                            scope.launch {
                                val file = withContext(Dispatchers.IO) {
                                    Sharing.file(app, title, "pdf").also {
                                        PdfMinutes(pdfLabels.copy(kicker = kicker, tags = detailLabels.tags)).write(PdfInput(header, title, facts, sections, annex, vm.pdfLogo(), meeting.tags), it)
                                    }
                                }
                                if (preview) {
                                    if (!Sharing.view(context, file, "application/pdf")) Toast.makeText(context, noViewer, Toast.LENGTH_LONG).show()
                                } else {
                                    Sharing.sendFile(context, file, "application/pdf", title)
                                }
                            }
                        }
                    }
                },
            )
        }

        rewriting?.let { id ->
            var instruction by remember(id) { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { rewriting = null },
                title = { Text(stringResource(R.string.rewrite_title, nameOf(id))) },
                text = {
                    OutlinedTextField(
                        value = instruction,
                        onValueChange = { instruction = it },
                        label = { Text(stringResource(R.string.instruction)) },
                        placeholder = { Text(stringResource(R.string.instruction_hint)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                },
                confirmButton = { TextButton(onClick = { rewriting = null; vm.write(listOf(id), instruction) }) { Text(stringResource(R.string.rewrite)) } },
                dismissButton = { TextButton(onClick = { rewriting = null }) { Text(stringResource(R.string.cancel)) } },
            )
        }

        deleting?.let { id ->
            AlertDialog(
                onDismissRequest = { deleting = null },
                title = { Text(stringResource(R.string.delete_document_title, nameOf(id))) },
                confirmButton = { TextButton(onClick = { deleting = null; selectedDoc = null; vm.deleteDocument(id) }) { Text(stringResource(R.string.delete)) } },
                dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }
}

/** "30 Nov 2026, 09:32 · 42 min · Video call · imported" */
private fun metaLine(meeting: Meeting, kind: String?, imported: String?): String {
    val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(meeting.startedAt ?: meeting.createdAt))
    val length = (meeting.durationMs ?: meeting.transcription?.audioMs)?.let { spoken(it) }
    return listOfNotNull(date, length, kind, imported).joinToString(" · ")
}

/** how a speaker is shown: "Personne 2" for a voice told apart, else the name */
@Composable
internal fun speakerName(raw: String): String =
    LABEL.matchEntire(raw)?.groupValues?.get(1)?.toIntOrNull()?.let { stringResource(R.string.voice_label, it) } ?: raw

@Composable
private fun Progress(
    state: MeetingState,
    progress: Float?,
    error: String?,
    onRetry: () -> Unit,
    onSettings: () -> Unit,
    /** how far the documents are written, once they are being written */
    writing: Float? = null,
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
        MeetingState.VOICES -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (progress != null && progress > 0f) {
                Text(stringResource(R.string.voices_percent, (progress * 100).roundToInt()))
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            } else {
                Text(stringResource(stateLabel(state)))
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        MeetingState.WRITING_NOTES -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (writing != null) {
                Text(stringResource(R.string.writing_percent, (writing * 100).roundToInt()))
                LinearProgressIndicator(progress = { writing }, modifier = Modifier.fillMaxWidth())
            } else {
                Text(stringResource(stateLabel(state)))
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        MeetingState.FAILED -> {
            val missingModel = error?.takeIf { it.startsWith(MissingModelException.MISSING_MODEL) }?.removePrefix(MissingModelException.MISSING_MODEL)
            // a phone that can't run an engine: trying again won't help
            val cannot = error == LocalTranscriber.UNAVAILABLE || error == LocalLlm.UNAVAILABLE
            val text = when {
                // the model by its level and what it is for, not by its name ("Precise", speech recognition)
                missingModel != null -> LocalContext.current.graph.catalog.byId(missingModel).let { model ->
                    stringResource(R.string.error_model_missing, model?.let { levelName(it) } ?: missingModel, model?.let { stringResource(roleName(it.role)) }.orEmpty())
                }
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

/** "1 h 02 min", "6 min 12 s", "45 s" */
internal fun spoken(ms: Long): String {
    val total = (ms + 500) / 1000
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    // non-breaking spaces: "54 min 00 s" never splits across two lines, whatever the text size
    return when {
        h > 0 -> "$h\u00A0h\u00A0${"%02d".format(m)}\u00A0min"
        m > 0 -> "$m\u00A0min\u00A0${"%02d".format(s)}\u00A0s"
        else -> "$s\u00A0s"
    }
}

/** the microphone, and on Android 13+ the notification that shows a recording is on */
private fun permissions(): Array<String> = buildList {
    add(Manifest.permission.RECORD_AUDIO)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
}.toTypedArray()
