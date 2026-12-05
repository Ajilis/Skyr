package io.github.ajilis.skyr.voices

import android.util.Log
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import io.github.ajilis.skyr.core.catalog.ModelDownloader
import io.github.ajilis.skyr.core.catalog.ModelEntry
import io.github.ajilis.skyr.core.voices.Embed
import io.github.ajilis.skyr.core.voices.RATE
import io.github.ajilis.skyr.core.voices.VoiceEmbedder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * NVIDIA TitaNet through sherpa-onnx (onnxruntime): what a stretch of speech sounds like, as a vector. Loaded for one
 * recording, let go after it: a tenth of a GB the notes model needs next.
 */
class LocalVoices(
    private val models: ModelDownloader,
    private val entry: ModelEntry,
    private val threads: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 4),
) : VoiceEmbedder {
    override fun ready(): Boolean = available && models.isReady(entry)

    override fun modelName(): String = entry.name

    override suspend fun <T> open(block: suspend (Embed) -> T): T = withContext(Dispatchers.Default) {
        val started = System.nanoTime()
        val extractor = SpeakerEmbeddingExtractor(
            config = SpeakerEmbeddingExtractorConfig(model = models.fileFor(entry).absolutePath, numThreads = threads),
        )
        Log.i(TAG, "loaded ${entry.id} (${extractor.dim()} dims) in ${(System.nanoTime() - started) / 1_000_000} ms")
        try {
            block(Embed { samples ->
                val stream = extractor.createStream()
                try {
                    stream.acceptWaveform(samples, RATE)
                    stream.inputFinished()
                    // too little audio for the model to hear a voice in
                    if (extractor.isReady(stream)) extractor.compute(stream) else null
                } finally {
                    stream.release()
                }
            })
        } finally {
            extractor.release()
        }
    }

    companion object {
        private const val TAG = "SkyrVoices"

        /** sherpa-onnx's library, for 64-bit ARM only: elsewhere voices aren't told apart */
        val available: Boolean by lazy {
            try {
                System.loadLibrary("onnxruntime")
                System.loadLibrary("sherpa-onnx-jni")
                true
            } catch (e: UnsatisfiedLinkError) {
                Log.w(TAG, "no voice library for this processor", e)
                false
            }
        }
    }
}
