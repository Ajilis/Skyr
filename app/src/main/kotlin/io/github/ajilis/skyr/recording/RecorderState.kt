package io.github.ajilis.skyr.recording

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

sealed interface RecorderStatus {
    data object Idle : RecorderStatus

    data class Recording(
        val meetingId: String,
        val startedAt: Long,
        /** loudness of the last 100 ms, 0..1, for the level bar */
        val level: Float = 0f,
        /** Android is handing Skyr silence: a call or a privileged app holds the microphone */
        val silenced: Boolean = false,
        /** the room has been quiet for minutes: the meeting may be over, so the app asks */
        val longSilence: Boolean = false,
        val durationMs: Long = 0,
    ) : RecorderStatus

    data class Failed(val meetingId: String, val reason: String) : RecorderStatus
}

/** What the recording service is doing, for the screens. Only RecordingService writes it. */
class RecorderState {
    private val _status = MutableStateFlow<RecorderStatus>(RecorderStatus.Idle)
    val status: StateFlow<RecorderStatus> = _status.asStateFlow()

    internal fun set(status: RecorderStatus) { _status.value = status }

    internal fun updateRecording(change: (RecorderStatus.Recording) -> RecorderStatus.Recording) =
        _status.update { if (it is RecorderStatus.Recording) change(it) else it }
}
