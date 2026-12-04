package io.github.ajilis.skyr.core.catalog

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

/**
 * The only place Skyr goes online: downloading a model from the catalog. Same rules as Yogurt's downloader:
 *
 *  - the file is written as `<name>.part`, resumed with an HTTP Range request after a cut;
 *  - once whole, its SHA-256 is checked against the catalog, then it is renamed and a `<name>.ok` marker holding the
 *    hash is written next to it;
 *  - a model without a matching marker is never loaded ([isReady]).
 *
 * Whether to download now (Wi-Fi only, enough free space, the person agreed) is decided by the caller.
 */
class ModelDownloader(private val dir: File) {

    fun fileFor(model: ModelEntry) = File(dir, model.fileName)

    fun isReady(model: ModelEntry): Boolean {
        val file = fileFor(model)
        val marker = File(dir, model.fileName + ".ok")
        return file.isFile && marker.isFile && marker.length() <= 128 && marker.readText() == model.sha256
    }

    /** Downloads [model] unless it is already there. [onProgress] gets bytes so far and the total when known. */
    suspend fun download(model: ModelEntry, onProgress: (Long, Long?) -> Unit = { _, _ -> }): File = withContext(Dispatchers.IO) {
        val target = fileFor(model)
        if (isReady(model)) return@withContext target
        dir.mkdirs()
        val part = File(dir, model.fileName + ".part")
        val connection = URI(model.url).toURL().openConnection()
        val already = if (part.exists()) part.length() else 0L
        if (already > 0 && connection is HttpURLConnection) connection.setRequestProperty("Range", "bytes=$already-")
        connection.connectTimeout = 30_000
        connection.readTimeout = 60_000
        connection.connect()
        val resumed = connection is HttpURLConnection && connection.responseCode == HttpURLConnection.HTTP_PARTIAL
        if (connection is HttpURLConnection && connection.responseCode !in 200..299) {
            error("download failed: HTTP ${connection.responseCode} for ${model.id}")
        }
        val start = if (resumed) already else 0L
        val total = model.bytes ?: connection.contentLengthLong.takeIf { it > 0 }?.plus(start)
        var done = start
        connection.getInputStream().use { input ->
            FileOutputStream(part, resumed).use { output ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    output.write(buffer, 0, n)
                    done += n
                    onProgress(done, total)
                }
            }
        }
        val size = part.length()
        if (model.bytes != null && size != model.bytes) {
            part.delete()
            error("download of ${model.id} has $size bytes, expected ${model.bytes}")
        }
        val hash = sha256(part)
        if (!hash.equals(model.sha256, ignoreCase = true)) {
            part.delete()
            error("download of ${model.id} doesn't match its SHA-256")
        }
        if (target.exists()) target.delete()
        check(part.renameTo(target)) { "could not move ${part.name} into place" }
        File(dir, model.fileName + ".ok").writeText(model.sha256)
        target
    }

    /** Removes a model and its marker; the marker goes first, so a half-removed model is never taken for a whole one. */
    fun remove(model: ModelEntry) {
        File(dir, model.fileName + ".ok").delete()
        fileFor(model).delete()
        File(dir, model.fileName + ".part").delete()
    }

    companion object {
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
