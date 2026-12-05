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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ajilis.skyr.ImportStatus
import io.github.ajilis.skyr.R
import io.github.ajilis.skyr.core.ask.SearchHit
import io.github.ajilis.skyr.core.ask.Where
import io.github.ajilis.skyr.core.ask.fold
import io.github.ajilis.skyr.core.ask.stem
import io.github.ajilis.skyr.core.documents.Templates
import io.github.ajilis.skyr.core.model.Meeting
import io.github.ajilis.skyr.core.transcript.clock
import io.github.ajilis.skyr.core.model.MeetingState
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeetingsScreen(
    vm: MeetingsViewModel,
    onOpen: (String, OpenAt?) -> Unit,
    onSettings: () -> Unit,
    onAsk: () -> Unit,
    bottomBar: @Composable () -> Unit = {},
) {
    val meetings by vm.meetings.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val results by vm.results.collectAsStateWithLifecycle()
    val missingModels by vm.missingModels.collectAsStateWithLifecycle()
    val imports by vm.imports.collectAsStateWithLifecycle()
    // the system file picker: Skyr sees only the file the person picks, and needs no storage permission
    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::importAudio) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                actions = {
                    IconButton(enabled = imports !is ImportStatus.Running, onClick = { pickAudio.launch(arrayOf("audio/*")) }) {
                        Icon(SkyrIcons.Import, contentDescription = stringResource(R.string.import_file))
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { vm.newMeeting { onOpen(it, null) } },
                icon = { Icon(SkyrIcons.Mic, contentDescription = null) },
                text = { Text(stringResource(R.string.new_note)) },
            )
        },
        bottomBar = bottomBar,
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (missingModels.isNotEmpty()) {
                // "Parakeet TDT 0.6B v3 (0,67 GB), Qwen3 1.7B (1,83 GB)"
                val context = LocalContext.current
                val list = missingModels.joinToString(", ") { "${it.name} (${context.getString(R.string.model_size, gigabytes(it))})" }
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.models_missing_banner, list))
                        Button(onClick = onSettings) { Text(stringResource(R.string.download)) }
                    }
                }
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
            if (meetings.isNotEmpty()) {
                // search the meetings by their words; Ask is in the bottom bar
                OutlinedTextField(
                    value = query,
                    onValueChange = vm::search,
                    label = { Text(stringResource(R.string.search_hint)) },
                    leadingIcon = { Icon(SkyrIcons.Search, contentDescription = null) },
                    trailingIcon = if (query.isEmpty()) null else ({
                        IconButton(onClick = { vm.search("") }) { Icon(SkyrIcons.Close, contentDescription = stringResource(R.string.search_clear)) }
                    }),
                    singleLine = true,
                    shape = MaterialTheme.shapes.extraLarge,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            val found = results
            if (found != null) {
                if (found.isEmpty()) {
                    Text(
                        stringResource(R.string.search_nothing, query.trim()),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                    TextButton(onClick = onAsk, modifier = Modifier.padding(horizontal = 8.dp)) { Text(stringResource(R.string.search_ask_instead)) }
                } else {
                    LazyColumn {
                        items(found, key = { it.meeting.id }) { hit ->
                            SearchRow(hit, onClick = {
                                onOpen(
                                    hit.meeting.id,
                                    when (hit.where) {
                                        Where.TRANSCRIPT -> OpenAt(MeetingTab.TRANSCRIPT, hit.atMs)
                                        Where.DOCUMENT -> OpenAt(MeetingTab.DOCUMENTS, template = hit.template)
                                        Where.NOTES -> OpenAt(MeetingTab.MINE)
                                        Where.TITLE -> null
                                    },
                                )
                            })
                            HorizontalDivider()
                        }
                    }
                }
            } else if (meetings.isEmpty()) {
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
                        MeetingRow(meeting, onClick = { onOpen(meeting.id, null) })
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

/** a meeting the search found: its title and date, then the line the words are on, marked */
@Composable
private fun SearchRow(hit: SearchHit, onClick: () -> Unit) {
    val meeting = hit.meeting
    val date = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(meeting.startedAt ?: meeting.createdAt))
    val where = when (hit.where) {
        Where.TITLE -> stringResource(R.string.search_in_title)
        Where.DOCUMENT -> meeting.documents.firstOrNull { it.template == hit.template }?.name
            ?: if (hit.template == Templates.NOTES) stringResource(R.string.template_notes) else stringResource(R.string.tab_documents)
        Where.NOTES -> stringResource(R.string.my_notes)
        Where.TRANSCRIPT -> hit.atMs?.let { stringResource(R.string.search_in_transcript_at, clock(it)) } ?: stringResource(R.string.transcript)
    }
    ListItem(
        headlineContent = { Text(meeting.title.ifBlank { stringResource(R.string.untitled) }, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                Text("$date · $where", style = MaterialTheme.typography.bodySmall)
                if (hit.where != Where.TITLE) Text(marked(hit.snippet, hit.words), maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

/** the words searched for in bold, accents and plurals aside */
private fun marked(text: String, words: List<String>): AnnotatedString = buildAnnotatedString {
    var at = 0
    for (m in Regex("[\\p{L}\\p{N}]+").findAll(text)) {
        append(text.substring(at, m.range.first))
        val w = fold(m.value)
        if (words.any { q -> stem(w) == stem(q) || (q.length >= 2 && w.startsWith(q)) }) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(m.value) }
        else append(m.value)
        at = m.range.last + 1
    }
    append(text.substring(at))
}

@StringRes
fun stateLabel(state: MeetingState): Int = when (state) {
    MeetingState.DRAFT -> R.string.state_draft
    MeetingState.RECORDING -> R.string.state_recording
    MeetingState.STOPPED -> R.string.state_stopped
    MeetingState.TRANSCRIBING -> R.string.state_transcribing
    MeetingState.VOICES -> R.string.state_voices
    MeetingState.WRITING_NOTES -> R.string.state_writing_notes
    MeetingState.READY -> R.string.state_ready
    MeetingState.FAILED -> R.string.state_failed
}
