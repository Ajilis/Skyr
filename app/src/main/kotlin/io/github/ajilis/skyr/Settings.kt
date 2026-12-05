package io.github.ajilis.skyr

import android.content.Context
import io.github.ajilis.skyr.core.catalog.Catalog
import io.github.ajilis.skyr.core.catalog.Role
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

    private companion object {
        const val LANGUAGE = "language"
        const val WIFI_ONLY = "wifiOnly"
        const val NOTES_MODEL = "notesModel"
    }
}
