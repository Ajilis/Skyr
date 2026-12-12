package io.github.ajilis.skyr.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import io.github.ajilis.skyr.R
import io.github.ajilis.skyr.core.catalog.Catalog
import io.github.ajilis.skyr.core.catalog.ModelEntry
import io.github.ajilis.skyr.core.catalog.Role

/**
 * How a model shows in Skyr: a level ("Precise", "Balanced"…) instead of its name, and its power where there is a
 * choice between models of one role (null: the only one of its kind). The names, which their licenses ask to credit,
 * stay in About › Licenses, and nowhere else.
 */
data class ModelLevel(@StringRes val label: Int, val power: Int?)

/** the most a power gauge shows */
const val MAX_POWER = 5

fun levelOf(model: ModelEntry): ModelLevel = when {
    model.id.startsWith("parakeet") -> ModelLevel(R.string.level_precise, 5)
    model.id.startsWith("whisper-small") -> ModelLevel(R.string.level_multilingual, 3)
    model.id.startsWith("whisper") -> ModelLevel(R.string.level_light, 2)
    // the notes models, on one scale: how faithful and complete their notes were in tools/model-check (two French
    // meetings with known facts, Skyr's own prompts), not their makers' benchmarks
    model.id == "lfm3-1.7b" -> ModelLevel(R.string.level_fast, 2)
    model.id == "qwen3-1.7b" -> ModelLevel(R.string.level_compact, 2)
    model.id == "ministral-3-3b" -> ModelLevel(R.string.level_detailed, 3)
    model.id == "gemma-4-e2b" -> ModelLevel(R.string.level_balanced, 4)
    model.id == "gemma-4-e4b" -> ModelLevel(R.string.level_advanced, 5)
    else -> ModelLevel(R.string.level_light, null)
}

/** "Precise" */
@Composable
fun levelName(model: ModelEntry): String = stringResource(levelOf(model).label)

/** what a model is for, in lower case: "speech recognition" */
@StringRes
fun roleName(role: Role): Int = when (role) {
    Role.ASR -> R.string.role_asr
    Role.NOTES -> R.string.role_notes
    Role.EMBEDDING -> R.string.role_embedding
    Role.VOICES -> R.string.role_voices
}

/** what a model is for, as a title: "Speech recognition" */
@StringRes
fun roleTitle(role: Role): Int = when (role) {
    Role.ASR -> R.string.speech_models
    Role.NOTES -> R.string.notes_and_documents
    Role.EMBEDDING -> R.string.search_models
    Role.VOICES -> R.string.voices_title
}

/** the model an engine named when it wrote ("Parakeet TDT 0.6B v3, b6123"), to show its level instead */
fun Catalog.byStoredName(stored: String?): ModelEntry? =
    stored?.let { s -> models.firstOrNull { s.startsWith(it.name) } }

/** "model “Precise”", for a line that says which model did the work; null when it isn't one of the catalog's */
@Composable
fun modelWord(catalog: Catalog, stored: String?): String? =
    catalog.byStoredName(stored)?.let { stringResource(R.string.model_named, levelName(it)) }

/** "Power ■■■■□": filled bars for the model's power, read out as "Power 4 out of 5" */
@Composable
fun PowerGauge(power: Int, modifier: Modifier = Modifier) {
    val said = stringResource(R.string.power_of, power, MAX_POWER)
    Row(
        modifier.clearAndSetSemantics { contentDescription = said },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.power), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            repeat(MAX_POWER) { i ->
                Box(
                    Modifier
                        .size(width = 14.dp, height = 6.dp)
                        .background(
                            if (i < power) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                            RoundedCornerShape(3.dp),
                        ),
                )
            }
        }
    }
}
