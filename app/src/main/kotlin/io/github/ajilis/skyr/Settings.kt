package io.github.ajilis.skyr

import android.content.Context
import io.github.ajilis.skyr.core.catalog.Catalog
import io.github.ajilis.skyr.core.catalog.Role
import io.github.ajilis.skyr.core.documents.Templates
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/** The few choices the person makes once, kept in the app's private preferences (excluded from cloud backup). */
class Settings(context: Context, catalog: Catalog) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /**
     * The language meetings are held in: an ISO 639-1 code, or null for Auto. By default the phone's language when
     * Parakeet covers it (a French phone gets French), Auto otherwise.
     */
    private val _language = MutableStateFlow(
        if (prefs.contains(LANGUAGE)) prefs.getString(LANGUAGE, null)?.ifEmpty { null }
        else Locale.getDefault().language.takeIf { phone -> catalog.role(Role.ASR).any { phone in it.languages } },
    )
    val language: StateFlow<String?> = _language.asStateFlow()

    fun setLanguage(code: String?) {
        prefs.edit().putString(LANGUAGE, code.orEmpty()).apply()
        _language.value = code
    }

    /** download models only on a network that isn't metered: they weigh hundreds of megabytes */
    private val _wifiOnly = MutableStateFlow(prefs.getBoolean(WIFI_ONLY, true))
    val wifiOnly: StateFlow<Boolean> = _wifiOnly.asStateFlow()

    fun setWifiOnly(only: Boolean) {
        prefs.edit().putBoolean(WIFI_ONLY, only).apply()
        _wifiOnly.value = only
    }

    /** the notes model picked by the person, by id; null: the one the phone's memory allows (ModelPicker) */
    private val _notesModel = MutableStateFlow(prefs.getString(NOTES_MODEL, null))
    val notesModel: StateFlow<String?> = _notesModel.asStateFlow()

    fun setNotesModel(id: String?) {
        prefs.edit().putString(NOTES_MODEL, id).apply()
        _notesModel.value = id
    }

    /** the templates written by themselves after each transcription; the notes, until the person says otherwise */
    private val _autoTemplates = MutableStateFlow(prefs.getStringSet(AUTO_TEMPLATES, null)?.toSet() ?: setOf(Templates.NOTES))
    val autoTemplates: StateFlow<Set<String>> = _autoTemplates.asStateFlow()

    fun setAuto(template: String, auto: Boolean) {
        val now = if (auto) _autoTemplates.value + template else _autoTemplates.value - template
        prefs.edit().putStringSet(AUTO_TEMPLATES, now).apply()
        _autoTemplates.value = now
    }

    /** whether Skyr looks for a meeting's tags, client, project and place after its notes (MeetingDetails) */
    private val _detailsOn = MutableStateFlow(prefs.getBoolean(DETAILS_ON, true))
    val detailsOn: StateFlow<Boolean> = _detailsOn.asStateFlow()

    fun setDetailsOn(on: Boolean) {
        prefs.edit().putBoolean(DETAILS_ON, on).apply()
        _detailsOn.value = on
    }

    /** the library templates the person always wants offered (TemplateFormat.library); none until they choose */
    private val _libraryOn = MutableStateFlow(prefs.getStringSet(LIBRARY_ON, null)?.toSet() ?: emptySet())
    val libraryOn: StateFlow<Set<String>> = _libraryOn.asStateFlow()

    fun setLibraryOn(template: String, on: Boolean) {
        val now = if (on) _libraryOn.value + template else _libraryOn.value - template
        prefs.edit().putStringSet(LIBRARY_ON, now).apply()
        _libraryOn.value = now
    }

    /** the line at the top of a shared PDF (a company, a team), kept from one share to the next */
    private val _pdfHeader = MutableStateFlow(prefs.getString(PDF_HEADER, "").orEmpty())
    val pdfHeader: StateFlow<String> = _pdfHeader.asStateFlow()

    fun setPdfHeader(text: String) {
        prefs.edit().putString(PDF_HEADER, text).apply()
        _pdfHeader.value = text
    }

    /** Skyr by C-Cure's colours instead of the phone's (Material You) */
    private val _brandColors = MutableStateFlow(prefs.getBoolean(BRAND_COLORS, false))
    val brandColors: StateFlow<Boolean> = _brandColors.asStateFlow()

    fun setBrandColors(on: Boolean) {
        prefs.edit().putBoolean(BRAND_COLORS, on).apply()
        _brandColors.value = on
    }

    /** when the last backup was saved (epoch ms), shown under Backup in Settings; null: never */
    private val _lastBackup = MutableStateFlow(prefs.getLong(LAST_BACKUP, 0L).takeIf { it > 0 })
    val lastBackup: StateFlow<Long?> = _lastBackup.asStateFlow()

    fun setLastBackup(at: Long) {
        prefs.edit().putLong(LAST_BACKUP, at).apply()
        _lastBackup.value = at
    }

    /** tell the voices apart after each transcription, once the voice model is on the phone */
    private val _voicesOn = MutableStateFlow(prefs.getBoolean(VOICES_ON, true))
    val voicesOn: StateFlow<Boolean> = _voicesOn.asStateFlow()

    fun setVoicesOn(on: Boolean) {
        prefs.edit().putBoolean(VOICES_ON, on).apply()
        _voicesOn.value = on
    }

    /** offer the calendar event a meeting was held in (READ_CALENDAR granted) */
    private val _calendarOn = MutableStateFlow(prefs.getBoolean(CALENDAR_ON, false))
    val calendarOn: StateFlow<Boolean> = _calendarOn.asStateFlow()

    fun setCalendarOn(on: Boolean) {
        prefs.edit().putBoolean(CALENDAR_ON, on).apply()
        _calendarOn.value = on
    }

    /** no logo on shared PDFs: the person took the default one away */
    var pdfLogoHidden: Boolean
        get() = prefs.getBoolean(PDF_LOGO_HIDDEN, false)
        set(value) = prefs.edit().putBoolean(PDF_LOGO_HIDDEN, value).apply()

    private companion object {
        const val AUTO_TEMPLATES = "autoTemplates"
        const val LIBRARY_ON = "libraryOn"
        const val DETAILS_ON = "detailsOn"
        const val PDF_LOGO_HIDDEN = "pdfLogoHidden"
        const val VOICES_ON = "voicesOn"
        const val CALENDAR_ON = "calendarOn"
        const val BRAND_COLORS = "brandColors"
        const val LAST_BACKUP = "lastBackup"
        const val PDF_HEADER = "pdfHeader"
        const val LANGUAGE = "language"
        const val WIFI_ONLY = "wifiOnly"
        const val NOTES_MODEL = "notesModel"
    }
}
