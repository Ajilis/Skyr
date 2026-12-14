package io.github.ajilis.skyr.core.engine

/**
 * One piece of a prompt. [special] pieces are the format's own markers and are read as control tokens; the others
 * are words (a transcript, a question) and never are, even if they happen to contain "<|im_end|>".
 */
data class PromptPart(val text: String, val special: Boolean)

/**
 * How each model family wants a conversation written, as node-llama-cpp writes it for Yogurt: Gemma 4 with its
 * reasoning off (Gemma4ChatWrapper({ reasoning: false })), Qwen3 in ChatML with an empty thought (what Yogurt's
 * thinking budget of 0 amounts to). No system message: Yogurt's notes send none.
 *
 * Two more, written as their own chat templates write them (read from the GGUF files by tools/model-check):
 * LFM3 in ChatML after its start token (its tokenizer doesn't add it), every answer opened by an empty thought, which
 * is how the template turns reasoning off (enable_thinking=False); Ministral 3 in Mistral's [INST] format, with a
 * short system prompt of our own in place of its default one (Le Chat's, which asks to use tools and to question the
 * person back), since Mistral asks for one that sets the scene.
 */
object ChatFormat {
    /**
     * [turns]: the person, the model, the person… ending with the person (ChatOptions.before, then the prompt).
     * [architecture]: the model file's general.architecture ("gemma4", "qwen3"…).
     */
    fun parts(architecture: String, turns: List<String>): List<PromptPart> {
        require(turns.size % 2 == 1) { "a conversation ends with the person" }
        val out = mutableListOf<PromptPart>()
        fun special(text: String) = out.add(PromptPart(text, true))
        fun words(text: String) = out.add(PromptPart(text, false))
        when (architecture) {
            GEMMA4 -> {
                turns.forEachIndexed { i, text ->
                    special(if (i % 2 == 0) "<|turn>user\n" else "<|turn>model\n")
                    words(text)
                    special("<turn|>\n")
                }
                special("<|turn>model\n")
            }
            // LFM2.5's MoE (LFM2.5-8B-A1B) has LFM3's ChatML. Only for tools/model-check: it isn't in the catalog, since
            // it reasons anyway, the empty thought notwithstanding (docs/notes-models.md)
            LFM3, LFM2MOE -> {
                special("<|startoftext|>")
                turns.forEachIndexed { i, text ->
                    if (i % 2 == 0) special("<|im_start|>user\n") else special("<|im_start|>assistant\n$NO_THOUGHT")
                    words(text)
                    special("<|im_end|>\n")
                }
                special("<|im_start|>assistant\n$NO_THOUGHT")
            }
            MISTRAL3 -> {
                // the start token is the tokenizer's own (add_bos)
                special("[SYSTEM_PROMPT]")
                words(MISTRAL_SYSTEM)
                special("[/SYSTEM_PROMPT]")
                turns.forEachIndexed { i, text ->
                    if (i % 2 == 0) {
                        special("[INST]")
                        words(text)
                        special("[/INST]")
                    } else {
                        words(text)
                        special("</s>")
                    }
                }
            }
            else -> {
                // ChatML: Qwen and most others. Luciole's template always opens with a system turn, its own by default
                if (architecture == NEMOTRON || architecture == NEMOTRON_H) {
                    special("<|im_start|>system\n")
                    words(LUCIOLE_SYSTEM)
                    special("<|im_end|>\n")
                }
                turns.forEachIndexed { i, text ->
                    special(if (i % 2 == 0) "<|im_start|>user\n" else "<|im_start|>assistant\n")
                    words(text)
                    special("<|im_end|>\n")
                }
                special("<|im_start|>assistant\n")
                // Qwen3 thinks unless its thought is given, empty, at the start of the answer (its own template does this)
                if (architecture == QWEN3) special("<think>\n\n</think>\n\n")
            }
        }
        return out
    }

    const val GEMMA4 = "gemma4"
    const val QWEN3 = "qwen3"
    const val LFM3 = "lfm3"
    const val LFM2MOE = "lfm2moe"
    const val MISTRAL3 = "mistral3"
    /**
     * Luciole 1B and 8B (OpenLLM-France), only for tools/model-check: measured and not in the catalog
     * (docs/notes-models.md). NVIDIA's own Nemotron models have another format.
     */
    const val NEMOTRON = "nemotron"
    const val NEMOTRON_H = "nemotron_h"

    /** the system turn Luciole's template puts when none is given */
    private const val LUCIOLE_SYSTEM = "You are a helpful AI assistant named Luciole, trained by LINAGORA and OpenLLM France."

    /** LFM3's thought, given empty: no reasoning before the answer */
    private const val NO_THOUGHT = "<think></think>"

    /** Ministral 3's scene: what Skyr asks of it, in every language (the prompts say which to write in) */
    const val MISTRAL_SYSTEM =
        "You help a person with their meetings: you write notes and documents from what was said, and answer their " +
            "questions about it. Use only what you are given, never invent, and write in the language asked. Write " +
            "dates as they were said: never add a year that wasn't said."
}

/**
 * Sampling as each model's makers recommend it, from Yogurt's engine/sampling.ts. Greedy decoding made long answers
 * fall into word-for-word loops, so every family keeps a little randomness and a presence penalty.
 */
data class Sampling(
    val temperature: Float,
    val topP: Float,
    /** 0: off */
    val topK: Int,
    /** 0: off */
    val minP: Float = 0f,
    val repeatLastN: Int = 256,
    val repeatPenalty: Float = 1.05f,
    val presencePenalty: Float = 0.5f,
) {
    companion object {
        /** Qwen's settings, also the careful choice for anything unknown */
        private val QWEN = Sampling(temperature = 0.6f, topP = 0.95f, topK = 20)
        private val GEMMA4 = Sampling(temperature = 1f, topP = 0.95f, topK = 64)
        /** Liquid's "general" preset for LFM3: temperature 0.1, top-k 50, repetition penalty 1.1 */
        private val LFM3 = Sampling(temperature = 0.1f, topP = 1f, topK = 50, repeatPenalty = 1.1f)
        /** what Liquid's model page runs LFM2.5-8B-A1B with: temperature 0.2, top-k 80, repetition penalty 1.05 */
        private val LFM2MOE = Sampling(temperature = 0.2f, topP = 1f, topK = 80, repeatPenalty = 1.05f)
        /** Mistral asks for a temperature below 0.1 in production */
        private val MISTRAL3 = Sampling(temperature = 0.07f, topP = 0.95f, topK = 0)
        /** Luciole's Modelfile: temperature 0.2, top-k 20, top-p 0.95, min-p 0.1 */
        private val LUCIOLE = Sampling(temperature = 0.2f, topP = 0.95f, topK = 20, minP = 0.1f)

        fun forArchitecture(architecture: String): Sampling = when (architecture) {
            ChatFormat.GEMMA4 -> GEMMA4
            ChatFormat.LFM3 -> LFM3
            ChatFormat.LFM2MOE -> LFM2MOE
            ChatFormat.MISTRAL3 -> MISTRAL3
            ChatFormat.NEMOTRON, ChatFormat.NEMOTRON_H -> LUCIOLE
            else -> QWEN
        }
    }
}
