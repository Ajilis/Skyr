package io.github.ajilis.skyr.core.processing

import io.github.ajilis.skyr.core.audio.WavWriter
import io.github.ajilis.skyr.core.details.Tags
import io.github.ajilis.skyr.core.documents.Template
import io.github.ajilis.skyr.core.documents.TemplateStore
import io.github.ajilis.skyr.core.documents.Templates
import io.github.ajilis.skyr.core.engine.ChatOptions
import io.github.ajilis.skyr.core.engine.FakeEngines.FakeLlm
import io.github.ajilis.skyr.core.engine.FakeEngines.FakeTranscriber
import io.github.ajilis.skyr.core.engine.Llm
import io.github.ajilis.skyr.core.model.MeetingKind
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

    /** a model that also finds the details: two of the tags (and one that isn't the person's), a client, a place */
    private class DetailingLlm(private val fake: FakeLlm = FakeLlm()) : Llm by fake {
        override suspend fun chat(prompt: String, onToken: (String) -> Unit, options: ChatOptions): String = when {
            prompt.startsWith("Now give this meeting a title") -> "Appel prospect Dupont"
            prompt.startsWith("Now say what this meeting is about") || prompt.startsWith("Here are the notes of a meeting") ->
                "Tags: Commercial, Prospect, Inventé\nClient: Dupont SA\nProject: NONE\nPlace: Lyon"
            else -> fake.chat(prompt, onToken, options)
        }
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

    @Test fun `after the notes, the model's details are added, never over what the person typed`() = runTest {
        val id = stoppedMeeting()
        store.update(id) { it.copy(place = "Agence Part-Dieu") }

        MeetingProcessor(store, FakeTranscriber(), DetailingLlm(), details = { Tags.vocabulary(emptyList()) }).process(id)

        val after = store.get(id)!!
        assertEquals("Appel prospect Dupont", after.title)
        assertEquals(listOf("Commercial", "Prospect"), after.tags)
        assertEquals("Dupont SA", after.client)
        assertEquals("Agence Part-Dieu", after.place)
        assertNull(after.project)
    }

    @Test fun `with the discovery turned off, nothing is added`() = runTest {
        val id = stoppedMeeting()

        MeetingProcessor(store, FakeTranscriber(), DetailingLlm()).process(id)

        val after = store.get(id)!!
        assertEquals(emptyList<String>(), after.tags)
        assertNull(after.client)
    }

    @Test fun `a meeting written before finds its details in its notes, and in its title`() = runTest {
        val id = stoppedMeeting(title = "Visite chantier Atlas", source = TitleSource.USER)
        MeetingProcessor(store, FakeTranscriber(), FakeLlm()).process(id)

        val found = MeetingProcessor(store, FakeTranscriber(), DetailingLlm()).discover(id, Tags.vocabulary(emptyList()))

        assertEquals("Dupont SA", found.client)
        assertEquals(listOf("Commercial", "Prospect", "Terrain"), store.get(id)!!.tags)
        assertEquals("Lyon", store.get(id)!!.place)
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

    @Test fun `documents asked for later are saved beside the notes, the first one titling an untitled meeting`() = runTest {
        val id = stoppedMeeting()
        val processor = MeetingProcessor(store, FakeTranscriber(), TitlingLlm(), autoTemplates = { emptyList() }, now = { 42L })
        processor.process(id)
        // no automatic document: transcribed, nothing written, still untitled
        assertEquals(MeetingState.READY, store.get(id)!!.state)
        assertEquals(null, store.notes(id).enhanced)
        assertEquals(TitleSource.GENERIC, store.get(id)!!.titleSource)

        store.update(id) { it.copy(kind = MeetingKind.VIDEO) }
        val seen = mutableListOf<String>()
        processor.write(id, listOf(Template(Templates.MINUTES, "Compte rendu"), Template(Templates.ACTIONS, "Actions")), "court", onDocument = { seen += it })

        val after = store.get(id)!!
        assertEquals(listOf(Templates.MINUTES, Templates.ACTIONS), seen)
        assertEquals(MeetingState.READY, after.state)
        assertEquals(listOf("Compte rendu", "Actions"), after.documents.map { it.name })
        assertEquals("court", after.documents.first().instruction)
        assertEquals(42L, after.documents.first().writtenAt)
        assertTrue(store.document(id, Templates.MINUTES)!!.isNotEmpty())
        assertEquals("Budget 2027", after.title)
        assertEquals(TitleSource.AUTO, after.titleSource)

        // written again: same place in the list, the new text
        processor.write(id, listOf(Template(Templates.MINUTES, "Compte rendu")))
        assertEquals(listOf(Templates.MINUTES, Templates.ACTIONS), store.get(id)!!.documents.map { it.template })
        assertEquals(null, store.get(id)!!.documents.first().instruction)
        store.deleteDocument(id, Templates.ACTIONS)
        assertEquals(listOf(Templates.MINUTES), store.get(id)!!.documents.map { it.template })
        assertEquals(null, store.document(id, Templates.ACTIONS))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a template id never names a file outside the meeting`() {
        store.document(store.create().id, "../meeting")
    }

    @Test fun `the person's templates are kept in a file`() {
        val file = Files.createTempDirectory("skyr-templates").toFile().resolve("templates.json")
        val templates = TemplateStore(file)
        val mine = Template(Templates.newCustomId(), "Entretien de recrutement", "Évaluer le candidat", listOf("Profil", "Points forts"))
        templates.save(mine)
        templates.save(mine.copy(name = "Entretien"))
        assertEquals(listOf("Entretien"), TemplateStore(file).custom.value.map { it.name })
        templates.delete(mine.id)
        assertTrue(TemplateStore(file).custom.value.isEmpty())
    }

    /** a meeting transcribed from 2 s of audio, 10:00:00 to 10:00:02, and a second file of 1 s */
    private suspend fun transcribedMeeting(): Pair<String, java.io.File> {
        val id = stoppedMeeting()
        store.update(id) { it.copy(startedAt = 36_000_000, endedAt = 36_002_000) }
        MeetingProcessor(store, FakeTranscriber(), FakeLlm()).process(id)
        val part = Files.createTempFile("skyr-part", ".wav").toFile()
        WavWriter(part).use { it.write(ShortArray(16_000)) }
        return id to part
    }

    @Test fun `a second recording added after, its lines follow, the meeting ends later, the notes are written again`() = runTest {
        val (id, part) = transcribedMeeting()
        store.setEnhancedNotes(id, "old notes")

        MeetingProcessor(store, FakeTranscriber(), FakeLlm()).addRecording(id, part, first = false)

        val after = store.get(id)!!
        assertEquals(MeetingState.READY, after.state)
        assertEquals(2_000L + MeetingProcessor.GAP_MS + 1_000, WavWriter.durationMs(store.audioFile(id)))
        val lines = store.transcript(id)
        assertEquals(2, lines.size)
        assertEquals(0L, lines[0].startMs)
        assertEquals(2_000L + MeetingProcessor.GAP_MS, lines[1].startMs)
        assertEquals(36_000_000L, after.startedAt)
        assertEquals(36_002_000L + MeetingProcessor.GAP_MS + 1_000, after.endedAt)
        assertTrue(store.notes(id).enhanced != "old notes")
    }

    @Test fun `a second recording added before, its lines come first, the meeting's move later, it began earlier`() = runTest {
        val (id, part) = transcribedMeeting()

        MeetingProcessor(store, FakeTranscriber(), FakeLlm()).addRecording(id, part, first = true)

        val after = store.get(id)!!
        val lines = store.transcript(id)
        assertEquals(listOf(0L, 1_000L + MeetingProcessor.GAP_MS), lines.map { it.startMs })
        assertEquals(1_000L, lines[0].endMs)
        assertEquals(36_000_000L - 1_000 - MeetingProcessor.GAP_MS, after.startedAt)
        assertEquals(36_002_000L, after.endedAt)
        assertEquals(MeetingState.READY, after.state)
    }
}
