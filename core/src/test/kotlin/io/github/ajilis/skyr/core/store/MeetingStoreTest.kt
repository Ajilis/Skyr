package io.github.ajilis.skyr.core.store

import io.github.ajilis.skyr.core.model.MeetingState
import io.github.ajilis.skyr.core.model.Segment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class MeetingStoreTest {
    private val root: File = Files.createTempDirectory("skyr-store").toFile()
    private var clock = 1_000L
    private val store = MeetingStore(root) { clock }

    @Test fun `a meeting is a folder of readable files`() {
        val m = store.create(title = "Point budget")
        store.setMyNotes(m.id, "valider le budget")
        store.setEnhancedNotes(m.id, "## Budget\n- Validé")
        store.setTranscript(m.id, listOf(Segment(0, 1000, "Bonjour", speaker = "Speaker 1")))
        store.setState(m.id, MeetingState.READY)

        val dir = File(root, m.id)
        assertTrue(File(dir, "meeting.json").readText().contains("\"state\": \"ready\""))
        assertEquals("valider le budget", File(dir, "my-notes.md").readText())
        assertEquals("## Budget\n- Validé", store.notes(m.id).enhanced)
        assertEquals("Speaker 1", store.transcript(m.id).single().speaker)
        assertTrue("no temporary file left behind", dir.listFiles()!!.none { it.name.endsWith(".tmp") })
    }

    @Test fun `list is newest first and hides the trash`() {
        val a = store.create("A")
        clock = 2_000
        val b = store.create("B")
        assertEquals(listOf(b.id, a.id), store.list().map { it.id })
        store.trash(b.id)
        assertEquals(listOf(a.id), store.list().map { it.id })
        assertEquals(2, store.list(includeTrashed = true).size)
        store.restore(b.id)
        assertNull(store.get(b.id)!!.trashedAt)
    }

    @Test fun `every change bumps the version screens listen to`() {
        val before = store.version.value
        val m = store.create()
        store.setMyNotes(m.id, "x")
        assertEquals(before + 2, store.version.value)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `an id that is not a UUID never reaches the file system`() {
        store.dir("../../etc")
    }
}
