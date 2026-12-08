package io.github.ajilis.skyr.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ajilis.skyr.DownloadRefusal
import io.github.ajilis.skyr.DownloadStatus
import io.github.ajilis.skyr.LogoChoice
import io.github.ajilis.skyr.R
import io.github.ajilis.skyr.core.catalog.ModelEntry
import io.github.ajilis.skyr.core.documents.Template
import io.github.ajilis.skyr.ui.theme.readingWidth
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.Locale

/**
 * The pages of Settings: a home listing the sections, each section a page of its own; the AI models have a page per
 * role under theirs (the role's models to choose from). About keeps its own screen.
 */
enum class SettingsPage(@StringRes val title: Int, val parent: SettingsPage? = null) {
    MODELS(R.string.settings_models),
    SPEECH(R.string.speech_models, MODELS),
    NOTES(R.string.notes_and_documents, MODELS),
    SEARCH(R.string.search_models, MODELS),
    VOICES(R.string.voices_title, MODELS),
    MEETINGS(R.string.settings_meetings),
    TEMPLATES(R.string.templates_title),
    SHARING(R.string.settings_sharing),
    BACKUP(R.string.backup_title),
    APPEARANCE(R.string.appearance_title),
    ABOUT(R.string.about_title),
}

/** what a model page can ask of Settings: a download or a deletion to confirm, and why a download was refused */
class ModelActions(
    val refusals: Map<String, DownloadRefusal>,
    val download: (ModelEntry) -> Unit,
    val delete: (ModelEntry) -> Unit,
)

