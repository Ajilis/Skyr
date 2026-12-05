package io.github.ajilis.skyr.core.backup

import io.github.ajilis.skyr.core.documents.TemplateStore
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * What the person made, as one ZIP file they keep where they like (a USB key, a computer, a cloud of their choice):
 *
 * ```
 * skyr-backup.txt            what it is, for a person who opens it
 * meetings/<id>/…            each meeting's folder as it is (its audio only when asked)
 * templates.json             the person's own templates
 * ask/<id>.json              the chats with Ask
 * ```
 *
 * Not in it: the models (downloaded again) and the search index (made again from the meetings). Restoring adds what
 * the phone doesn't have: a meeting, a template or a chat already here stays as it is.
 */
class Backup(
    private val meetingsDir: File,
    private val templates: TemplateStore,
    private val askDir: File,
) {
    /** what a backup held, or what restoring it added */
    data class Counts(val meetings: Int, val templates: Int, val conversations: Int)

    /** the bytes a backup would hold, to show before it is made */
    fun size(withAudio: Boolean): Long = files(withAudio).sumOf { it.second.length() }

    /**
     * Writes the backup to [out] (closed after). [onProgress]: 0..1 by bytes written. Audio is stored as it is (WAV
     * barely shrinks), the rest compressed.
     */
    fun export(out: OutputStream, withAudio: Boolean, readme: String = README, onProgress: (Float) -> Unit = {}): Counts {
        val files = files(withAudio)
        val total = files.sumOf { it.second.length() }.coerceAtLeast(1)
        var done = 0L
        var lastShown = -1
        ZipOutputStream(out.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(README_NAME))
            zip.write(readme.toByteArray())
            zip.closeEntry()
            val buf = ByteArray(1 shl 16)
            for ((name, file) in files) {
                val entry = ZipEntry(name).apply { time = file.lastModified() }
                zip.putNextEntry(entry)
                file.inputStream().use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        zip.write(buf, 0, n)
                        done += n
                        val shown = (done * 100 / total).toInt()
                        if (shown != lastShown) { lastShown = shown; onProgress(shown / 100f) }
                    }
                }
                zip.closeEntry()
            }
        }
        onProgress(1f)
        return Counts(
            meetings = files.mapNotNull { MEETING_FILE.matchEntire(it.first)?.groupValues?.get(1) }.distinct().size,
            templates = templates.custom.value.size,
            conversations = files.count { CONVERSATION.matches(it.first) },
        )
    }

    /**
     * Adds what the backup at [input] has and the phone doesn't. Each meeting is unpacked aside, then moved into place
     * whole, so a backup cut short never leaves half a meeting. Entries with any other name are skipped: nothing in a
     * backup can write outside these folders. [totalBytes]: the file's size when known, for [onProgress].
     */
    fun restore(input: InputStream, totalBytes: Long? = null, onProgress: (Float) -> Unit = {}): Counts {
        val staging = File(meetingsDir, ".restoring").apply { deleteRecursively(); mkdirs() }
        val here = (meetingsDir.listFiles() ?: emptyArray()).map { it.name }.toSet()
        var templatesAdded = 0
        var conversations = 0
        val counted = CountingStream(input)
        try {
            ZipInputStream(counted.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    totalBytes?.takeIf { it > 0 }?.let { onProgress((counted.count.toFloat() / it).coerceAtMost(0.99f)) }
                    if (entry.isDirectory) continue
                    val name = entry.name
                    val meeting = MEETING_FILE.matchEntire(name)
                    when {
                        meeting != null -> {
                            val id = meeting.groupValues[1]
                            if (id in here) continue
                            copy(zip, File(staging, name.removePrefix("meetings/")))
                        }
                        name == TEMPLATES -> {
                            val tmp = File(staging, TEMPLATES)
                            copy(zip, tmp)
                            val have = templates.custom.value.map { it.id }.toSet()
                            for (t in TemplateStore(tmp).custom.value) if (t.id !in have) { templates.save(t); templatesAdded++ }
                            tmp.delete()
                        }
                        CONVERSATION.matches(name) -> {
                            val file = File(askDir, name.removePrefix("ask/"))
                            if (file.exists()) continue
                            askDir.mkdirs()
                            val tmp = File(askDir, ".${file.name}.tmp")
                            copy(zip, tmp)
                            if (tmp.renameTo(file)) conversations++ else tmp.delete()
                        }
                        else -> Unit
                    }
                }
            }
            // whole meetings only: a folder with its meeting.json
            var meetings = 0
            for (dir in staging.listFiles() ?: emptyArray()) {
                if (!dir.isDirectory || !ID.matches(dir.name) || !File(dir, "meeting.json").exists()) continue
                val target = File(meetingsDir, dir.name)
                if (!target.exists() && dir.renameTo(target)) meetings++
            }
            onProgress(1f)
            return Counts(meetings, templatesAdded, conversations)
        } finally {
            staging.deleteRecursively()
        }
    }

    /** the files a backup holds: (name in the ZIP, file), meetings first */
    private fun files(withAudio: Boolean): List<Pair<String, File>> = buildList {
        for (dir in (meetingsDir.listFiles() ?: emptyArray()).sortedBy { it.name }) {
            if (!dir.isDirectory || !ID.matches(dir.name)) continue
            dir.walkTopDown().filter { it.isFile && !it.name.startsWith(".") }.forEach { f ->
                val rel = f.relativeTo(meetingsDir).invariantSeparatorsPath
                if (!withAudio && f.name == AUDIO) return@forEach
                if (MEETING_FILE.matches("meetings/$rel")) add("meetings/$rel" to f)
            }
        }
        templatesFile()?.let { add(TEMPLATES to it) }
        for (f in (askDir.listFiles() ?: emptyArray()).sortedBy { it.name }) {
            if (CONVERSATION.matches("ask/${f.name}")) add("ask/${f.name}" to f)
        }
    }

    private fun templatesFile(): File? = templates.file.takeIf { it.exists() && templates.custom.value.isNotEmpty() }

    private fun copy(input: InputStream, to: File) {
        to.parentFile.mkdirs()
        to.outputStream().use { input.copyTo(it) }
    }

    private class CountingStream(input: InputStream) : FilterInputStream(input) {
        var count = 0L
        override fun read(): Int = super.read().also { if (it >= 0) count++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count += it }
    }

    companion object {
        const val README_NAME = "skyr-backup.txt"
        const val TEMPLATES = "templates.json"
        private const val AUDIO = "audio.wav"
        private val ID = Regex("[0-9a-f-]{36}")
        /** a meeting's own files: its folder, then a plain name, or a document under documents/ */
        val MEETING_FILE = Regex("meetings/([0-9a-f-]{36})/(?:[A-Za-z0-9_-][A-Za-z0-9._-]{0,63}|documents/[a-z0-9][a-z0-9-]{0,47}\\.md)")
        val CONVERSATION = Regex("ask/[0-9a-f-]{36}\\.json")
        const val README = "Skyr backup: your meetings (meetings/), your own templates (templates.json) and your chats with Ask (ask/), as plain files: JSON, Markdown and WAV. Restore it from Skyr's settings."

        /** "Skyr-sauvegarde-2026-12-05.zip" */
        fun fileName(prefix: String, date: java.time.LocalDate): String = "$prefix-$date.zip"
    }
}
