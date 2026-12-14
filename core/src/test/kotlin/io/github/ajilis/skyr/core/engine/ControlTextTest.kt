package io.github.ajilis.skyr.core.engine

import io.github.ajilis.skyr.core.engine.ControlText.cleanAnswer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Yogurt's control-tags.test.ts, case for case, plus Qwen3's thinking and the prompt formats. */
class ControlTextTest {
    // replies seen from Gemma 4 in Yogurt's model eval
    private val sorted = "<channel|><tool_call|><tool_response>response:list_files{{\"files\": [\"IMG_4410.jpg\", \"song.mp3\"]}}<tool_call|><channel|>I've sorted the files into folders by type."
    private val planThenAnswer = "I will re-run the logic to generate the moves.json file.\n\nHere is the plan: call move_files.<channel|>I have sorted the files in your project folder."
    private val cutThought = "write_fileto save it asinkob.txt`.<channel|>Jeg har oprettet indkøbslisten i filen indkob.txt."

    private fun run(chunks: List<String>, onThought: (String) -> Unit = {}): String {
        val c = ControlText.Stream(onThought)
        return chunks.joinToString("") { c.push(it) } + c.end()
    }

    @Test fun `drops a made-up tool result and the tags around it`() {
        assertEquals("I've sorted the files into folders by type.", cleanAnswer(sorted))
    }

    @Test fun `text before the end-of-thinking tag was thinking, not the answer`() {
        assertEquals("I have sorted the files in your project folder.", cleanAnswer(planThenAnswer))
        assertEquals("Jeg har oprettet indkøbslisten i filen indkob.txt.", cleanAnswer(cutThought))
    }

    @Test fun `an answer with only a trailing tag keeps its text`() {
        assertEquals("Done.", cleanAnswer("Done.<channel|>"))
        assertEquals("", cleanAnswer("<|channel>thought\n"))
    }

    @Test fun `leaves ordinary text, code and HTML alone`() {
        val t = "Use <b>bold</b> and `a < b` or <channel> in prose; x <|y"
        assertEquals(t, cleanAnswer(t))
    }

    @Test fun `a tag split across chunks never shows`() {
        assertEquals("Hi there", run(listOf("Hi", " <chan", "nel|>there")))
    }

    @Test fun `a made-up tool result is hidden while it streams`() {
        assertEquals("Done", run(listOf("<tool_response>resp", "onse:list_files{{\"a\":1}}", "<tool_call|>", "Done")))
    }

    @Test fun `ordinary less-than passes through once it cannot be a tag`() {
        assertEquals("a < b and <b>x</b>", run(listOf("a <", " b and <b>x</b>")))
    }

    @Test fun `a reply that opens with a thinking tag is thinking, to its end or all of it`() {
        val leaked = "<thought\n> I need to look at the folder first.\n\nThe user's project is \"Notes\".\n\nPlan:\n1. List files."
        assertEquals("", cleanAnswer(leaked))
        assertEquals("Here are your notes.", cleanAnswer("<thought>\nList the folder.\n</thought>\nHere are your notes."))
        assertEquals("Done.", cleanAnswer("<|channel|>thought\nhm<channel|>Done."))
        assertEquals("Done.", cleanAnswer("  <think>\nhm</think>Done."))
    }

    @Test fun `also right after an end-of-thinking tag`() {
        assertEquals(
            "I've renamed groceries.txt to shopping.txt.",
            cleanAnswer("<channel|><thought The file has been renamed. I will tell the user. </thought>I've renamed groceries.txt to shopping.txt."),
        )
        assertEquals("", cleanAnswer("<channel|><thought The file has been renamed."))
        assertEquals("Done.", run(listOf("<channel|>", "<thought The file", " is renamed.</thought>", "Done.")))
    }

    @Test fun `only at the start, and only as a tag`() {
        assertEquals("Your <thought> tags are fine.", cleanAnswer("Your <thought> tags are fine."))
        assertEquals("<thoughtful> is not a tag", cleanAnswer("<thoughtful> is not a tag"))
    }

