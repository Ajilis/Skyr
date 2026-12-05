package io.github.ajilis.skyr.core.processing

import io.github.ajilis.skyr.core.audio.WavWriter
import io.github.ajilis.skyr.core.engine.ChatOptions
import io.github.ajilis.skyr.core.engine.FakeEngines.FakeLlm
import io.github.ajilis.skyr.core.engine.FakeEngines.FakeTranscriber
import io.github.ajilis.skyr.core.engine.Llm
import io.github.ajilis.skyr.core.model.MeetingState
import io.github.ajilis.skyr.core.model.NotesRun
import io.github.ajilis.skyr.core.model.Source
import io.github.ajilis.skyr.core.model.TitleSource
import io.github.ajilis.skyr.core.model.TranscriptionRun
import io.github.ajilis.skyr.core.store.MeetingStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class MeetingProcessorTest {
    private val store = MeetingStore(Files.createTempDirectory("skyr-proc").toFile())

    /** the stand-in, except that it gives every meeting a title, as a real model would */
    private class TitlingLlm(private val fake: FakeLlm = FakeLlm()) : Llm by fake {
        override suspend fun chat(prompt: String, onToken: (String) -> Unit, options: ChatOptions): String =
            if (prompt.startsWith("Now give this meeting a title")) "Budget 2027" else fake.chat(prompt, onToken, options)
    }

    private fun stoppedMeeting(title: String = "", source: TitleSource = TitleSource.GENERIC): String {
        val m = store.create(title = title)
        store.update(m.id) { it.copy(titleSource = source) }
        WavWriter(store.audioFile(m.id)).use { it.write(ShortArray(32_000)) }
        store.setState(m.id, MeetingState.STOPPED)
        return m.id
    }

    @Test fun `a stopped recording ends with a transcript, notes and the model's title`() = runTest {
        val id = stoppedMeeting()

        var now = 0L
        MeetingProcessor(store, FakeTranscriber(), TitlingLlm(), clock = { now.also { now += 750 } }).process(id)

        val after = store.get(id)!!
        assertEquals(MeetingState.READY, after.state)
        assertEquals(TitleSource.AUTO, after.titleSource)
        assertEquals("Budget 2027", after.title)
        assertEquals(1, store.transcript(id).size)
        assertTrue(store.notes(id).enhanced!!.startsWith("## Notes factices"))
        // 2 s of audio, timed by the clock above; the stand-ins name no model
        assertEquals(TranscriptionRun(audioMs = 2_000, tookMs = 750, model = null), after.transcription)
        assertEquals(NotesRun(tookMs = 750, model = null), after.notesRun)
    }

    @Test fun `a title the person typed is kept`() = runTest {
        val id = stoppedMeeting(title = "Mon titre", source = TitleSource.USER)

        MeetingProcessor(store, FakeTranscriber(), TitlingLlm()).process(id)

        assertEquals("Mon titre", store.get(id)!!.title)
    }

    @Test fun `the stand-in engines leave an imported file's name as the title`() = runTest {
        val id = stoppedMeeting(title = "Dictaphone 12")

        MeetingProcessor(store, FakeTranscriber(), FakeLlm()).process(id)

        val after = store.get(id)!!
        assertEquals("Dictaphone 12", after.title)
        assertEquals(TitleSource.GENERIC, after.titleSource)
    }

    @Test fun `after a crash, an open recording is repaired and queued again`() {
        val m = store.create()
        store.audioFile(m.id).writeBytes(WavWriter.header(0) + ByteArray(32_000))
        store.update(m.id) { it.copy(state = MeetingState.RECORDING, startedAt = 10_000) }

        val again = MeetingProcessor(store, FakeTranscriber(), FakeLlm()).recoverInterrupted()

        assertEquals(listOf(m.id), again)
        val after = store.get(m.id)!!
        assertEquals(MeetingState.STOPPED, after.state)
        assertEquals(11_000L, after.endedAt)
    }

    @Test fun `after a crash, an import cut short is removed and a draft note is kept`() {
        val import = store.create(title = "Dictaphone 13", source = Source.AUDIO_FILE)
        store.audioFile(import.id).writeBytes(WavWriter.header(0) + ByteArray(3_200))
        val draft = store.create()

        val again = MeetingProcessor(store, FakeTranscriber(), FakeLlm()).recoverInterrupted()

        assertTrue(again.isEmpty())
        assertNull(store.get(import.id))
        assertEquals(MeetingState.DRAFT, store.get(draft.id)!!.state)
    }
}
