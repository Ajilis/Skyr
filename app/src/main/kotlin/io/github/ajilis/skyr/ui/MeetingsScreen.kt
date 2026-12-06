package io.github.ajilis.skyr.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ajilis.skyr.ImportStatus
import io.github.ajilis.skyr.R
import io.github.ajilis.skyr.ui.theme.readingWidth
import io.github.ajilis.skyr.canDelete
import io.github.ajilis.skyr.core.ask.SearchHit
import io.github.ajilis.skyr.core.ask.Where
import io.github.ajilis.skyr.core.ask.fold
import io.github.ajilis.skyr.core.ask.stem
import io.github.ajilis.skyr.core.documents.Templates
import io.github.ajilis.skyr.core.model.Meeting
import io.github.ajilis.skyr.core.model.FollowUp
import io.github.ajilis.skyr.core.details.Tags
import io.github.ajilis.skyr.core.transcript.clock
import io.github.ajilis.skyr.core.model.MeetingState
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch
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
    val working by vm.working.collectAsStateWithLifecycle()
    // the row slid open on its bin, if any: one at a time, and touching any row slides it back
    var openRow by remember { mutableStateOf<String?>(null) }

    // filters over the list: tags (all of those picked) and where the follow-up stands
    var tagFilter by remember { mutableStateOf(emptySet<String>()) }
    var followFilter by remember { mutableStateOf<FollowUp?>(null) }
    val tagsInUse = remember(meetings) { meetings.flatMap { it.tags }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key } }
    val followUpsInUse = remember(meetings) { FollowUp.entries.filter { f -> meetings.any { it.followUp == f } } }
    fun kept(m: Meeting) = tagFilter.all { t -> m.tags.any { Tags.same(it, t) } } && (followFilter == null || m.followUp == followFilter)
    val filtering = tagFilter.isNotEmpty() || followFilter != null
    val swipe = { meeting: Meeting -> RowSwipe(
        enabled = canDelete(meeting, working),
        open = openRow == meeting.id,
        onOpenChange = { open -> openRow = if (open) meeting.id else openRow.takeIf { it != meeting.id } },
        onDelete = { openRow = null; vm.delete(meeting) },
    ) }
    /** touching a row while one is slid open only slides it back */
    fun touch(open: () -> Unit) { if (openRow != null) openRow = null else open() }

    // a deleted meeting can come back for a few seconds ("Undo"); then it is deleted for good
    val snackbar = remember { SnackbarHostState() }
    val deleted by vm.deleted.collectAsStateWithLifecycle()
    val deletedText = deleted?.let { stringResource(R.string.meeting_deleted, it.title.ifBlank { stringResource(R.string.untitled) }) }
    val undo = stringResource(R.string.undo)
    LaunchedEffect(deleted?.id) {
        val text = deletedText ?: return@LaunchedEffect
        when (snackbar.showSnackbar(text, actionLabel = undo, duration = SnackbarDuration.Long)) {
            SnackbarResult.ActionPerformed -> vm.undoDelete()
            SnackbarResult.Dismissed -> vm.commitDelete()
        }
    }
    // leaving the list ends its "Undo"; turning the phone doesn't
    val activity = LocalContext.current as? Activity
    DisposableEffect(vm) { onDispose { if (activity?.isChangingConfigurations != true) vm.commitDelete() } }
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
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        // one list for everything, the card and the search box included: in landscape or with large text they scroll
        // away instead of leaving no room for the meetings; the bottom stays clear of the floating button
        LazyColumn(Modifier.padding(padding).fillMaxSize().readingWidth(), contentPadding = PaddingValues(bottom = FAB_CLEARANCE)) {
            if (missingModels.isNotEmpty()) item(key = "models") {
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
                is ImportStatus.Running -> item(key = "import") {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(stringResource(R.string.importing, (status.progress * 100).roundToInt()), style = MaterialTheme.typography.bodyMedium)
                        LinearProgressIndicator(progress = { status.progress }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    }
                }
                is ImportStatus.Failed -> item(key = "import") {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.import_failed, status.reason), color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                        TextButton(onClick = vm::dismissImportError) { Text(stringResource(R.string.close)) }
                    }
                }
                ImportStatus.Idle -> Unit
            }
            if (meetings.isNotEmpty()) item(key = "search") {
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
            if (meetings.isNotEmpty() && (tagsInUse.isNotEmpty() || followUpsInUse.isNotEmpty())) item(key = "filters") {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(followUpsInUse, key = { "f-$it" }) { f ->
                        FilterChip(
                            selected = followFilter == f,
                            onClick = { followFilter = if (followFilter == f) null else f },
                            label = { Text(stringResource(followUpName(f))) },
                            leadingIcon = { Icon(followUpIcon(f), contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) },
                        )
                    }
                    items(tagsInUse, key = { "t-$it" }) { t ->
                        val on = tagFilter.any { Tags.same(it, t) }
                        val look = tagLook(t)
                        FilterChip(
                            selected = on,
                            onClick = { tagFilter = if (on) tagFilter.filterNot { Tags.same(it, t) }.toSet() else tagFilter + t },
                            label = { Text(t) },
                            colors = tagFilterColors(look),
                            border = tagFilterBorder(look, on),
                            leadingIcon = if (on) {
                                { Icon(SkyrIcons.Check, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }
                            } else null,
                        )
                    }
                }
            }
            val found = results?.filter { kept(it.meeting) }
            val shown = meetings.filter(::kept)
            when {
                filtering && (found ?: shown).isEmpty() -> item(key = "filtered") {
                    Column {
                        Text(stringResource(R.string.filters_none), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                        TextButton(onClick = { tagFilter = emptySet(); followFilter = null }, modifier = Modifier.padding(horizontal = 8.dp)) { Text(stringResource(R.string.filters_clear)) }
                    }
                }
                found != null && found.isEmpty() -> item(key = "nothing") {
                    Column {
                        Text(
                            stringResource(R.string.search_nothing, query.trim()),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                        TextButton(onClick = onAsk, modifier = Modifier.padding(horizontal = 8.dp)) { Text(stringResource(R.string.search_ask_instead)) }
                    }
                }
                found != null -> items(found, key = { it.meeting.id }) { hit ->
                    val at = when (hit.where) {
                        Where.TRANSCRIPT -> OpenAt(MeetingTab.TRANSCRIPT, hit.atMs)
                        Where.DOCUMENT -> OpenAt(MeetingTab.DOCUMENTS, template = hit.template)
                        Where.NOTES -> OpenAt(MeetingTab.MINE)
                        Where.TITLE, Where.DETAILS -> null
                    }
                    Column(Modifier.animateItem()) {
                        SwipeToDelete(swipe(hit.meeting)) {
                            SearchRow(hit, onClick = { touch { onOpen(hit.meeting.id, at) } })
                        }
                        HorizontalDivider()
                    }
                }
                meetings.isEmpty() -> item(key = "empty") {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 64.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(stringResource(R.string.empty_title), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.empty_body), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                else -> items(shown, key = { it.id }) { meeting ->
                    Column(Modifier.animateItem()) {
                        SwipeToDelete(swipe(meeting)) {
                            MeetingRow(meeting, onClick = { touch { onOpen(meeting.id, null) } })
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

/** how a row slides onto its bin: whether it can, whether it is open, and what its bin does */
private class RowSwipe(val enabled: Boolean, val open: Boolean, val onOpenChange: (Boolean) -> Unit, val onDelete: () -> Unit)

/** how far a row slides to show its bin */
private val BIN_WIDTH = 88.dp
/** room under the last row, so the floating "New note" button never covers it (56 dp tall, 16 dp from the edge) */
private val FAB_CLEARANCE = 96.dp
/** a flick faster than this, per second, opens or closes a row however far it went */
private val FLING = 600.dp

/**
 * A row that slides to the left onto a bin; touching the bin deletes the meeting. The row stays open until it slides
 * back (the screen keeps one open at a time). With TalkBack, "Delete note" is an action of the row.
 */
@Composable
private fun SwipeToDelete(swipe: RowSwipe, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val reveal = with(density) { BIN_WIDTH.toPx() }
    val fling = with(density) { FLING.toPx() }
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    // another row opened, a row was touched, or the meeting can't be deleted any more: it slides back
    LaunchedEffect(swipe.open, swipe.enabled) { offset.animateTo(if (swipe.open && swipe.enabled) -reveal else 0f) }
    val label = stringResource(R.string.delete_meeting)
    Box(Modifier.fillMaxWidth()) {
        if (offset.value < 0f) {
            // behind the row, uncovered as it slides: the bin, on the right
            Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.error)) {
                Box(
                    Modifier.align(AbsoluteAlignment.CenterRight).width(BIN_WIDTH).fillMaxHeight()
                        .clickable(onClickLabel = label, onClick = swipe.onDelete),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(SkyrIcons.Trash, contentDescription = label, tint = MaterialTheme.colorScheme.onError)
                }
            }
        }
        Box(
            Modifier
                .absoluteOffset { IntOffset(offset.value.roundToInt(), 0) }
                .draggable(
                    state = rememberDraggableState { delta -> scope.launch { offset.snapTo((offset.value + delta).coerceIn(-reveal, 0f)) } },
                    orientation = Orientation.Horizontal,
                    enabled = swipe.enabled,
                    onDragStopped = { velocity ->
                        val opened = when {
                            velocity < -fling -> true
                            velocity > fling -> false
                            else -> offset.value < -reveal / 2
                        }
                        swipe.onOpenChange(opened)
                        scope.launch { offset.animateTo(if (opened) -reveal else 0f) }
                    },
                )
                .semantics { if (swipe.enabled) customActions = listOf(CustomAccessibilityAction(label) { swipe.onDelete(); true }) },
        ) { content() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MeetingRow(meeting: Meeting, onClick: () -> Unit) {
    val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(meeting.startedAt ?: meeting.createdAt))
    ListItem(
        leadingContent = { KindBadge(meeting.kind) },
        headlineContent = { Text(meeting.title.ifBlank { stringResource(R.string.untitled) }) },
        supportingContent = {
            Column {
                Text("$date · ${stringResource(stateLabel(meeting.state))}")
                // its details, when it has some: "À traiter · Dupont SA · Atlas", then its tags in their colours
                val details = listOfNotNull(meeting.followUp?.let { stringResource(followUpName(it)) }, meeting.client, meeting.project)
                    .filter { it.isNotBlank() }.joinToString(" · ")
                if (details.isNotEmpty()) Text(details, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (meeting.tags.isNotEmpty()) {
                    // one line of them: those that don't fit wait for the meeting itself
                    FlowRow(maxLines = 1, horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 4.dp)) {
                        meeting.tags.forEach { TagPill(it) }
                    }
                }
            }
        },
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
        Where.DETAILS -> stringResource(R.string.details_title)
        Where.DOCUMENT -> meeting.documents.firstOrNull { it.template == hit.template }?.name
            ?: if (hit.template == Templates.NOTES) stringResource(R.string.template_notes) else stringResource(R.string.tab_documents)
        Where.NOTES -> stringResource(R.string.my_notes)
        Where.TRANSCRIPT -> hit.atMs?.let { stringResource(R.string.search_in_transcript_at, clock(it)) } ?: stringResource(R.string.transcript)
    }
    ListItem(
        leadingContent = { KindBadge(meeting.kind) },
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
