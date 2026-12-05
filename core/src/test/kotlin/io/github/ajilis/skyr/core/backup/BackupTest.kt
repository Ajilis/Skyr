package io.github.ajilis.skyr.core.backup

import io.github.ajilis.skyr.core.audio.WavWriter
import io.github.ajilis.skyr.core.documents.Template
import io.github.ajilis.skyr.core.documents.TemplateStore
import io.github.ajilis.skyr.core.model.DocumentInfo
import io.github.ajilis.skyr.core.model.Segment
import io.github.ajilis.skyr.core.store.MeetingStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** a backup made on one phone and restored on another (needs JSON: runs on CI) */
class BackupTest {
    private class Phone {
        val root: File = Files.createTempDirectory("skyr-backup").toFile()
        val store = MeetingStore(File(root, "meetings"))
        val templates = TemplateStore(File(root, "templates.json"))
        val ask = File(root, "ask")
        val backup = Backup(File(root, "meetings"), templates, ask)
    }

    private fun filled(): Pair<Phone, String> {
        val phone = Phone()
        val m = phone.store.create("Toiture")
        phone.store.setTranscript(m.id, listOf(Segment(0, 1000, "Le devis est validé.")))
        phone.store.setEnhancedNotes(m.id, "## Décisions\n- Devis validé")
        phone.store.setDocument(m.id, DocumentInfo("minutes", "Compte rendu", 0, 0), "# Compte rendu")
        WavWriter(phone.store.audioFile(m.id)).use { it.write(ShortArray(16_000)) }
        phone.templates.save(Template("custom-abcd1234", "Mon modèle", "Une consigne", listOf("Points")))
        phone.ask.mkdirs()
        File(phone.ask, "11111111-2222-3333-4444-555555555555.json").writeText("{\"id\":\"11111111-2222-3333-4444-555555555555\",\"createdAt\":0,\"updatedAt\":0}")
        return phone to m.id
    }

    private fun names(zip: ByteArray): List<String> = ZipInputStream(ByteArrayInputStream(zip)).use { z ->
        generateSequence { z.nextEntry }.map { it.name }.toList()
    }

    @Test fun `a backup holds the meetings, templates and chats, the audio only when asked`() {
        val (phone, id) = filled()
        val without = ByteArrayOutputStream().also { phone.backup.export(it, withAudio = false) }.toByteArray()
        val with = ByteArrayOutputStream().also { phone.backup.export(it, withAudio = true) }.toByteArray()
        assertTrue(names(without).containsAll(listOf(Backup.README_NAME, "meetings/$id/meeting.json", "meetings/$id/transcript.json", "meetings/$id/notes.md", "meetings/$id/documents/minutes.md", "templates.json")))
        assertFalse("meetings/$id/audio.wav" in names(without))
        assertTrue("meetings/$id/audio.wav" in names(with))
        assertTrue(phone.backup.size(true) > phone.backup.size(false))
    }

    @Test fun `restoring adds what the phone lacks and keeps what it has`() {
        val (old, id) = filled()
        val zip = ByteArrayOutputStream().also { old.backup.export(it, withAudio = true) }.toByteArray()
        val fresh = Phone()
        val kept = fresh.store.create("Déjà là")
        val counts = fresh.backup.restore(ByteArrayInputStream(zip), zip.size.toLong())
        assertEquals(Backup.Counts(meetings = 1, templates = 1, conversations = 1), counts)
        assertEquals("Toiture", fresh.store.get(id)?.title)
        assertEquals("Le devis est validé.", fresh.store.transcript(id).single().text)
        assertEquals("# Compte rendu", fresh.store.document(id, "minutes"))
        assertTrue(fresh.store.audioFile(id).exists())
        assertEquals("Déjà là", fresh.store.get(kept.id)?.title)
        assertEquals(listOf("custom-abcd1234"), fresh.templates.custom.value.map { it.id })
        // a second time: nothing new
        assertEquals(Backup.Counts(0, 0, 0), fresh.backup.restore(ByteArrayInputStream(zip)))
        assertFalse(File(fresh.root, "meetings/.restoring").exists())
    }

    @Test fun `entries named anything else are skipped, nothing is written outside`() {
        val evil = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z ->
                for (name in listOf("../evil.txt", "meetings/../../evil.txt", "meetings/11111111-2222-3333-4444-555555555555/../x/meeting.json", "ask/../templates.json", "meetings/abc/meeting.json")) {
                    z.putNextEntry(ZipEntry(name)); z.write("x".toByteArray()); z.closeEntry()
                }
            }
        }.toByteArray()
        val phone = Phone()
        assertEquals(Backup.Counts(0, 0, 0), phone.backup.restore(ByteArrayInputStream(evil)))
        assertFalse(File(phone.root.parentFile, "evil.txt").exists())
        assertFalse(File(phone.root, "evil.txt").exists())
        assertTrue(phone.store.list().isEmpty())
    }
}
