package io.github.ajilis.skyr.core.audio

/**
 * Notices when the room has been quiet for a while, so the app can ask whether the meeting is over. It never stops a
 * recording itself: Yogurt only stops on its own when a call ends, and Skyr has no call to watch.
 *
 * HYPOTHESIS, to tune during the M1 tests on real phones: [thresholdRms] (0.01 of full scale, about -40 dBFS) sits
 * between a quiet room and someone speaking a few metres away.
 */
class SilenceDetector(
    private val thresholdRms: Float = 0.01f,
    val afterMs: Long = AFTER_MS,
) {
    private var quietMs = 0L

    /** quiet for [afterMs] or more */
    var silent = false
        private set

    /** One frame of audio: its loudness (see [rms]) and length. Returns true when [silent] changed. */
    fun feed(rms: Float, frameMs: Long): Boolean {
        val was = silent
        quietMs = if (rms < thresholdRms) quietMs + frameMs else 0
        silent = quietMs >= afterMs
        return silent != was
    }

    /** "Keep recording": count the quiet from now on. */
    fun reset() {
        quietMs = 0
        silent = false
    }

    companion object {
        const val AFTER_MS = 5 * 60_000L
    }
}
