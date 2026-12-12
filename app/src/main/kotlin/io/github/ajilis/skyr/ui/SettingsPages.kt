package io.github.ajilis.skyr.ui

import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ajilis.skyr.BackupStatus
import io.github.ajilis.skyr.DownloadRefusal
import io.github.ajilis.skyr.DownloadStatus
import io.github.ajilis.skyr.LogoChoice
import io.github.ajilis.skyr.R
import io.github.ajilis.skyr.core.backup.Backup
import io.github.ajilis.skyr.core.catalog.ModelEntry
import io.github.ajilis.skyr.core.catalog.Role
import io.github.ajilis.skyr.core.documents.Template
import io.github.ajilis.skyr.core.documents.Templates
import io.github.ajilis.skyr.ui.theme.Dimens
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// ---- Models ----------------------------------------------------------------------------------------------------

/**
 * The AI models: Wi-Fi only (for every download) first, then those a meeting needs, then the optional ones; each
 * row by its role, its level and size, its power where there is a choice, and where it stands. A row opens its role's
 * page. No model is named here: the names are in About › Licenses.
 */
@Composable
fun ModelsPage(vm: SettingsViewModel, onOpen: (SettingsPage) -> Unit) {
    val language by vm.language.collectAsStateWithLifecycle()
    val wifiOnly by vm.wifiOnly.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val installed by vm.installed.collectAsStateWithLifecycle()
    val notesModel by vm.notesModel.collectAsStateWithLifecycle()

    SettingsGroup {
        SwitchRow(
            title = stringResource(R.string.wifi_only),
            help = stringResource(R.string.wifi_only_help, gigabytes(vm.installedGB(installed))),
            checked = wifiOnly,
            onChange = vm::setWifiOnly,
        )
    }

    GroupTitle(stringResource(R.string.models_essential))
    SettingsGroup {
        ModelSummaryRow(SkyrIcons.Mic, vm.neededModel(language), installed, downloads) { onOpen(SettingsPage.SPEECH) }
        HorizontalDivider()
        ModelSummaryRow(SkyrIcons.Edit, notesModel, installed, downloads, recommended = notesModel.id == vm.recommendedNotesModel.id) { onOpen(SettingsPage.NOTES) }
    }

    if (vm.embeddingModel != null || vm.voicesModel != null) {
        GroupTitle(stringResource(R.string.models_optional))
        SettingsGroup {
            vm.embeddingModel?.let { model ->
                ModelSummaryRow(SkyrIcons.Search, model, installed, downloads, quiet = true) { onOpen(SettingsPage.SEARCH) }
            }
            if (vm.embeddingModel != null && vm.voicesModel != null) HorizontalDivider()
            vm.voicesModel?.let { model ->
                ModelSummaryRow(SkyrIcons.Voices, model, installed, downloads, quiet = true) { onOpen(SettingsPage.VOICES) }
            }
        }
    }

    Text(stringResource(R.string.models_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(stringResource(R.string.models_names_where), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** a role's model in use: "Speech recognition · Precise · 0.67 GB", its power, and where it stands */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelSummaryRow(
    icon: ImageVector,
    model: ModelEntry,
    installed: Set<String>,
    downloads: Map<String, DownloadStatus>,
    recommended: Boolean = false,
    quiet: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick, role = SemanticsRole.Button)
            .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        RowIcon(icon, quiet)
        Column(Modifier.weight(1f)) {
            Text(stringResource(roleTitle(model.role)), style = MaterialTheme.typography.titleMedium)
            Text(
                "${levelName(model)} · ${stringResource(R.string.model_size, gigabytes(model))}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            levelOf(model).power?.let { PowerGauge(it, Modifier.padding(top = 6.dp)) }
            FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StateChip(model, installed, downloads)
                if (recommended) LabelChip(stringResource(R.string.chip_recommended), ChipTone.INFO)
            }
        }
        Icon(SkyrIcons.Next, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** installed, downloading (how far), or to download */
@Composable
private fun StateChip(model: ModelEntry, installed: Set<String>, downloads: Map<String, DownloadStatus>) {
    val status = downloads[model.id]
    when {
        model.id in installed -> LabelChip(stringResource(R.string.model_installed), ChipTone.GOOD)
        status is DownloadStatus.Running -> {
            val total = status.total
            val percent = if (total != null && total > 0) (status.done * 100 / total).toInt() else 0
            LabelChip(stringResource(R.string.chip_downloading, percent), ChipTone.INFO)
        }
        else -> LabelChip(stringResource(R.string.chip_to_download), ChipTone.ATTENTION)
    }
}

/**
 * One role's models to choose from: speech (by the meetings' language), notes (by power and the phone's memory),
 * search and voices (one each). Each by its level, power and size, with what it is good for.
 */
@Composable
fun RoleModelsPage(role: Role, vm: SettingsViewModel, actions: ModelActions) {
    val language by vm.language.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val installed by vm.installed.collectAsStateWithLifecycle()
    val notesModel by vm.notesModel.collectAsStateWithLifecycle()
    val indexing by vm.indexing.collectAsStateWithLifecycle()

    when (role) {
        Role.ASR -> {
            if (!vm.speechAvailable) ErrorText(stringResource(R.string.speech_unavailable))
            Text(stringResource(R.string.language_help), style = MaterialTheme.typography.bodyMedium)
        }
        Role.NOTES -> {
            if (!vm.notesAvailable) ErrorText(stringResource(R.string.notes_unavailable))
            Text(stringResource(R.string.notes_power_help), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.notes_models_help, vm.ramGB), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Role.EMBEDDING -> Text(stringResource(R.string.search_models_help), style = MaterialTheme.typography.bodyMedium)
        Role.VOICES -> {
            if (!vm.voicesAvailable) ErrorText(stringResource(R.string.voices_unavailable))
            Text(stringResource(R.string.voices_help), style = MaterialTheme.typography.bodyMedium)
        }
    }

    val models = when (role) {
        Role.ASR -> vm.speechModels
        Role.NOTES -> vm.notesModels
        Role.EMBEDDING -> listOfNotNull(vm.embeddingModel)
        Role.VOICES -> listOfNotNull(vm.voicesModel)
    }
    val needed = vm.neededModel(language)
    models.forEach { model ->
        val inUse = role == Role.NOTES && model.id == notesModel.id
        ModelCard(
            model = model,
            about = aboutOf(model),
            badges = when (role) {
                Role.ASR -> listOfNotNull((stringResource(R.string.chip_for_meetings) to ChipTone.GOOD).takeIf { model.id == needed.id })
                Role.NOTES -> listOfNotNull(
                    (stringResource(R.string.chip_in_use) to ChipTone.GOOD).takeIf { inUse },
                    (stringResource(R.string.chip_recommended) to ChipTone.INFO).takeIf { model.id == vm.recommendedNotesModel.id },
                )
                else -> listOf(stringResource(R.string.model_optional) to ChipTone.NEUTRAL)
            },
            warning = stringResource(R.string.model_too_big).takeIf { role == Role.NOTES && vm.tooBig(model) },
            installed = model.id in installed,
            status = downloads[model.id],
            refusal = actions.refusals[model.id],
            onDownload = { actions.download(model) },
            onDelete = { actions.delete(model) },
            onUse = if (role == Role.NOTES && !inUse) ({ vm.useNotesModel(model) }) else null,
        )
    }

    if (role == Role.EMBEDDING) {
        indexing?.let { (done, all) ->
            Text(stringResource(R.string.indexing, done, all), style = MaterialTheme.typography.bodySmall)
            LinearProgressIndicator(progress = { if (all > 0) done.toFloat() / all else 0f }, modifier = Modifier.fillMaxWidth())
        }
    }
    Text(stringResource(R.string.models_names_where), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** what a model is good for, without its name */
@StringRes
private fun aboutOf(model: ModelEntry): Int = when {
    model.id.startsWith("parakeet") -> R.string.model_parakeet_about
    model.id.startsWith("whisper") -> R.string.model_whisper_about
    model.id == "qwen3-1.7b" -> R.string.model_qwen_about
    model.id == "lfm3-1.7b" -> R.string.model_lfm3_about
    model.id == "ministral-3-3b" -> R.string.model_ministral_about
    model.id == "gemma-4-e2b" -> R.string.model_e2b_about
    model.id == "gemma-4-e4b" -> R.string.model_e4b_about
    model.role == Role.VOICES -> R.string.model_titanet_about
    else -> R.string.model_embedding_about
}

/** one model to choose: its level, power, size and use, its badges, then use, download (how far) or delete it */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelCard(
    model: ModelEntry,
    @StringRes about: Int,
    /** "For your meetings", "In use", "Recommended"… */
    badges: List<Pair<String, ChipTone>>,
    installed: Boolean,
    status: DownloadStatus?,
    refusal: DownloadRefusal?,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
    warning: String? = null,
    /** makes this the model in use; null when it already is, or there is no choice */
    onUse: (() -> Unit)? = null,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(levelName(model), style = MaterialTheme.typography.titleMedium)
            levelOf(model).power?.let { PowerGauge(it) }
            Text(stringResource(R.string.model_level_about, gigabytes(model), stringResource(about)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (badges.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    badges.forEach { (text, tone) -> LabelChip(text, tone) }
                }
            }
            warning?.let { Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(SkyrIcons.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            } }
            onUse?.let { use -> OutlinedButton(onClick = use) { Text(stringResource(R.string.use_model)) } }
            when {
                installed -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.model_installed), modifier = Modifier.weight(1f))
                    TextButton(onClick = onDelete) { Text(stringResource(R.string.delete)) }
                }
                status is DownloadStatus.Running -> {
                    if (status.retrying) Text(stringResource(R.string.download_retrying), style = MaterialTheme.typography.bodySmall)
                    val total = status.total
                    if (total != null && total > 0) {
                        LinearProgressIndicator(progress = { status.done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
                        Text(stringResource(R.string.downloading, (status.done / MB).toInt(), (total / MB).toInt()), style = MaterialTheme.typography.bodySmall)
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
                else -> {
                    if (status is DownloadStatus.Failed) ErrorText(stringResource(R.string.download_failed, status.reason))
                    refusal?.let { ErrorText(stringResource(refusalText(it))) }
                    Button(onClick = onDownload) { Text(stringResource(if (status is DownloadStatus.Failed) R.string.retry else R.string.download)) }
                }
            }
        }
    }
}

@StringRes
private fun refusalText(refusal: DownloadRefusal) = when (refusal) {
    DownloadRefusal.OFFLINE -> R.string.refusal_offline
    DownloadRefusal.METERED -> R.string.refusal_metered
    DownloadRefusal.NO_SPACE -> R.string.refusal_no_space
}

enum class ChipTone { GOOD, INFO, ATTENTION, NEUTRAL }

/** a short label on a tinted pill: "Installed", "Recommended", "To download" */
@Composable
fun LabelChip(text: String, tone: ChipTone) {
    val (container, content) = when (tone) {
        ChipTone.GOOD -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        ChipTone.INFO -> MaterialTheme.colorScheme.surface to MaterialTheme.colorScheme.primary
        ChipTone.ATTENTION -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        ChipTone.NEUTRAL -> MaterialTheme.colorScheme.surface to MaterialTheme.colorScheme.onSurfaceVariant
    }
    // on a card's tint, the pale ones need an outline to show
    val outline = if (tone == ChipTone.INFO || tone == ChipTone.NEUTRAL) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null
    Surface(shape = RoundedCornerShape(8.dp), color = container, contentColor = content, border = outline) {
        Text(text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
    }
}

// ---- Meetings ---------------------------------------------------------------------------------------------------

/**
 * The meetings: their language and the calendar, then what Skyr does by itself after each transcription, in one
 * place: tell the voices apart, find the tags and details, write the documents set to Auto.
 */
@Composable
fun MeetingsSettingsPage(vm: SettingsViewModel, onOpen: (SettingsPage) -> Unit) {
    val language by vm.language.collectAsStateWithLifecycle()
    val calendarOn by vm.calendarOn.collectAsStateWithLifecycle()
    val voicesOn by vm.voicesOn.collectAsStateWithLifecycle()
    val detailsOn by vm.detailsOn.collectAsStateWithLifecycle()
    val templates by vm.templates.collectAsStateWithLifecycle()
    val autoTemplates by vm.autoTemplates.collectAsStateWithLifecycle()
    val askCalendar = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> vm.setCalendarOn(granted) }
    var pickingLanguage by rememberSaveable { mutableStateOf(false) }

    SettingsGroup {
        SettingsRow(SkyrIcons.Language, stringResource(R.string.meeting_language), languageName(language), selected = false, onClick = { pickingLanguage = true })
        HorizontalDivider()
        SwitchRow(
            icon = SkyrIcons.Calendar,
            title = stringResource(R.string.calendar_switch),
            help = stringResource(R.string.calendar_help),
            checked = calendarOn && vm.calendarAllowed(),
            onChange = { on ->
                if (!on) vm.setCalendarOn(false)
                else if (vm.calendarAllowed()) vm.setCalendarOn(true)
                else askCalendar.launch(Manifest.permission.READ_CALENDAR)
            },
        )
    }
    Text(stringResource(R.string.language_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        GroupTitle(stringResource(R.string.after_transcription))
        Text(stringResource(R.string.after_transcription_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SettingsGroup {
        SwitchRow(icon = SkyrIcons.Voices, title = stringResource(R.string.voices_switch), help = stringResource(R.string.voices_switch_help), checked = voicesOn, onChange = vm::setVoicesOn)
        HorizontalDivider()
        SwitchRow(icon = SkyrIcons.Tag, title = stringResource(R.string.details_switch), help = stringResource(R.string.details_switch_help), checked = detailsOn, onChange = vm::setDetailsOn)
        HorizontalDivider()
        SettingsRow(
            SkyrIcons.Templates,
            stringResource(R.string.auto_documents),
            summary = templates.filter { it.id in autoTemplates }.joinToString(", ") { it.name }.ifEmpty { stringResource(R.string.auto_documents_none) },
            selected = false,
            onClick = { onOpen(SettingsPage.TEMPLATES) },
        )
    }

    if (pickingLanguage) {
        AlertDialog(
            onDismissRequest = { pickingLanguage = false },
            title = { Text(stringResource(R.string.meeting_language)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(listOf<String?>(null) + vm.languages) { code ->
                        Row(
                            Modifier.fillMaxWidth().clickable { vm.setLanguage(code); pickingLanguage = false }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = code == language, onClick = { vm.setLanguage(code); pickingLanguage = false })
                            Text(languageName(code))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickingLanguage = false }) { Text(stringResource(R.string.close)) } },
        )
    }
}

// ---- Document templates ------------------------------------------------------------------------------------------

/** the person's templates (Auto or on demand, new, imported), then the library's, turned on or off */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TemplatesPage(vm: SettingsViewModel) {
    val templates by vm.templates.collectAsStateWithLifecycle()
    val autoTemplates by vm.autoTemplates.collectAsStateWithLifecycle()
    val libraryOn by vm.libraryOn.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    /** a template of the person's own being made or changed */
    var editingTemplate by remember { mutableStateOf<Template?>(null) }
    // templates from a file: a JSON, or a ZIP such as the Professional Document Generator package
    var imported by remember { mutableStateOf<Int?>(null) }
    val pickTemplates = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { imported = vm.importTemplates(uri) }
    }

    Text(stringResource(R.string.templates_help), style = MaterialTheme.typography.bodyMedium)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 4.dp)) {
            templates.forEach { t ->
                val auto = t.id in autoTemplates
                Row(
                    Modifier
                        .fillMaxWidth()
                        .toggleable(value = auto, role = SemanticsRole.Switch, onValueChange = { vm.setAuto(t.id, it) })
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(t.name, style = MaterialTheme.typography.titleSmall)
                        Text(templateAbout(t), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                    }
                    // the library's are turned on and off below, not edited
                    if (!t.builtIn && vm.templateLibrary.none { it.id == t.id }) TextButton(onClick = { editingTemplate = t }) { Text(stringResource(R.string.edit)) }
                    Text(stringResource(R.string.auto), style = MaterialTheme.typography.labelSmall)
                    Switch(checked = auto, onCheckedChange = null)
                }
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { editingTemplate = Template(Templates.newCustomId(), "") }) { Text(stringResource(R.string.new_template)) }
        OutlinedButton(onClick = { imported = null; pickTemplates.launch(arrayOf("application/json", "application/zip", "application/x-zip-compressed", "application/octet-stream", "text/plain")) }) {
            Text(stringResource(R.string.import_templates))
        }
    }
    imported?.let { n ->
        Text(
            if (n == 0) stringResource(R.string.import_templates_none) else pluralStringResource(R.plurals.import_templates_done, n, n),
            style = MaterialTheme.typography.bodySmall,
            color = if (n == 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    // the library: templates ready for meetings, projects, sales and work on site; turned on, always offered
    GroupTitle(stringResource(R.string.library_title))
    Text(stringResource(R.string.library_help), style = MaterialTheme.typography.bodyMedium)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 8.dp)) {
            vm.templateLibrary.groupBy { it.category }.toList()
                .sortedBy { (c, _) -> LIBRARY_ORDER.indexOf(c).let { if (it == -1) LIBRARY_ORDER.size else it } }
                .forEach { (category, list) ->
                    Text(
                        categoryName(category),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    list.forEach { t ->
                        val on = t.id in libraryOn
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .toggleable(value = on, role = SemanticsRole.Switch, onValueChange = { vm.setLibraryOn(t.id, it) })
                                .heightIn(min = Dimens.TouchTarget)
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(t.name, style = MaterialTheme.typography.titleSmall)
                                Text(t.useWhen, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = on, onCheckedChange = null)
                        }
                    }
                }
        }
    }

    editingTemplate?.let { t ->
        TemplateEditor(
            template = t,
            isNew = templates.none { it.id == t.id },
            onDismiss = { editingTemplate = null },
            onSave = { vm.saveTemplate(it); editingTemplate = null },
            onDelete = { vm.deleteTemplate(t.id); editingTemplate = null },
        )
    }
}

// ---- Sharing and PDF ----------------------------------------------------------------------------------------------

/** the logo at the top right of shared PDFs: C-Cure Systems', another image, or none */
@Composable
fun SharingPage(vm: SettingsViewModel) {
    val logoVersion by vm.logoVersion.collectAsStateWithLifecycle()
    val logo = remember(logoVersion) { vm.loadLogo()?.asImageBitmap() }
    val logoChoice = remember(logoVersion) { vm.logoChoice() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val logoFailed = stringResource(R.string.pdf_logo_failed)
    val pickLogo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { if (!vm.setLogo(uri)) Toast.makeText(context, logoFailed, Toast.LENGTH_LONG).show() }
    }

    GroupTitle(stringResource(R.string.pdf_section))
    Text(stringResource(R.string.pdf_logo_help), style = MaterialTheme.typography.bodyMedium)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // on white, as on the page: a dark logo stays visible in the dark theme
        logo?.let {
            Box(Modifier.background(Color.White, RoundedCornerShape(8.dp)).padding(8.dp)) {
                Image(it, contentDescription = stringResource(R.string.pdf_logo), modifier = Modifier.height(40.dp))
            }
        }
        OutlinedButton(onClick = { pickLogo.launch(arrayOf("image/png", "image/jpeg", "image/webp")) }) {
            Text(stringResource(if (logo == null) R.string.pdf_logo_choose else R.string.pdf_logo_change))
        }
        if (logo != null) TextButton(onClick = vm::removeLogo) { Text(stringResource(R.string.pdf_logo_remove)) }
    }
    if (logoChoice != LogoChoice.DEFAULT) {
        TextButton(onClick = vm::defaultLogo) { Text(stringResource(R.string.pdf_logo_default)) }
    }
}

// ---- Backup -------------------------------------------------------------------------------------------------------

/** a ZIP of the meetings, templates and chats (with their audio or not), and its restore */
@Composable
fun BackupPage(vm: SettingsViewModel) {
    val backup by vm.backupStatus.collectAsStateWithLifecycle()
    var withAudio by rememberSaveable { mutableStateOf(false) }
    var sizes by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    LaunchedEffect(Unit) { sizes = vm.backupSize(false) to vm.backupSize(true) }
    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.exportBackup(uri, withAudio)
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.restoreBackup(uri)
    }
    val backupName = stringResource(R.string.backup_file_prefix)

    Text(stringResource(R.string.backup_help), style = MaterialTheme.typography.bodyMedium)
    SettingsGroup {
        SwitchRow(
            title = stringResource(R.string.backup_with_audio),
            help = sizes?.let { (without, with) -> stringResource(R.string.backup_sizes, megabytes(without), megabytes(with)) },
            checked = withAudio,
            onChange = { withAudio = it },
        )
    }
    val running = backup is BackupStatus.Running
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = !running, onClick = { saveBackup.launch(Backup.fileName(backupName, java.time.LocalDate.now())) }) { Text(stringResource(R.string.backup_save)) }
        OutlinedButton(enabled = !running, onClick = { openBackup.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) }) { Text(stringResource(R.string.backup_restore)) }
    }
    when (val b = backup) {
        is BackupStatus.Running -> {
            Text(stringResource(if (b.restoring) R.string.backup_restoring else R.string.backup_saving, (b.progress * 100).roundToInt()), style = MaterialTheme.typography.bodySmall)
            LinearProgressIndicator(progress = { b.progress }, modifier = Modifier.fillMaxWidth())
        }
        is BackupStatus.Done -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (b.restoring) stringResource(R.string.backup_restored, b.counts.meetings, b.counts.templates, b.counts.conversations)
                else stringResource(R.string.backup_saved, b.counts.meetings),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = vm::dismissBackupStatus) { Text(stringResource(R.string.close)) }
        }
        is BackupStatus.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.backup_failed, b.reason), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            TextButton(onClick = vm::dismissBackupStatus) { Text(stringResource(R.string.close)) }
        }
        BackupStatus.Idle -> Unit
    }
}

