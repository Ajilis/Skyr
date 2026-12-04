package io.github.ajilis.skyr.core.catalog

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The models Skyr can download: a phone-sized subset of Yogurt's catalog, shipped as `catalog.json` in this module. */
@Serializable
data class Catalog(val version: Int, val models: List<ModelEntry>) {
    fun byId(id: String) = models.firstOrNull { it.id == id }
    fun role(role: Role) = models.filter { it.role == role }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun parse(text: String): Catalog = json.decodeFromString(serializer(), text)
        fun bundled(): Catalog = parse(
            Catalog::class.java.getResourceAsStream("/catalog.json")!!.bufferedReader().use { it.readText() },
        )
    }
}

@Serializable
enum class Role {
    @SerialName("asr") ASR,
    @SerialName("notes") NOTES,
    @SerialName("embedding") EMBEDDING,
}

@Serializable
data class ModelEntry(
    val id: String,
    val role: Role,
    val name: String,
    val license: String,
    val url: String,
    val sha256: String,
    /** for display */
    val sizeGB: Double,
    /** exact size when known: the download is checked against it before the hash is computed */
    val bytes: Long? = null,
    /** what the license asks to show (CC BY 4.0) */
    val attribution: String? = null,
    /** ISO 639-1 codes this speech model covers; empty means every language Whisper knows */
    val languages: List<String> = emptyList(),
    val contextMax: Int? = null,
    val agentScore: Int? = null,
    val chatScore: Int? = null,
) {
    /** the file name on disk: the last part of the URL, as Yogurt's downloader names it */
    val fileName: String get() = url.substringAfterLast('/')
}

/**
 * Which models a phone gets. A first version of Yogurt's packages/picker, much simpler: a phone has no separate
 * graphics memory to weigh, and the speed of each model on real phones is still to be measured.
 */
object ModelPicker {
    /**
     * HYPOTHESIS, to be measured in milestone M3 on real phones: the RAM a phone needs for each notes model, with
     * room left for Android and the recording. Change these numbers from measurements, not from guesses.
     */
    val NOTES_TIERS: List<Pair<Double, String>> = listOf(
        12.0 to "gemma-4-e4b",
        8.0 to "gemma-4-e2b",
        0.0 to "qwen3-1.7b",
    )

    fun notesModel(catalog: Catalog, totalRamGB: Double): ModelEntry =
        NOTES_TIERS.first { (minRam, _) -> totalRamGB >= minRam }.let { (_, id) -> catalog.byId(id)!! }

    /**
     * Parakeet for the 25 languages it covers (French and English among them) and for Auto, since it detects them
     * itself; Whisper for the rest. Yogurt does the same on computers fast enough for Parakeet.
     */
    fun speechModel(catalog: Catalog, language: String?): ModelEntry {
        val parakeet = parakeet(catalog)
        if (language == null || language in parakeet.languages) return parakeet
        return catalog.byId(WHISPER)!!
    }

    /** the speech models [speechModel] can pick, Parakeet first */
    fun speechModels(catalog: Catalog): List<ModelEntry> = listOf(parakeet(catalog), catalog.byId(WHISPER)!!)

    private const val WHISPER = "whisper-small-q5_1"
    private fun parakeet(catalog: Catalog) = catalog.role(Role.ASR).first { it.id.startsWith("parakeet") }
}
