package io.github.ajilis.skyr.importing

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import io.github.ajilis.skyr.core.audio.RecordedAt
import io.github.ajilis.skyr.core.audio.Resampler
import io.github.ajilis.skyr.core.audio.WavWriter
import io.github.ajilis.skyr.core.audio.toMono
import io.github.ajilis.skyr.core.model.Meeting
import io.github.ajilis.skyr.core.model.MeetingState
import io.github.ajilis.skyr.core.model.Source
import io.github.ajilis.skyr.core.store.MeetingStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Turns an audio file the person picked or shared (MP3, M4A, WAV, or anything else Android can decode) into a meeting:
 * decoded with the phone's own codecs, mixed to mono, resampled to 16 kHz and saved as the meeting's `audio.wav`, the
 * same file a recording makes. Nothing leaves the phone. Yogurt's "Upload a file" does the same on a computer.
 */
class AudioImporter(private val context: Context, private val store: MeetingStore) {

    /** the new meeting, stopped and ready to transcribe; [onProgress] gets 0..1 */
    suspend fun import(uri: Uri, onProgress: (Float) -> Unit = {}): Meeting = withContext(Dispatchers.IO) {
        val importedAt = System.currentTimeMillis()
        val name = displayName(uri)
        val title = name?.substringBeforeLast('.').orEmpty()
        val meeting = store.create(title = title, source = Source.AUDIO_FILE)
        try {
            val audio = store.audioFile(meeting.id)
            decodeWithRetries(uri, audio, onProgress)
            val durationMs = WavWriter.durationMs(audio)
            if (durationMs <= 0) throw NotAudioException("the file holds no audio")
            // when it began, from the file itself, its name or its date in the file picker; else it ends now, as if just recorded
            val recorded = startedAt(uri, name, durationMs, importedAt)
            val start = recorded ?: (System.currentTimeMillis() - durationMs)
            store.update(meeting.id) {
                it.copy(state = MeetingState.STOPPED, startedAt = start, endedAt = start + durationMs, timesGuessed = recorded == null)
            }
        } catch (e: Throwable) {
            store.deleteForever(meeting.id)
            throw e
        }
    }

    /** A file to add to a meeting, read without decoding it: its name, when it began (if known), how long it lasts. */
    data class Peek(val name: String?, val startedAt: Long?, val durationMs: Long?)

