package io.github.ajilis.skyr.recording

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.service.quicksettings.TileService
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.ajilis.skyr.MainActivity
import io.github.ajilis.skyr.R
import io.github.ajilis.skyr.core.audio.SilenceDetector
import io.github.ajilis.skyr.core.audio.WavWriter
import io.github.ajilis.skyr.core.audio.rms
import io.github.ajilis.skyr.core.model.MeetingState
import io.github.ajilis.skyr.graph
import io.github.ajilis.skyr.tile.RecordTileService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Records the microphone into the meeting's `audio.wav` while showing the ongoing notification Android requires.
 *
 * It only ever starts from a tap (in the app, or on the Quick Settings tile, which opens the app): Android refuses to
 * start a microphone service from the background anyway, and Skyr, like Yogurt, never records on its own. If Android
 * restarts the service without an intent, it stops at once.
 */
class RecordingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var meetingId: String? = null
    private var silenced = false
    private var longSilence = false
    /** what the notification's chronometer counts from: the audio already recorded counts too, after a resume */
    private var chronoBase = 0L
    /** set from the main thread by "Keep recording", read by the recording loop */
    @Volatile private var keepGoingAsked = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra(EXTRA_MEETING_ID)
        when {
            intent?.action == ACTION_START && id != null -> start(id)
            intent?.action == ACTION_STOP -> stop()
            intent?.action == ACTION_KEEP_GOING -> keepGoing()
            else -> if (job == null) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun start(id: String) {
        if (job != null) {
            // already recording: answer this startForegroundService too, as Android expects, and keep going
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            stopSelf()
            return
        }
        val graph = applicationContext.graph
        meetingId = id
        silenced = false
        longSilence = false
        keepGoingAsked = false
        chronoBase = System.currentTimeMillis() - WavWriter.durationMs(graph.store.audioFile(id))
        createChannel()
        // within five seconds of startForegroundService, before anything slow
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)

        job = scope.launch {
            val failure = try {
                val audio = withContext(Dispatchers.IO) {
                    val meeting = graph.store.update(id) {
                        it.copy(state = MeetingState.RECORDING, startedAt = it.startedAt ?: System.currentTimeMillis(), endedAt = null, error = null)
                    }
                    graph.recorder.set(RecorderStatus.Recording(id, meeting.startedAt!!))
                    graph.store.audioFile(id)
                }
                refreshTile()
                withContext(Dispatchers.IO) { record(audio, append = audio.exists()) }
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e
            }
            if (failure != null) finish(id, failure.message ?: failure.toString())
        }
    }

    private fun stop() {
        val running = job
        scope.launch {
            running?.cancelAndJoin()
            meetingId?.let { finish(it, null) } ?: stopSelf()
        }
    }

    /** "Keep recording" after the long-silence question: the quiet is counted again from now */
    private fun keepGoing() {
        if (job == null) return
        keepGoingAsked = true
        onLongSilence(false)
    }

    /** the recording is over, by a tap or a failure: save, hand it to the processor, leave the foreground */
    private suspend fun finish(id: String, error: String?) {
        job = null
        meetingId = null
        val graph = applicationContext.graph
        withContext(Dispatchers.IO) {
            graph.store.update(id) { it.copy(state = MeetingState.STOPPED, endedAt = System.currentTimeMillis(), error = error) }
            if (WavWriter.durationMs(graph.store.audioFile(id)) > 0) graph.process(id)
        }
        graph.recorder.set(if (error == null) RecorderStatus.Idle else RecorderStatus.Failed(id, error))
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        refreshTile()
        stopSelf()
    }

    @SuppressLint("MissingPermission") // checked in start()
    private suspend fun record(file: File, append: Boolean): Unit = coroutineScope {
        val minBuffer = AudioRecord.getMinBufferSize(WavWriter.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minBuffer > 0) { "this phone can't record 16 kHz mono audio" }
        val record = AudioRecord.Builder()
            // tuned for speech recognition: little of the processing meant for phone calls
            .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(WavWriter.SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build(),
            )
            .setBufferSizeInBytes(maxOf(minBuffer, WavWriter.SAMPLE_RATE)) // at least half a second
            .build()
        check(record.state == AudioRecord.STATE_INITIALIZED) { "the microphone could not be opened" }

        // During a call Android gives other apps silence instead of the microphone: say so rather than record nothing.
        val audioManager = getSystemService(AudioManager::class.java)
        val callback = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
                val mine = configs.firstOrNull { it.clientAudioSessionId == record.audioSessionId } ?: return
                onSilenced(mine.isClientSilenced)
            }
        }
        audioManager.registerAudioRecordingCallback(callback, Handler(Looper.getMainLooper()))
        val quiet = SilenceDetector()
        try {
            WavWriter(file, append = append).use { wav ->
                record.startRecording()
                val buffer = ShortArray(WavWriter.SAMPLE_RATE / 10) // 100 ms
                var sinceFlush = 0
                while (isActive) {
                    val n = record.read(buffer, 0, buffer.size)
                    if (n < 0) error("the microphone stopped (AudioRecord error $n)")
                    if (n == 0) continue
                    wav.write(buffer, n)
                    sinceFlush += n
                    // a valid file up to the last five seconds, whatever happens to the app
                    if (sinceFlush >= WavWriter.SAMPLE_RATE * 5) { wav.flushHeader(); sinceFlush = 0 }

                    val loudness = rms(buffer, n)
                    if (keepGoingAsked) { keepGoingAsked = false; quiet.reset() }
                    if (quiet.feed(loudness, n * 1000L / WavWriter.SAMPLE_RATE)) {
                        val now = quiet.silent
                        scope.launch { onLongSilence(now) }
                    }
                    val duration = wav.durationMs
                    applicationContext.graph.recorder.updateRecording {
                        it.copy(level = (loudness * 4).coerceIn(0f, 1f), durationMs = duration)
                    }
                }
            }
        } finally {
            audioManager.unregisterAudioRecordingCallback(callback)
            runCatching { record.stop() }
            record.release()
        }
    }

    private fun onSilenced(now: Boolean) {
        if (now == silenced) return
        silenced = now
        applicationContext.graph.recorder.updateRecording { it.copy(silenced = now) }
        renotify()
    }

    private fun onLongSilence(now: Boolean) {
        if (now == longSilence || job == null) return
        longSilence = now
        applicationContext.graph.recorder.updateRecording { it.copy(longSilence = now) }
        renotify()
    }

    private fun renotify() = getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())

    private fun refreshTile() = TileService.requestListeningState(this, ComponentName(this, RecordTileService::class.java))

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.recording_channel), NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val text = when {
            silenced -> R.string.recording_silenced
            longSilence -> R.string.long_silence
            else -> R.string.recording_notification_text
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_recording)
            .setContentTitle(getString(R.string.recording_notification_title))
            .setContentText(getString(text))
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(true)
            .setWhen(chronoBase)
            .setUsesChronometer(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .addAction(0, getString(R.string.stop), action(ACTION_STOP, 1))
        if (longSilence) builder.addAction(0, getString(R.string.keep_going), action(ACTION_KEEP_GOING, 2))
        return builder.build()
    }

    private fun action(name: String, requestCode: Int) =
        PendingIntent.getService(this, requestCode, Intent(this, RecordingService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)

    override fun onDestroy() {
        // a recording cut off here is repaired the next time the app starts (MeetingProcessor.recoverInterrupted)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_START = "io.github.ajilis.skyr.action.START_RECORDING"
        private const val ACTION_STOP = "io.github.ajilis.skyr.action.STOP_RECORDING"
        private const val ACTION_KEEP_GOING = "io.github.ajilis.skyr.action.KEEP_RECORDING"
        private const val EXTRA_MEETING_ID = "meetingId"
        private const val CHANNEL_ID = "recording"
        private const val NOTIFICATION_ID = 1

        /** call only from a tap, with RECORD_AUDIO granted */
        fun start(context: Context, meetingId: String) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, RecordingService::class.java).setAction(ACTION_START).putExtra(EXTRA_MEETING_ID, meetingId),
            )
        }

        fun stop(context: Context) {
            context.startService(Intent(context, RecordingService::class.java).setAction(ACTION_STOP))
        }

        fun keepGoing(context: Context) {
            context.startService(Intent(context, RecordingService::class.java).setAction(ACTION_KEEP_GOING))
        }
    }
}
