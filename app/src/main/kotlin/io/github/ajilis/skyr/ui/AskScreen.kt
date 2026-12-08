package io.github.ajilis.skyr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ajilis.skyr.LiveAsk
import io.github.ajilis.skyr.R
import io.github.ajilis.skyr.graph
import androidx.compose.ui.platform.LocalContext
import io.github.ajilis.skyr.ui.theme.readingWidth
import io.github.ajilis.skyr.core.ask.AskStep
import io.github.ajilis.skyr.core.ask.AskTurn
import io.github.ajilis.skyr.core.ask.Source
import io.github.ajilis.skyr.core.ask.citedIn
import io.github.ajilis.skyr.core.engine.MissingModelException
import io.github.ajilis.skyr.core.transcript.clock
import io.github.ajilis.skyr.llm.LocalLlm
import java.text.DateFormat
import java.util.Date

/** Ask across every meeting: the conversation, a question box, and the past chats. One of the bottom bar's places. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AskScreen(vm: AskViewModel, onOpenSource: (Source) -> Unit, onSettings: () -> Unit, bottomBar: @Composable () -> Unit = {}) {
    val history by vm.history.collectAsStateWithLifecycle()
    val conversation by vm.conversation.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    var showHistory by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    // the latest words in view as they are written
    LaunchedEffect(conversation?.turns?.size, live?.progress?.answer?.length, live?.progress?.step) { scroll.animateScrollTo(scroll.maxValue) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.ask_title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                actions = {
                    if (history.isNotEmpty()) IconButton(onClick = { showHistory = true }) { Icon(SkyrIcons.History, contentDescription = stringResource(R.string.ask_history)) }
                    IconButton(enabled = conversation != null && live == null, onClick = vm::startOver) {
                        Icon(SkyrIcons.Add, contentDescription = stringResource(R.string.ask_new_conversation))
                    }
                },
            )
        },
        bottomBar = bottomBar,
    ) { padding ->
        // the bottom bar's room is taken already: the keyboard pushes the question box up by the rest only
        Column(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().readingWidth().imePadding()) {
            Column(Modifier.weight(1f).verticalScroll(scroll).padding(16.dp)) {
                AskThread(vm, library = true, onOpenSource = onOpenSource, onSettings = onSettings)
            }
            AskBox(vm, library = true, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }
    }

    if (showHistory) {
        AlertDialog(
            onDismissRequest = { showHistory = false },
            title = { Text(stringResource(R.string.ask_history)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(history, key = { it.id }) { c ->
                        ListItem(
                            headlineContent = { Text(c.title.ifBlank { stringResource(R.string.untitled) }, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(c.updatedAt))) },
                            trailingContent = { TextButton(onClick = { vm.delete(c.id) }) { Text(stringResource(R.string.delete)) } },
                            modifier = Modifier.clickable { vm.open(c.id); showHistory = false },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showHistory = false }) { Text(stringResource(R.string.close)) } },
        )
    }
}

/**
 * A conversation with Ask, as a plain column (it sits in a scrolling screen): the turns, the answer being written, and
 * what went wrong. [library]: across meetings (answers cite their sources), else about one meeting.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun AskThread(vm: AskViewModel, library: Boolean, onOpenSource: (Source) -> Unit, onSettings: () -> Unit) {
    val conversation by vm.conversation.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val semantic by vm.semantic.collectAsStateWithLifecycle()
    val waiting by vm.waiting.collectAsStateWithLifecycle()
    var shown by remember { mutableStateOf<Source?>(null) }
    val turns = conversation?.turns.orEmpty()

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (turns.isEmpty() && live == null) {
            Text(
                stringResource(if (library) R.string.ask_intro else R.string.ask_meeting_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val ideas = if (library) listOf(R.string.ask_idea_actions, R.string.ask_idea_decided, R.string.ask_idea_recap)
                else listOf(R.string.ask_idea_meeting_decisions, R.string.ask_idea_meeting_who, R.string.ask_idea_meeting_email)
                ideas.forEach { idea ->
                    val text = stringResource(idea)
                    SuggestionChip(onClick = { vm.ask(text) }, label = { Text(text) })
                }
            }
            if (library && !semantic && vm.embeddingModel != null) {
                Text(
                    stringResource(R.string.ask_words_only, gigabytes(vm.embeddingModel)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = onSettings) { Text(stringResource(R.string.settings)) }
            }
        }
        turns.forEach { turn -> TurnView(turn.question, turn.answer, turn.sources, turn, null, library, waiting) { shown = it } }
        live?.let { l ->
            val cited = citedIn(l.progress.answer).toSet()
            TurnView(l.question, l.progress.answer, l.progress.sources.filter { it.n in cited }, null, l, library, waiting) { shown = it }
        }
        error?.let { e ->
            val missing = e.startsWith(MissingModelException.MISSING_MODEL)
            Text(
                when {
                    missing -> stringResource(R.string.ask_model_missing)
                    e == LocalLlm.UNAVAILABLE -> stringResource(R.string.notes_unavailable)
                    else -> stringResource(R.string.ask_failed, e)
                },
                color = MaterialTheme.colorScheme.error,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (missing) Button(onClick = onSettings) { Text(stringResource(R.string.settings)) }
                TextButton(onClick = vm::dismissError) { Text(stringResource(R.string.close)) }
            }
        }
    }

    shown?.let { source ->
        ModalBottomSheet(onDismissRequest = { shown = null }) {
            Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(source.title.ifBlank { stringResource(R.string.untitled) }, style = MaterialTheme.typography.titleMedium)
                Text(sourcePlace(source), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SelectionContainer {
                    Text(
                        source.excerpt,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                    )
                }
                Button(onClick = { shown = null; onOpenSource(source) }) { Text(stringResource(R.string.ask_open_meeting)) }
            }
        }
    }
}

/** one question and its answer; [saved] once it is done, [live] while it is written */
@OptIn(ExperimentalLayoutApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun TurnView(
    question: String,
    answer: String,
    sources: List<Source>,
    saved: AskTurn?,
    live: LiveAsk?,
    library: Boolean,
    waiting: Boolean,
    onSource: (Source) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // the question, on the right, as in a chat
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Text(
                question,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        if (live != null && answer.isBlank()) {
            val p = live.progress
            Text(
                when {
                    waiting && p.step == AskStep.SEARCHING -> stringResource(R.string.ask_waiting)
                    p.step == AskStep.SEARCHING -> stringResource(if (library) R.string.ask_searching else R.string.ask_reading_meeting)
                    p.step == AskStep.READING -> pluralStringResource(R.plurals.ask_reading, p.meetings, p.meetings)
                    else -> stringResource(R.string.ask_writing)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (answer.isNotBlank()) SelectionContainer { MarkdownText(answer) }
        if (saved != null && saved.answer.isBlank() && !saved.stopped) {
            Text(stringResource(R.string.ask_no_answer), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (sources.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                sources.forEach { s ->
                    AssistChip(
                        onClick = { onSource(s) },
                        label = { Text("[${s.n}] ${s.title.ifBlank { stringResource(R.string.untitled) }}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        }
        saved?.let { t ->
            val parts = listOfNotNull(
                stringResource(R.string.ask_stopped).takeIf { t.stopped },
                modelWord(LocalContext.current.graph.catalog, t.model),
                t.tookMs?.takeIf { it > 0 && !t.stopped }?.let { spoken(it) },
            )
            if (parts.isNotEmpty()) Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** the question box: a question, then Send, or Stop while the answer is written */
@Composable
fun AskBox(vm: AskViewModel, library: Boolean, modifier: Modifier = Modifier) {
    val live by vm.live.collectAsStateWithLifecycle()
    var question by rememberSaveable { mutableStateOf("") }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = question,
            onValueChange = { question = it },
            label = { Text(stringResource(R.string.ask_label)) },
            placeholder = { Text(stringResource(if (library) R.string.ask_hint else R.string.ask_meeting_hint)) },
            maxLines = 4,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.weight(1f),
        )
        if (live != null) {
            FilledTonalIconButton(onClick = vm::stop, modifier = Modifier.size(52.dp)) { Icon(SkyrIcons.Stop, contentDescription = stringResource(R.string.ask_stop)) }
        } else {
            FilledIconButton(
                enabled = question.isNotBlank(),
                onClick = { vm.ask(question.trim()); question = "" },
                modifier = Modifier.size(52.dp),
            ) { Icon(SkyrIcons.Send, contentDescription = stringResource(R.string.ask_send)) }
        }
    }
}

/** "1 déc. 2026 · à 4:05" or "1 déc. 2026 · notes" */
@Composable
private fun sourcePlace(s: Source): String {
    val day = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(s.startedAt))
    return "$day · " + (s.atMs?.let { stringResource(R.string.ask_at, clock(it)) } ?: stringResource(R.string.ask_from_notes))
}
