package io.github.ajilis.skyr.sharing

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.text.Normalizer

/**
 * Handing a meeting to another app, always through Android's share sheet (or its PDF viewer): the person picks where
 * it goes, Skyr sends nothing itself. Files are written to the cache's `shared/` folder, the only one other apps can
 * be given (res/xml/shared_files.xml), and cleared out a day later.
 */
object Sharing {
    private const val DAY_MS = 24 * 60 * 60 * 1000L

    /** a fresh file for [title] in the shared folder: "Point projet.pdf" */
    fun file(context: Context, title: String, extension: String): File {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val now = System.currentTimeMillis()
        dir.listFiles()?.filter { now - it.lastModified() > DAY_MS }?.forEach { it.delete() }
        return File(dir, "${fileName(title)}.$extension")
    }

    /** letters of any language, digits, spaces and . _ - only, so the name survives every app it goes to */
    fun fileName(title: String): String {
        val clean = Normalizer.normalize(title, Normalizer.Form.NFC)
            .replace(Regex("[^\\p{L}\\p{N} ._-]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim().trim('.')
            .take(60).trim()
        return clean.ifEmpty { "Skyr" }
    }

    fun sendText(context: Context, subject: String, text: String) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun sendFile(context: Context, file: File, mime: String, subject: String) {
        val uri = uri(context, file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // the chooser and the app picked both need to read it
        send.clipData = ClipData.newRawUri(file.name, uri)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    /** opens the file in the phone's viewer; false when there is none */
    fun view(context: Context, file: File, mime: String): Boolean = try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri(context, file), mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    } catch (e: ActivityNotFoundException) {
        false
    }

    private fun uri(context: Context, file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
}
