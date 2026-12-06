package io.github.ajilis.skyr.ui

import androidx.annotation.StringRes
import android.Manifest
import androidx.activity.compose.BackHandler
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ajilis.skyr.BackupStatus
import io.github.ajilis.skyr.DownloadRefusal
import io.github.ajilis.skyr.core.backup.Backup
import io.github.ajilis.skyr.DownloadStatus
import io.github.ajilis.skyr.LogoChoice
import io.github.ajilis.skyr.R
import io.github.ajilis.skyr.ui.theme.Dimens
import io.github.ajilis.skyr.ui.theme.readingWidth
import io.github.ajilis.skyr.core.catalog.ModelEntry
import io.github.ajilis.skyr.core.documents.Template
import io.github.ajilis.skyr.core.documents.Templates
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    vm: SettingsViewModel,
    /** opened over a meeting: a way back; one of the bottom bar's places: none */
    onBack: (() -> Unit)?,
    bottomBar: @Composable () -> Unit = {},
) {
    val language by vm.language.collectAsStateWithLifecycle()
    val wifiOnly by vm.wifiOnly.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val installed by vm.installed.collectAsStateWithLifecycle()
    val notesModel by vm.notesModel.collectAsStateWithLifecycle()
    val templates by vm.templates.collectAsStateWithLifecycle()
    val autoTemplates by vm.autoTemplates.collectAsStateWithLifecycle()
    val indexing by vm.indexing.collectAsStateWithLifecycle()
    val voicesOn by vm.voicesOn.collectAsStateWithLifecycle()
    val detailsOn by vm.detailsOn.collectAsStateWithLifecycle()
    val backup by vm.backupStatus.collectAsStateWithLifecycle()
    val calendarOn by vm.calendarOn.collectAsStateWithLifecycle()
    val brandColors by vm.brandColors.collectAsStateWithLifecycle()
    val askCalendar = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> vm.setCalendarOn(granted) }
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
    /** a template of the person's own being made or changed */
    var editingTemplate by remember { mutableStateOf<Template?>(null) }
    val logoVersion by vm.logoVersion.collectAsStateWithLifecycle()
    val logo = remember(logoVersion) { vm.loadLogo()?.asImageBitmap() }
    val logoChoice = remember(logoVersion) { vm.logoChoice() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val logoFailed = stringResource(R.string.pdf_logo_failed)
    val pickLogo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { if (!vm.setLogo(uri)) Toast.makeText(context, logoFailed, Toast.LENGTH_LONG).show() }
    }
    // templates from a file: a JSON, or a ZIP such as the Professional Document Generator package
    val libraryOn by vm.libraryOn.collectAsStateWithLifecycle()
    var imported by remember { mutableStateOf<Int?>(null) }
    val pickTemplates = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { imported = vm.importTemplates(uri) }
    }
    var pickingLanguage by rememberSaveable { mutableStateOf(false) }
    var about by rememberSaveable { mutableStateOf(false) }
    if (about) {
        BackHandler { about = false }
        AboutScreen(vm.allModels, onBack = { about = false })
        return
    }
    /** model ids waiting for the person to confirm a download or a deletion */
    var confirmDownload by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDelete by rememberSaveable { mutableStateOf<String?>(null) }
    var refusals by remember { mutableStateOf(mapOf<String, DownloadRefusal>()) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = {
                    if (onBack != null) IconButton(onClick = onBack) { Icon(SkyrIcons.Back, contentDescription = stringResource(R.string.back)) }
                },
            )
        },
        bottomBar = bottomBar,
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).readingWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.appearance_title), style = MaterialTheme.typography.titleMedium)
            Column(Modifier.selectableGroup()) {
                listOf(false to R.string.colors_phone, true to R.string.colors_brand).forEach { (brand, label) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .selectable(selected = brandColors == brand, role = Role.RadioButton, onClick = { vm.setBrandColors(brand) }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = brandColors == brand, onClick = null)
                        Text(stringResource(label), modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }

            Text(stringResource(R.string.meeting_language), style = MaterialTheme.typography.titleMedium)
            ListItem(
                headlineContent = { Text(languageName(language)) },
                supportingContent = { Text(stringResource(R.string.language_help)) },
                modifier = Modifier.clickable { pickingLanguage = true },
            )

            Text(stringResource(R.string.speech_models), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.models_help), style = MaterialTheme.typography.bodyMedium)
            if (!vm.speechAvailable) Text(stringResource(R.string.speech_unavailable), color = MaterialTheme.colorScheme.error)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.wifi_only), modifier = Modifier.weight(1f))
                Switch(checked = wifiOnly, onCheckedChange = vm::setWifiOnly)
            }
            val needed = vm.neededModel(language)
            vm.speechModels.forEach { model ->
                ModelCard(
                    model = model,
                    about = if (model.languages.isNotEmpty()) R.string.model_parakeet_about else R.string.model_whisper_about,
                    badges = if (model.id == needed.id) listOf(stringResource(R.string.model_needed)) else emptyList(),
                    installed = model.id in installed,
                    status = downloads[model.id],
                    refusal = refusals[model.id],
                    onDownload = { confirmDownload = model.id },
                    onDelete = { confirmDelete = model.id },
                )
            }

            Text(stringResource(R.string.notes_models), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.notes_models_help, vm.ramGB), style = MaterialTheme.typography.bodyMedium)
            if (!vm.notesAvailable) Text(stringResource(R.string.notes_unavailable), color = MaterialTheme.colorScheme.error)
            vm.notesModels.forEach { model ->
                val inUse = model.id == notesModel.id
                ModelCard(
                    model = model,
                    about = when (model.id) {
                        "qwen3-1.7b" -> R.string.model_qwen_about
                        "gemma-4-e2b" -> R.string.model_e2b_about
                        else -> R.string.model_e4b_about
                    },
                    badges = listOfNotNull(
                        stringResource(R.string.model_in_use).takeIf { inUse },
                        stringResource(R.string.model_recommended).takeIf { model.id == vm.recommendedNotesModel.id },
                    ),
                    warning = stringResource(R.string.model_too_big).takeIf { vm.tooBig(model) },
                    installed = model.id in installed,
                    status = downloads[model.id],
                    refusal = refusals[model.id],
                    onDownload = { confirmDownload = model.id },
                    onDelete = { confirmDelete = model.id },
                    onUse = if (inUse) null else ({ vm.useNotesModel(model) }),
                )
            }

            vm.embeddingModel?.let { model ->
                Text(stringResource(R.string.search_models), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.search_models_help), style = MaterialTheme.typography.bodyMedium)
                ModelCard(
                    model = model,
                    about = R.string.model_embedding_about,
                    badges = listOf(stringResource(R.string.model_optional)),
                    installed = model.id in installed,
                    status = downloads[model.id],
                    refusal = refusals[model.id],
                    onDownload = { confirmDownload = model.id },
                    onDelete = { confirmDelete = model.id },
                )
                indexing?.let { (done, all) ->
                    Text(stringResource(R.string.indexing, done, all), style = MaterialTheme.typography.bodySmall)
                    LinearProgressIndicator(progress = { if (all > 0) done.toFloat() / all else 0f }, modifier = Modifier.fillMaxWidth())
                }
            }

            vm.voicesModel?.let { model ->
                Text(stringResource(R.string.voices_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.voices_help), style = MaterialTheme.typography.bodyMedium)
                if (!vm.voicesAvailable) Text(stringResource(R.string.voices_unavailable), color = MaterialTheme.colorScheme.error)
                ModelCard(
                    model = model,
                    about = R.string.model_titanet_about,
                    badges = listOf(stringResource(R.string.model_optional)),
                    installed = model.id in installed,
                    status = downloads[model.id],
                    refusal = refusals[model.id],
                    onDownload = { confirmDownload = model.id },
                    onDelete = { confirmDelete = model.id },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.voices_auto), modifier = Modifier.weight(1f))
                    Switch(checked = voicesOn, onCheckedChange = vm::setVoicesOn)
                }
            }

            // a meeting's tags, client, project and place, found after its notes (MeetingDetails)
            Text(stringResource(R.string.settings_details_title), style = MaterialTheme.typography.titleMedium)
            Row(
                Modifier.fillMaxWidth().toggleable(value = detailsOn, role = Role.Switch, onValueChange = vm::setDetailsOn).heightIn(min = Dimens.TouchTarget),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.settings_details_on), modifier = Modifier.weight(1f))
                Switch(checked = detailsOn, onCheckedChange = null)
            }
            Text(stringResource(R.string.settings_details_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Text(stringResource(R.string.templates_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.templates_help), style = MaterialTheme.typography.bodyMedium)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(vertical = 4.dp)) {
                    templates.forEach { t ->
                        val auto = t.id in autoTemplates
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .toggleable(value = auto, role = Role.Switch, onValueChange = { vm.setAuto(t.id, it) })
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
            Text(stringResource(R.string.library_title), style = MaterialTheme.typography.titleMedium)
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
                                        .toggleable(value = on, role = Role.Switch, onValueChange = { vm.setLibraryOn(t.id, it) })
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

            Text(stringResource(R.string.calendar_title), style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.calendar_switch))
                    Text(stringResource(R.string.calendar_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(
                    checked = calendarOn && vm.calendarAllowed(),
                    onCheckedChange = { on ->
                        if (!on) vm.setCalendarOn(false)
                        else if (vm.calendarAllowed()) vm.setCalendarOn(true)
                        else askCalendar.launch(Manifest.permission.READ_CALENDAR)
                    },
                )
            }

            Text(stringResource(R.string.backup_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.backup_help), style = MaterialTheme.typography.bodyMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.backup_with_audio))
                    sizes?.let { (without, with) ->
                        Text(
                            stringResource(R.string.backup_sizes, megabytes(without), megabytes(with)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Switch(checked = withAudio, onCheckedChange = { withAudio = it })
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

            Text(stringResource(R.string.pdf_section), style = MaterialTheme.typography.titleMedium)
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

            ListItem(
                headlineContent = { Text(stringResource(R.string.about_title)) },
                supportingContent = { Text(stringResource(R.string.about_teaser)) },
                modifier = Modifier.clickable { about = true },
            )

            // which build is installed: tells at a glance whether an update went through
            val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
            Text(
                stringResource(R.string.version, version, vm.speechBuild ?: "—"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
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

    confirmDownload?.let { vm.model(it) }?.let { model ->
        AlertDialog(
            onDismissRequest = { confirmDownload = null },
            title = { Text(stringResource(R.string.download_confirm_title, model.name)) },
            text = { Text(stringResource(R.string.download_confirm_body, gigabytes(model))) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDownload = null
                    val refusal = vm.download(model)
                    refusals = if (refusal == null) refusals - model.id else refusals + (model.id to refusal)
                }) { Text(stringResource(R.string.download)) }
            },
            dismissButton = { TextButton(onClick = { confirmDownload = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    confirmDelete?.let { vm.model(it) }?.let { model ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(stringResource(R.string.delete_confirm_title, model.name)) },
            text = { Text(stringResource(R.string.delete_confirm_body)) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = null; vm.delete(model) }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.cancel)) } },
        )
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

/** A template of the person's own: a name, what they want in it, and the headings, one a line. */
@Composable
private fun TemplateEditor(template: Template, isNew: Boolean, onDismiss: () -> Unit, onSave: (Template) -> Unit, onDelete: () -> Unit) {
    var name by remember(template.id) { mutableStateOf(template.name) }
    var instruction by remember(template.id) { mutableStateOf(template.instruction) }
    // an imported template's sections are detailed (TemplateFormat): its headings show here, and stay detailed unless changed
    val detailed = template.parts.map { it.title }
    var sections by remember(template.id) { mutableStateOf((detailed.ifEmpty { template.sections }).joinToString("\n")) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (isNew) R.string.new_template else R.string.edit_template)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(stringResource(R.string.template_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = instruction,
                    onValueChange = { instruction = it },
                    label = { Text(stringResource(R.string.template_instruction)) },
                    placeholder = { Text(stringResource(R.string.template_instruction_hint)) },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = sections,
                    onValueChange = { sections = it },
                    label = { Text(stringResource(R.string.template_sections)) },
                    placeholder = { Text(stringResource(R.string.template_sections_hint)) },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!isNew) TextButton(onClick = onDelete) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = {
                    val headings = sections.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    val keep = detailed.isNotEmpty() && headings == detailed
                    onSave(template.copy(name = name.trim(), instruction = instruction.trim(), sections = if (keep) emptyList() else headings, parts = if (keep) template.parts else emptyList()))
                },
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun ModelCard(
    model: ModelEntry,
    @StringRes about: Int,
    /** "Needed for your meetings", "Recommended for this phone"… */
    badges: List<String>,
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
            Text("${model.name} · ${stringResource(R.string.model_size, gigabytes(model))}", style = MaterialTheme.typography.titleSmall)
            Text(stringResource(about), style = MaterialTheme.typography.bodyMedium)
            badges.forEach { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
            warning?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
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
                    if (status is DownloadStatus.Failed) {
                        Text(stringResource(R.string.download_failed, status.reason), color = MaterialTheme.colorScheme.error)
                    }
                    refusal?.let { Text(stringResource(refusalText(it)), color = MaterialTheme.colorScheme.error) }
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

/** "12,5" (MB), in the phone's language */
fun megabytes(bytes: Long): String {
    val format = NumberFormat.getNumberInstance(Locale.getDefault())
    format.maximumFractionDigits = 1
    return format.format(bytes / 1e6)
}

/** "0,67" in French, "0.67" in English */
fun gigabytes(model: ModelEntry): String {
    val format = NumberFormat.getNumberInstance(Locale.getDefault())
    format.maximumFractionDigits = 2
    return format.format(model.bytes?.let { it / 1e9 } ?: model.sizeGB)
}

/** "Français" for "fr", in the phone's language; "Automatic" for null */
@Composable
fun languageName(code: String?): String {
    if (code == null) return stringResource(R.string.language_auto)
    val here = Locale.getDefault()
    return Locale.forLanguageTag(code).getDisplayLanguage(here).replaceFirstChar { it.titlecase(here) }
}

private const val MB = 1_000_000L
