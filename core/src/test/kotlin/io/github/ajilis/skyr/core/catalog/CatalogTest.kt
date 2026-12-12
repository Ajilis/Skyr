package io.github.ajilis.skyr.core.catalog

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CatalogTest {
    private val catalog = Catalog.bundled()

    @Test fun `the bundled catalog has a model for every role, each with a pinned hash`() {
        Role.entries.forEach { role -> assertTrue("no $role model", catalog.role(role).isNotEmpty()) }
        catalog.models.forEach { assertTrue(it.id, Regex("[0-9a-f]{64}").matches(it.sha256)) }
    }

    @Test fun `the notes model follows the phone's memory`() {
        assertEquals("qwen3-1.7b", ModelPicker.notesModel(catalog, 4.0).id)
        assertEquals("gemma-4-e2b", ModelPicker.notesModel(catalog, 6.0).id)
        assertEquals("gemma-4-e2b", ModelPicker.notesModel(catalog, 8.0).id)
        assertEquals("gemma-4-e4b", ModelPicker.notesModel(catalog, 16.0).id)
    }

    @Test fun `every notes model says the memory it needs, and Settings warns below it`() {
        catalog.role(Role.NOTES).forEach { assertTrue(it.id, it.id in ModelPicker.NOTES_MIN_RAM) }
        assertTrue(ModelPicker.tooBig(catalog.byId("ministral-3-3b")!!, 6.0))
        assertFalse(ModelPicker.tooBig(catalog.byId("ministral-3-3b")!!, 8.0))
        assertFalse(ModelPicker.tooBig(catalog.byId("lfm3-1.7b")!!, 4.0))
        assertTrue(ModelPicker.tooBig(catalog.byId("gemma-4-e4b")!!, 8.0))
        assertFalse(ModelPicker.tooBig(catalog.byId("qwen3-1.7b")!!, 3.0))
    }

    @Test fun `the two notes models of Skyr's own are pinned to a commit, with their exact size`() {
        listOf("lfm3-1.7b", "ministral-3-3b").map { catalog.byId(it)!! }.forEach {
            assertTrue(it.url, Regex("/resolve/[0-9a-f]{40}/").containsMatchIn(it.url))
            assertTrue(it.id, it.bytes != null)
        }
        assertTrue(catalog.byId("lfm3-1.7b")!!.attribution!!.contains("10 million"))
    }

    @Test fun `Parakeet for the languages it covers, Whisper for the others`() {
        assertEquals("parakeet-tdt-0.6b-v3-q8_0", ModelPicker.speechModel(catalog, "fr").id)
        assertEquals("parakeet-tdt-0.6b-v3-q8_0", ModelPicker.speechModel(catalog, null).id)
        assertEquals("whisper-small-q5_1", ModelPicker.speechModel(catalog, "ja").id)
        assertEquals(listOf("parakeet-tdt-0.6b-v3-q8_0", "whisper-small-q5_1"), ModelPicker.speechModels(catalog).map { it.id })
    }

    @Test fun `a download is kept only when its hash matches`() = runTest {
        val source = Files.createTempFile("model", ".bin").toFile().apply { writeText("weights") }
        val dir = Files.createTempDirectory("models").toFile()
        val downloader = ModelDownloader(dir)
        fun entry(hash: String) = ModelEntry(
            id = "test", role = Role.NOTES, name = "Test", license = "MIT", url = source.toURI().toURL().toString(),
            sha256 = hash, sizeGB = 0.0, bytes = source.length(),
        )

        val good = entry(ModelDownloader.sha256(source))
        val file = downloader.download(good)
        assertTrue(downloader.isReady(good))
        assertEquals("weights", file.readText())

        downloader.remove(good)
        val bad = entry("0".repeat(64))
        try {
            downloader.download(bad)
            fail("a wrong hash must fail")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("SHA-256"))
        }
        assertFalse(downloader.isReady(bad))
        assertFalse(File(dir, source.name + ".part").exists())
    }

    @Test fun `a download cut short resumes, and a whole one left unchecked is only checked`() = runTest {
        val source = Files.createTempFile("model", ".bin").toFile().apply { writeText("weights") }
        val dir = Files.createTempDirectory("models").toFile()
        val downloader = ModelDownloader(dir)
        val model = ModelEntry(
            id = "test", role = Role.NOTES, name = "Test", license = "MIT", url = source.toURI().toURL().toString(),
            sha256 = ModelDownloader.sha256(source), sizeGB = 0.0, bytes = source.length(),
        )
        // the whole file arrived, then the app was killed before the check: no second download
        File(dir, source.name + ".part").writeText("weights")
        source.delete()
        assertEquals("weights", downloader.download(model).readText())
        assertTrue(downloader.isReady(model))
    }
}