// ---- Appearance ---------------------------------------------------------------------------------------------------

/** the phone's colours (Material You), or Skyr by C-Cure's */
@Composable
fun AppearancePage(vm: SettingsViewModel) {
    val brandColors by vm.brandColors.collectAsStateWithLifecycle()
    SettingsGroup {
        Column(Modifier.selectableGroup()) {
            listOf(false to R.string.colors_phone, true to R.string.colors_brand).forEachIndexed { i, (brand, label) ->
                if (i > 0) HorizontalDivider()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .selectable(selected = brandColors == brand, role = SemanticsRole.RadioButton, onClick = { vm.setBrandColors(brand) })
                        .heightIn(min = 56.dp)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = brandColors == brand, onClick = null)
                    Text(stringResource(label), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
                }
            }
        }
    }
}

// ---- Shared pieces ------------------------------------------------------------------------------------------------

/** a switch on a whole row: its icon (optional), its name, a line of help */
@Composable
fun SwitchRow(title: String, help: String?, checked: Boolean, onChange: (Boolean) -> Unit, icon: ImageVector? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = SemanticsRole.Switch, onValueChange = onChange)
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        icon?.let { RowIcon(it) }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            help?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** the name over a group of rows */
@Composable
fun GroupTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 4.dp))
}

@Composable
private fun ErrorText(text: String) {
    Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
}

private const val MB = 1_000_000L
