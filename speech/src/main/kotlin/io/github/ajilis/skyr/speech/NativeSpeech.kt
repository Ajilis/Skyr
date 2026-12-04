package io.github.ajilis.skyr.speech

/**
 * A piece of text with its time, as the native code returns it: a Whisper line or a Parakeet subword. The text is
 * UTF-8 bytes because a model can stop in the middle of a character; [String] decoding replaces such a stray byte.
 * Built from C++ (speech.cpp, constructor "(JJ[B)V"): keep the name, package and constructor as they are.
 */
class NativeTimed(@JvmField val startMs: Long, @JvmField val endMs: Long, @JvmField val text: ByteArray) {
    fun string() = String(text, Charsets.UTF_8)
}

/**
 * The functions of libskyr_speech.so (src/main/cpp/speech.cpp): whisper.cpp's Whisper and Parakeet engines.
 * The JNI names are derived from this object's package, name and functions: rename one side, rename the other.
 */
object NativeSpeech {
    /** false where the library isn't built (an x86 emulator: only arm64-v8a is packaged) */
    val available: Boolean = try {
        System.loadLibrary("skyr_speech")
        setUpLogging()
        true
    } catch (e: UnsatisfiedLinkError) {
        false
    }

    external fun setUpLogging()
    external fun systemInfo(): String

    /** a flag the engines read while they run: raise it to stop them */
    external fun newAbort(): Long
    external fun raiseAbort(abort: Long)
    external fun freeAbort(abort: Long)

    /** 0 when the model can't be loaded */
    external fun whisperInit(modelPath: String): Long
    external fun whisperFree(context: Long)
    /** null when the model failed or was stopped; [language] an ISO code, or null to detect it */
    external fun whisperTranscribe(context: Long, abort: Long, samples: FloatArray, language: String?, threads: Int): Array<NativeTimed>?

    external fun parakeetInit(modelPath: String): Long
    external fun parakeetFree(context: Long)
    /** Parakeet's subwords with their times; null when the model failed or was stopped */
    external fun parakeetTranscribe(context: Long, abort: Long, samples: FloatArray, threads: Int): Array<NativeTimed>?
}