    fun peek(uri: Uri): Peek {
        val name = displayName(uri)
        val (date, duration) = runCatching {
            MediaMetadataRetriever().use { r ->
                r.setDataSource(context, uri)
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE) to
                    r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }
            }
        }.getOrDefault(null to null)
        val start = duration?.let { RecordedAt.start(date, name, lastModified(uri), it, now = System.currentTimeMillis()) }
        return Peek(name, start, duration)
    }

    /** decodes [uri] into [target] (16 kHz mono WAV) as an import does, to add it to a meeting; [onProgress] 0..1 */
    suspend fun decodeTo(uri: Uri, target: File, onProgress: (Float) -> Unit = {}) = withContext(Dispatchers.IO) {
        decodeWithRetries(uri, target, onProgress)
        if (WavWriter.durationMs(target) <= 0) throw NotAudioException("the file holds no audio")
    }

    /**
     * Android may take a decoder back from an app it no longer shows (MediaCodec's "reclaimed" error), or stop it while
     * the app was frozen: the file is then decoded again from the start, a few times, before giving up.
     */
    private suspend fun decodeWithRetries(uri: Uri, target: File, onProgress: (Float) -> Unit) {
        var attempt = 1
        while (true) {
            try {
                return decode(uri, target, onProgress)
            } catch (e: CancellationException) {
                // an IllegalStateException too, but a stop asked for, not a decoder taken back
                throw e
            } catch (e: IllegalStateException) {
                // MediaCodec.CodecException is one; a file that isn't audio is a NotAudioException, not retried
                if (attempt == DECODE_TRIES) throw e
                Log.w(TAG, "decoder stopped (try $attempt), decoding again", e)
                attempt++
                onProgress(0f)
            }
        }
    }

    /** when the meeting in the file began: from its own date, its name, or when it was last written ([RecordedAt.start]) */
    private fun startedAt(uri: Uri, name: String?, durationMs: Long, importedAt: Long): Long? {
        val metadata = runCatching {
            MediaMetadataRetriever().use { r ->
                r.setDataSource(context, uri)
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)
            }
        }.getOrNull()
        return RecordedAt.start(metadata, name, lastModified(uri), durationMs, now = importedAt)
    }

    /**
     * When the file was last written, the date the file picker shows beside it: a document's last modification, or
     * a media file's; null when the app that shared it doesn't say (a FileProvider gives only the name and size).
     */
    private fun lastModified(uri: Uri): Long? = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            fun column(name: String): Long? = c.getColumnIndex(name).takeIf { it >= 0 && !c.isNull(it) }?.let { c.getLong(it) }?.takeIf { it > 0 }
            column(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                ?: column(MediaStore.MediaColumns.DATE_MODIFIED)?.let { it * 1000 } // in seconds
        }
    }.getOrNull()

    private fun displayName(uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    private suspend fun decode(uri: Uri, target: File, onProgress: (Float) -> Unit) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw NotAudioException("no audio track in this file")
            extractor.selectTrack(track)
            val input = extractor.getTrackFormat(track)
            val durationUs = if (input.containsKey(MediaFormat.KEY_DURATION)) input.getLong(MediaFormat.KEY_DURATION) else 0L
            val decoder = MediaCodec.createDecoderByType(input.getString(MediaFormat.KEY_MIME)!!)
            codec = decoder
            decoder.configure(input, null, null, 0)
            decoder.start()

            var channels = input.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var rate = input.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var float = false
            var resampler: Resampler? = null
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            WavWriter(target).use { wav ->
                while (!outputDone) {
                    currentCoroutineContext().ensureActive()
                    if (!inputDone) {
                        val index = decoder.dequeueInputBuffer(TIMEOUT_US)
                        if (index >= 0) {
                            val buffer = decoder.getInputBuffer(index)!!
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                decoder.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                                if (durationUs > 0) onProgress((extractor.sampleTime.toFloat() / durationUs).coerceIn(0f, 1f))
                                extractor.advance()
                            }
                        }
                    }
                    val index = decoder.dequeueOutputBuffer(info, TIMEOUT_US)
                    when {
                        index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val format = decoder.outputFormat
                            channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            val newRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            float = format.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                                format.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                            if (newRate != rate) {
                                // what the old rate still holds, then a new resampler for the new one
                                resampler?.let { wav.write(it.flush()) }
                                resampler = null
                            }
                            rate = newRate
                        }
                        index >= 0 -> {
                            if (info.size > 0) {
                                val samples = pcm(decoder.getOutputBuffer(index)!!, info, float)
                                val mono = toMono(samples, samples.size, channels)
                                val r = resampler ?: Resampler(rate).also { resampler = it }
                                wav.write(r.process(mono))
                            }
                            decoder.releaseOutputBuffer(index, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                        else -> Unit // nothing ready yet
                    }
                }
                resampler?.let { wav.write(it.flush()) }
            }
            onProgress(1f)
        } finally {
            runCatching { codec?.stop() }
            codec?.release()
            extractor.release()
        }
    }

    /** the decoder's output as 16-bit samples, whether it wrote 16-bit integers or floats */
    private fun pcm(buffer: ByteBuffer, info: MediaCodec.BufferInfo, float: Boolean): ShortArray {
        buffer.position(info.offset)
        buffer.limit(info.offset + info.size)
        val bytes = buffer.slice().order(ByteOrder.nativeOrder())
        return if (float) {
            val f = bytes.asFloatBuffer()
            ShortArray(f.remaining()) { (f.get(it).coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort() }
        } else {
            val s = bytes.asShortBuffer()
            ShortArray(s.remaining()).also { s.get(it) }
        }
    }

    private companion object {
        const val TIMEOUT_US = 10_000L
        const val DECODE_TRIES = 3
        const val TAG = "SkyrImport"
    }
}

/** the file can't be turned into audio: trying again won't help */
class NotAudioException(message: String) : Exception(message)