    @Test fun `while streaming, the thought goes to the thinking, not the reply`() {
        val thought = StringBuilder()
        val out = run(listOf("<tho", "ught\n> I need", " to look.", "</thought>", "\nHere you go.")) { thought.append(it) }
        assertEquals("Here you go.", out)
        assertTrue(thought.contains("I need to look."))
        assertEquals("<thoughtful idea", run(listOf("<thoughtful", " idea")))
    }

    @Test fun `a thought Qwen3 opens anyway stays out of the notes`() {
        assertEquals("## Décisions\n- Budget voté.", run(listOf("<think>\nLe budget", "…</think>\n\n## Décisions\n", "- Budget voté.")))
    }

    @Test fun `Gemma 4 and ChatML prompts keep the person's words apart from the markers`() {
        val gemma = ChatFormat.parts("gemma4", listOf("Notes ?", "## Notes", "Un titre ?"))
        assertEquals(
            "<|turn>user\nNotes ?<turn|>\n<|turn>model\n## Notes<turn|>\n<|turn>user\nUn titre ?<turn|>\n<|turn>model\n",
            gemma.joinToString("") { it.text },
        )
        assertEquals(listOf("Notes ?", "## Notes", "Un titre ?"), gemma.filter { !it.special }.map { it.text })

        val qwen = ChatFormat.parts("qwen3", listOf("Notes ?"))
        assertEquals(
            "<|im_start|>user\nNotes ?<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n",
            qwen.joinToString("") { it.text },
        )
        assertEquals(0.6f, Sampling.forArchitecture("qwen3").temperature)
        assertEquals(64, Sampling.forArchitecture("gemma4").topK)
    }

    @Test fun `LFM3 answers without thinking, as its own template does`() {
        val lfm = ChatFormat.parts("lfm3", listOf("Notes ?", "## Notes", "Un titre ?"))
        assertEquals(
            "<|startoftext|><|im_start|>user\nNotes ?<|im_end|>\n<|im_start|>assistant\n<think></think>## Notes<|im_end|>\n" +
                "<|im_start|>user\nUn titre ?<|im_end|>\n<|im_start|>assistant\n<think></think>",
            lfm.joinToString("") { it.text },
        )
        assertEquals(listOf("Notes ?", "## Notes", "Un titre ?"), lfm.filter { !it.special }.map { it.text })
        assertEquals(lfm, ChatFormat.parts("lfm2moe", listOf("Notes ?", "## Notes", "Un titre ?")))
        assertEquals(80, Sampling.forArchitecture("lfm2moe").topK)
        assertEquals(0.1f, Sampling.forArchitecture("lfm3").temperature)
        assertEquals(1.1f, Sampling.forArchitecture("lfm3").repeatPenalty)
    }

    @Test fun `Luciole opens with its own system turn, then ChatML`() {
        val luciole = ChatFormat.parts("nemotron_h", listOf("Notes ?"))
        assertEquals(
            "<|im_start|>system\nYou are a helpful AI assistant named Luciole, trained by LINAGORA and OpenLLM France.<|im_end|>\n" +
                "<|im_start|>user\nNotes ?<|im_end|>\n<|im_start|>assistant\n",
            luciole.joinToString("") { it.text },
        )
        assertEquals(luciole, ChatFormat.parts("nemotron", listOf("Notes ?")))
        assertEquals(0.1f, Sampling.forArchitecture("nemotron").minP)
    }

    @Test fun `Ministral 3 gets a short system prompt of Skyr's, not Le Chat's, and the start token from the tokenizer`() {
        val mistral = ChatFormat.parts("mistral3", listOf("Notes ?", "## Notes", "Un titre ?"))
        val text = mistral.joinToString("") { it.text }
        assertTrue(text.startsWith("[SYSTEM_PROMPT]You help a person with their meetings"))
        assertTrue(text.endsWith("[/SYSTEM_PROMPT][INST]Notes ?[/INST]## Notes</s>[INST]Un titre ?[/INST]"))
        assertTrue(mistral.none { it.text == "<s>" })
        assertEquals(listOf("[INST]", "[/INST]", "</s>", "[INST]", "[/INST]"), mistral.filter { it.special }.map { it.text }.drop(2))
        assertTrue(Sampling.forArchitecture("mistral3").temperature < 0.1f)
    }
}
