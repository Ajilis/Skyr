package io.github.ajilis.skyr.core.catalog

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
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

    /**
     * Downloads [model] unless it is already there. [onProgress] gets bytes so far and the total when known.
     *
     * A network cut ends in an [IOException], with what came so far kept in the `.part` file: calling again resumes
     * there. Anything else (a file that isn't the one in the catalog, a page that doesn't exist) is an
     * [IllegalStateException], and calling again won't help.
     */
    suspend fun download(model: ModelEntry, onProgress: (Long, Long?) -> Unit = { _, _ -> }): File = withContext(Dispatchers.IO) {
        val target = fileFor(model)
        if (isReady(model)) return@withContext target
        dir.mkdirs()
        val part = File(dir, model.fileName + ".part")
        if (model.bytes != null && part.length() > model.bytes) part.delete()
        // whole already: cut off between the last byte and the check
        if (model.bytes == null || part.length() < model.bytes) fetch(model, part, onProgress)
        val size = part.length()
        // the connection ended early without an error: what came is kept, the next try resumes after it
        if (model.bytes != null && size < model.bytes) throw IOException("download of ${model.id} stopped at $size of ${model.bytes} bytes")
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

    private suspend fun fetch(model: ModelEntry, part: File, onProgress: (Long, Long?) -> Unit) {
        val connection = URI(model.url).toURL().openConnection()
        val already = if (part.exists()) part.length() else 0L
        if (connection is HttpURLConnection) {
            if (already > 0) connection.setRequestProperty("Range", "bytes=$already-")
            // a fresh connection for each try: one the network dropped while the phone slept is never reused
            connection.setRequestProperty("Connection", "close")
        }
        connection.connectTimeout = 30_000
        connection.readTimeout = 60_000
        connection.connect()
        val code = (connection as? HttpURLConnection)?.responseCode ?: 200
        when {
            code == 416 -> {
                // the server no longer agrees with what is in the .part file: start over
                part.delete()
                throw IOException("download of ${model.id} must start over (HTTP 416)")
            }
            code == 408 || code == 429 || code >= 500 -> throw IOException("download failed: HTTP $code for ${model.id}")
            code !in 200..299 -> error("download failed: HTTP $code for ${model.id}")
        }
        val resumed = code == HttpURLConnection.HTTP_PARTIAL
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
