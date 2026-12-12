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
    /** tells voices apart (TitaNet, through sherpa-onnx) */
    @SerialName("voices") VOICES,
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
    /** an embedding model's vectors are cut to this length */
    val dims: Int? = null,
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
     * The RAM a phone needs for each notes model, with room left for Android and the recording, in GB as sold. Change
     * these numbers from measurements on real phones, not from guesses.
     */
    val NOTES_TIERS: List<Pair<Double, String>> = listOf(
        12.0 to "gemma-4-e4b",
        // measured on a Pixel 6a (6 GB): the notes of 8 min 23 s of audio in 5 min 25 s, in good French, where
        // Qwen3 1.7B took 5 min 52 s and wrote in English with made-up parts. Yogurt's desktop tier is 8 GB: Gemma 4's
        // "E" models are built for phones, and most of the file is never read into memory at once.
        6.0 to "gemma-4-e2b",
        // and not LFM3 1.7B, though smaller and twice as quick: it changed numbers and made up decisions in the
        // comparison of tools/model-check (December 2026), and its license is not free for every business
        0.0 to "qwen3-1.7b",
    )

    /**
     * The RAM each notes model needs, the ones the picker never chooses too: Settings warns below it. Ministral 3 3B
     * is a plain 3.4B model, with no part left on storage like Gemma 4's "E" models: 3.65 GB of weights in 8 bits
     * (the 4-bit file made twice the mistakes, docs/notes-models.md) and about 0.9 GB of cache at 8k tokens. LFM3 1.7B is 1.05 GB and keeps little cache (most of its layers aren't attention).
     */
    val NOTES_MIN_RAM: Map<String, Double> = NOTES_TIERS.associate { (ram, id) -> id to ram } +
        mapOf("ministral-3-3b" to 8.0, "lfm3-1.7b" to 4.0)

    fun notesModel(catalog: Catalog, totalRamGB: Double): ModelEntry =
        NOTES_TIERS.first { (minRam, _) -> totalRamGB >= minRam }.let { (_, id) -> catalog.byId(id)!! }

    /** more than [totalRamGB] advises for this notes model */
    fun tooBig(model: ModelEntry, totalRamGB: Double): Boolean = (NOTES_MIN_RAM[model.id] ?: 0.0) > totalRamGB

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