/** wide enough for the sections beside the page shown (a tablet, a phone on its side) */
private val TWO_PANES = 840.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    vm: SettingsViewModel,
    /** opened over a meeting: a way back; one of the bottom bar's places: none */
    onBack: (() -> Unit)?,
    bottomBar: @Composable () -> Unit = {},
    /** the page to open on: the models, when a meeting lacks one */
    start: SettingsPage? = null,
) {
    var page by rememberSaveable { mutableStateOf(start) }
    /** model ids waiting for the person to confirm a download or a deletion */
    var confirmDownload by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDelete by rememberSaveable { mutableStateOf<String?>(null) }
    var refusals by remember { mutableStateOf(mapOf<String, DownloadRefusal>()) }
    val actions = ModelActions(refusals, download = { confirmDownload = it.id }, delete = { confirmDelete = it.id })

    if (page == SettingsPage.ABOUT) {
        BackHandler { page = null }
        AboutScreen(vm.allModels, onBack = { page = null })
        return
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= TWO_PANES
        // back: a role's models to the models, a section to the home (beside it when wide), then out
        BackHandler(enabled = if (wide) page?.parent != null else page != null) { page = page?.parent }
        if (wide) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text(stringResource(R.string.settings)) },
                        navigationIcon = { if (onBack != null) IconButton(onClick = onBack) { Icon(SkyrIcons.Back, contentDescription = stringResource(R.string.back)) } },
                    )
                },
                bottomBar = bottomBar,
            ) { padding ->
                val shown = page ?: SettingsPage.MODELS
                Row(Modifier.padding(padding).fillMaxSize()) {
                    Column(
                        Modifier.width(360.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        SettingsHome(vm, selected = shown.parent ?: shown, onOpen = { page = it }, onDownload = actions.download)
                    }
                    VerticalDivider()
                    key(shown) {
                        Column(
                            Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                shown.parent?.let { up ->
                                    IconButton(onClick = { page = up }) { Icon(SkyrIcons.Back, contentDescription = stringResource(R.string.back)) }
                                }
                                Text(stringResource(shown.title), style = MaterialTheme.typography.titleLarge)
                            }
                            SettingsPageContent(shown, vm, onOpen = { page = it }, actions)
                        }
                    }
                }
            }
        } else {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text(stringResource(page?.title ?: R.string.settings)) },
                        navigationIcon = {
                            val up = page
                            when {
                                up != null -> IconButton(onClick = { page = up.parent }) { Icon(SkyrIcons.Back, contentDescription = stringResource(R.string.back)) }
                                onBack != null -> IconButton(onClick = onBack) { Icon(SkyrIcons.Back, contentDescription = stringResource(R.string.back)) }
                            }
                        },
                    )
                },
                bottomBar = bottomBar,
            ) { padding ->
                key(page) {
                    Column(
                        Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).readingWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        val p = page
                        if (p == null) SettingsHome(vm, selected = null, onOpen = { page = it }, onDownload = actions.download)
                        else SettingsPageContent(p, vm, onOpen = { page = it }, actions)
                    }
                }
            }
        }
    }

    confirmDownload?.let { vm.model(it) }?.let { model ->
        AlertDialog(
            onDismissRequest = { confirmDownload = null },
            title = { Text(stringResource(R.string.download_confirm_title, levelName(model))) },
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
            title = { Text(stringResource(R.string.delete_confirm_title, levelName(model))) },
            text = { Text(stringResource(R.string.delete_confirm_body)) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = null; vm.delete(model) }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun SettingsPageContent(page: SettingsPage, vm: SettingsViewModel, onOpen: (SettingsPage) -> Unit, actions: ModelActions) {
    when (page) {
        SettingsPage.MODELS -> ModelsPage(vm, onOpen)
        SettingsPage.SPEECH -> RoleModelsPage(io.github.ajilis.skyr.core.catalog.Role.ASR, vm, actions)
        SettingsPage.NOTES -> RoleModelsPage(io.github.ajilis.skyr.core.catalog.Role.NOTES, vm, actions)
        SettingsPage.SEARCH -> RoleModelsPage(io.github.ajilis.skyr.core.catalog.Role.EMBEDDING, vm, actions)
        SettingsPage.VOICES -> RoleModelsPage(io.github.ajilis.skyr.core.catalog.Role.VOICES, vm, actions)
        SettingsPage.MEETINGS -> MeetingsSettingsPage(vm, onOpen)
        SettingsPage.TEMPLATES -> TemplatesPage(vm)
        SettingsPage.SHARING -> SharingPage(vm)
        SettingsPage.BACKUP -> BackupPage(vm)
        SettingsPage.APPEARANCE -> AppearancePage(vm)
        SettingsPage.ABOUT -> Unit
    }
}

/** the models a meeting can't do without: the speech model its language needs, and the notes model in use */
@Composable
fun missingModels(vm: SettingsViewModel): List<ModelEntry> {
    val language by vm.language.collectAsStateWithLifecycle()
    val installed by vm.installed.collectAsStateWithLifecycle()
    val notesModel by vm.notesModel.collectAsStateWithLifecycle()
    return listOfNotNull(vm.neededModel(language).takeIf { vm.speechAvailable }, notesModel.takeIf { vm.notesAvailable })
        .filter { it.id !in installed }
}

/**
 * The home of Settings: a banner while a model a meeting needs is missing, then the sections, each with a line on
 * where it stands, so the essentials show without opening them.
 */
@Composable
private fun SettingsHome(vm: SettingsViewModel, selected: SettingsPage?, onOpen: (SettingsPage) -> Unit, onDownload: (ModelEntry) -> Unit) {
    val language by vm.language.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val installed by vm.installed.collectAsStateWithLifecycle()
    val templates by vm.templates.collectAsStateWithLifecycle()
    val autoTemplates by vm.autoTemplates.collectAsStateWithLifecycle()
    val calendarOn by vm.calendarOn.collectAsStateWithLifecycle()
    val brandColors by vm.brandColors.collectAsStateWithLifecycle()
    val lastBackup by vm.lastBackup.collectAsStateWithLifecycle()
    val logoVersion by vm.logoVersion.collectAsStateWithLifecycle()
    val logoChoice = remember(logoVersion) { vm.logoChoice() }
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }

    val missing = missingModels(vm)
    val downloading = downloads.values.any { it is DownloadStatus.Running }
    val notesModel by vm.notesModel.collectAsStateWithLifecycle()
    // ready: the speech model the meetings' language needs and the notes model in use are both on the phone
    val ready = vm.neededModel(language).id in installed && notesModel.id in installed
    missing.firstOrNull { downloads[it.id] !is DownloadStatus.Running }?.let { model ->
        ModelBanner(model, isSpeech = model.role == io.github.ajilis.skyr.core.catalog.Role.ASR, onDownload = { onDownload(model) })
    }

    SettingsGroup {
        SettingsRow(
            SkyrIcons.Models, stringResource(R.string.settings_models),
            summary = when {
                missing.isNotEmpty() && !downloading -> pluralStringResource(R.plurals.settings_models_missing, missing.size, missing.size)
                downloading -> stringResource(R.string.settings_models_downloading)
                ready -> stringResource(R.string.settings_models_ready, gigabytes(vm.installedGB(installed)))
                else -> stringResource(R.string.settings_models_used, gigabytes(vm.installedGB(installed)))
            },
            attention = missing.isNotEmpty() && !downloading,
            selected = selected == SettingsPage.MODELS,
            onClick = { onOpen(SettingsPage.MODELS) },
        )
        HorizontalDivider()
        SettingsRow(
            SkyrIcons.KindMeeting, stringResource(R.string.settings_meetings),
            summary = stringResource(
                if (calendarOn && vm.calendarAllowed()) R.string.settings_meetings_calendar_on else R.string.settings_meetings_calendar_off,
                languageName(language),
            ),
            selected = selected == SettingsPage.MEETINGS,
            onClick = { onOpen(SettingsPage.MEETINGS) },
        )
        HorizontalDivider()
        val auto = templates.count { it.id in autoTemplates }
        SettingsRow(
            SkyrIcons.Templates, stringResource(R.string.templates_title),
            summary = pluralStringResource(R.plurals.templates_count, templates.size, templates.size) + " · " +
                pluralStringResource(R.plurals.templates_auto_count, auto, auto),
            selected = selected == SettingsPage.TEMPLATES,
            onClick = { onOpen(SettingsPage.TEMPLATES) },
        )
        HorizontalDivider()
        SettingsRow(
            SkyrIcons.Share, stringResource(R.string.settings_sharing),
            summary = stringResource(
                when (logoChoice) {
                    LogoChoice.DEFAULT -> R.string.sharing_logo_default
                    LogoChoice.CUSTOM -> R.string.sharing_logo_custom
                    LogoChoice.NONE -> R.string.sharing_logo_none
                },
            ),
            selected = selected == SettingsPage.SHARING,
            onClick = { onOpen(SettingsPage.SHARING) },
        )
    }

    SettingsGroup {
        SettingsRow(
            SkyrIcons.Backup, stringResource(R.string.backup_title),
            summary = lastBackup?.let { stringResource(R.string.backup_last, DateFormat.getDateInstance(DateFormat.LONG, Locale.getDefault()).format(Date(it))) }
                ?: stringResource(R.string.backup_never),
            quiet = true,
            selected = selected == SettingsPage.BACKUP,
            onClick = { onOpen(SettingsPage.BACKUP) },
        )
        HorizontalDivider()
        SettingsRow(
            SkyrIcons.Palette, stringResource(R.string.appearance_title),
            summary = stringResource(if (brandColors) R.string.colors_brand else R.string.colors_phone),
            quiet = true,
            selected = selected == SettingsPage.APPEARANCE,
            onClick = { onOpen(SettingsPage.APPEARANCE) },
        )
        HorizontalDivider()
        SettingsRow(
            SkyrIcons.Info, stringResource(R.string.about_title),
            summary = stringResource(R.string.about_summary, version),
            quiet = true,
            selected = false,
            onClick = { onOpen(SettingsPage.ABOUT) },
        )
    }

    Text(stringResource(R.string.settings_private), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    // which build is installed: tells at a glance whether an update went through
    Text(stringResource(R.string.version, version, vm.speechBuild ?: "—"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** "To start, download speech recognition", with the model's level and size, and a button that asks to download it */
@Composable
private fun ModelBanner(model: ModelEntry, isSpeech: Boolean, onDownload: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer),
    ) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.surface, CircleShape), contentAlignment = Alignment.Center) {
                Icon(SkyrIcons.Download, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(if (isSpeech) R.string.banner_speech else R.string.banner_notes), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.banner_detail, levelName(model), gigabytes(model)), style = MaterialTheme.typography.bodyMedium)
                Button(onClick = onDownload, modifier = Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.download)) }
            }
        }
    }
}

