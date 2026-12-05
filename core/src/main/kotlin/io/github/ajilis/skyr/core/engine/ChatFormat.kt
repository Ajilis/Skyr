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
            else -> {
                // ChatML: Qwen and most others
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

        fun forArchitecture(architecture: String): Sampling = if (architecture == ChatFormat.GEMMA4) GEMMA4 else QWEN
    }
}
