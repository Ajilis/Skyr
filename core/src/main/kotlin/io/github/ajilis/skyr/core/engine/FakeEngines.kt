package io.github.ajilis.skyr.core.engine

import io.github.ajilis.skyr.core.audio.WavWriter
import io.github.ajilis.skyr.core.model.Segment
import io.github.ajilis.skyr.core.notes.roughTokens
import java.io.File

/**
 * Stand-ins for the native engines, so recording → transcript → notes runs end to end today. What they write says
 * plainly that it is a stand-in: nobody should mistake it for a real transcript or real notes.
 */
object FakeEngines {

    class FakeTranscriber : Transcriber {
        override suspend fun transcribe(wav: File, language: String?, onProgress: (Float) -> Unit): List<Segment> {
            val ms = WavWriter.durationMs(wav)
            onProgress(1f)
            if (ms == 0L) return emptyList()
            return listOf(
                Segment(0, ms, "[Transcription factice : ${ms / 1000} s d'audio enregistrées. Le vrai moteur (whisper.cpp) arrive au jalon M2.]"),
            )
        }
    }

    /**
     * Answers each kind of prompt the notes code sends with something of the right shape, and remembers what it was
     * asked so tests can check the prompts.
     */
    class FakeLlm(override val contextSize: Int = 8192) : Llm {
        val prompts = mutableListOf<Pair<String, ChatOptions>>()

        override suspend fun count(texts: List<String>): List<Int> = texts.map { roughTokens(it) }

        override suspend fun chat(prompt: String, onToken: (String) -> Unit, options: ChatOptions): String {
            prompts += prompt to options
            // read at once, as a real model reads a prompt it already holds
            options.onRead?.invoke(1, 1)
            val answer = when {
                // no title: the stand-in knows nothing of the meeting, so a file's name (or "Untitled") stays as it is
                prompt.startsWith("Now give this meeting a title") -> "NONE"
                prompt.startsWith("Now write only the \"## Next steps\"") -> "NONE"
                // nothing found: the stand-in knows nothing of the meeting
                prompt.startsWith("Now say what this meeting is about") || prompt.startsWith("Here are the notes of a meeting") ->
                    "Tags: NONE\nClient: NONE\nProject: NONE\nPlace: NONE"
                options.summary -> "### Partie résumée\n- Résumé factice d'une partie de la réunion."
                else -> listOf(
                    "## Notes factices",
                    "- Le modèle de notes (llama.cpp) arrive au jalon M3 ; ces lignes montrent seulement où les notes s'afficheront.",
                    "- Le prompt envoyé faisait ${prompt.length} caractères.",
                ).joinToString("\n")
            }
            answer.split(" ").forEachIndexed { i, word -> onToken(if (i == 0) word else " $word") }
            return answer
        }
    }
}