/** rows of settings on one card, divided */
@Composable
fun SettingsGroup(content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) { Column { content() } }
}

/** a section or a page of Settings: its icon, its name, where it stands, and a chevron */
@Composable
fun SettingsRow(
    icon: ImageVector,
    title: String,
    summary: String?,
    selected: Boolean,
    onClick: () -> Unit,
    /** the summary asks for something (a model to download) */
    attention: Boolean = false,
    /** a section used now and then: a quieter icon */
    quiet: Boolean = false,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent)
            .clickable(onClick = onClick, role = Role.Button)
            .heightIn(min = 72.dp)
            .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        RowIcon(icon, quiet)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            summary?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (attention) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (attention) FontWeight.SemiBold else null,
                )
            }
        }
        Icon(SkyrIcons.Next, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** a section's icon in a tinted circle */
@Composable
fun RowIcon(icon: ImageVector, quiet: Boolean = false) {
    Box(
        Modifier
            .size(40.dp)
            .background(if (quiet) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.primaryContainer, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (quiet) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(22.dp),
        )
    }
}

/** A template of the person's own: a name, what they want in it, and the headings, one a line. */
@Composable
fun TemplateEditor(template: Template, isNew: Boolean, onDismiss: () -> Unit, onSave: (Template) -> Unit, onDelete: () -> Unit) {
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

/** "12,5" (MB), in the phone's language */
fun megabytes(bytes: Long): String {
    val format = NumberFormat.getNumberInstance(Locale.getDefault())
    format.maximumFractionDigits = 1
    return format.format(bytes / 1e6)
}

/** a model's size: "0,67" in French, "0.67" in English */
fun gigabytes(model: ModelEntry): String = gigabytes(model.bytes?.let { it / 1e9 } ?: model.sizeGB, decimals = 2)

/** "4,5" (GB), in the phone's language: one decimal from 1 GB, two below */
fun gigabytes(gb: Double, decimals: Int = if (gb >= 1) 1 else 2): String {
    val format = NumberFormat.getNumberInstance(Locale.getDefault())
    format.maximumFractionDigits = decimals
    return format.format(gb)
}

/** "Français" for "fr", in the phone's language; "Automatic" for null */
@Composable
fun languageName(code: String?): String {
    if (code == null) return stringResource(R.string.language_auto)
    val here = Locale.getDefault()
    return Locale.forLanguageTag(code).getDisplayLanguage(here).replaceFirstChar { it.titlecase(here) }
}
