package io.github.ajilis.skyr.core.processing

import io.github.ajilis.skyr.core.audio.WavWriter
import io.github.ajilis.skyr.core.engine.FakeEngines.FakeLlm
import io.github.ajilis.skyr.core.engine.FakeEngines.FakeTranscriber
import io.github.ajilis.skyr.core.model.MeetingState
import io.github.ajilis.skyr.core.model.TitleSource
import io.github.ajilis.skyr.core.store.MeetingStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class MeetingProcessorTest {
    private val store = MeetingStore(Files.createTempDirectory("skyr-proc").toFile())
    private val processor = MeetingProcessor(store, FakeTranscriber(), FakeLlm())

    @Test fun `a stopped recording ends with a transcript, notes and a title`() = runTest {
        val m = store.create()
        WavWriter(store.audioFile(m.id)).use { it.write(ShortArray(32_000)) }
        store.setState(m.id, MeetingState.STOPPED)

        processor.process(m.id)

        val after = store.get(m.id)!!
        assertEquals(MeetingState.READY, after.state)
        assertEquals(TitleSource.AUTO, after.titleSource)
        assertEquals("Réunion enregistrée avec Skyr", after.title)
        assertEquals(1, store.transcript(m.id).size)
        assertTrue(store.notes(m.id).enhanced!!.startsWith("## Notes factices"))
    }

    @Test fun `a title the person typed is kept`() = runTest {
        val m = store.create()
        store.update(m.id) { it.copy(title = "Mon titre", titleSource = TitleSource.USER) }
        WavWriter(store.audioFile(m.id)).use { it.write(ShortArray(16_000)) }
        store.setState(m.id, MeetingState.STOPPED)

        processor.process(m.id)

        assertEquals("Mon titre", store.get(m.id)!!.title)
    }

    @Test fun `after a crash, an open recording is repaired and queued again`() {
        val m = store.create()
        store.audioFile(m.id).writeBytes(WavWriter.header(0) + ByteArray(32_000))
        store.update(m.id) { it.copy(state = MeetingState.RECORDING, startedAt = 10_000) }

        val again = processor.recoverInterrupted()

        assertEquals(listOf(m.id), again)
        val after = store.get(m.id)!!
        assertEquals(MeetingState.STOPPED, after.state)
        assertEquals(11_000L, after.endedAt)
    }
}
