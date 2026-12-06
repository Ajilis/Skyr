package io.github.ajilis.skyr.processing

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.ajilis.skyr.BackupStatus
import io.github.ajilis.skyr.Busy
import io.github.ajilis.skyr.ImportStatus
import io.github.ajilis.skyr.MainActivity
import io.github.ajilis.skyr.R
import io.github.ajilis.skyr.graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Keeps Skyr alive while it transcribes a meeting, imports a file, downloads a model or answers a question (AppGraph.busy). Without it,
 * Android freezes the app and cuts its network a few seconds after the screen locks, and the work fails. The work
 * itself runs in the app's scope; this service shows that it is running, holds the processor awake with the screen
 * off, and stops a moment after the last piece of work ends.
 *
 * Android only lets an app start such a service while the person is using it, so it is started when the work starts
 * (a tap, a share), and work that follows (the transcription after an import) joins the running service.
 * Android 15 allows it 6 hours a day per type ([onTimeout]); an hour of audio takes far less.
 */
class ProcessingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching: Job? = null
    private var stopping: Job? = null
    private var lastStartId = 0
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        createChannel()
        // within five seconds of startForegroundService, before anything else
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(graph.busyNow()), serviceTypes())
        } catch (e: Exception) {
            // Android 15's daily allowance used up, or the start refused: the work goes on while the app is in use
            Log.w(TAG, "could not stay in the foreground", e)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        running = true
        hold()
        if (watching == null) {
            watching = scope.launch {
                graph.busy.conflate().collect { busy ->
                    if (busy.any) {
                        stopping?.cancel()
                        stopping = null
                        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(busy))
                    } else if (stopping == null) {
                        // a moment's grace: the next piece of work often follows at once (an import, then its transcript)
                        stopping = scope.launch { delay(GRACE_MS); finishIfIdle() }
                    }
                    // Android drops notification updates beyond a few a second
                    delay(UPDATE_MS)
                }
            }
        }
        // nothing to resume if Android kills the app: MeetingProcessor.recoverInterrupted runs it again at the next start
        return START_NOT_STICKY
    }

    /** Android 15+: the 6-hour allowance is used up; a few seconds are left to stop */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "foreground time allowance used up")
        stop()
    }

    private fun finishIfIdle() {
        stopping = null
        running = false
        // work that started meanwhile saw the service running and didn't start it again: stay for it
        if (graph.busyNow().any) {
            running = true
            return
        }
        stop()
    }

    private fun stop() {
        running = false
        release()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf(lastStartId)
    }

    /** the processor keeps running with the screen off; released when the work ends, at the latest after [WAKE_MAX_MS] */
    private fun hold() {
        if (wakeLock?.isHeld == true) return
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Skyr:work")
            .apply {
                setReferenceCounted(false)
                acquire(WAKE_MAX_MS)
            }
    }

    private fun release() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    /** downloading is dataSync; decoding and transcribing audio is mediaProcessing (Android 15+, dataSync before) */
    private fun serviceTypes() =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        }

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.processing_channel), NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun notification(busy: Busy): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_recording)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        val importing = busy.importing
        val download = busy.running.firstOrNull()
        when {
            busy.work.isNotEmpty() -> {
                // the meeting furthest behind; 1 means its transcript is done and its notes are being written
                val progress = busy.work.values.min()
                // how far its documents are, when they are being written
                val writing = busy.work.entries.minByOrNull { it.value }?.key?.let { busy.writing[it] }?.takeIf { progress >= 1f }
                builder.setContentTitle(getString(R.string.processing_title))
                    .setContentText(
                        when {
                            busy.work.size > 1 -> getString(R.string.processing_many, busy.work.size)
                            writing != null -> getString(R.string.writing_percent, (writing * 100).roundToInt())
                            progress >= 1f -> getString(R.string.state_writing_notes)
                            else -> getString(R.string.processing_percent, (progress * 100).roundToInt())
                        },
                    )
                    .setProgress(100, ((writing ?: progress) * 100).roundToInt(), progress >= 1f && writing == null)
            }
            busy.backup is BackupStatus.Running && busy.work.isEmpty() -> {
                val b = busy.backup as BackupStatus.Running
                builder.setContentTitle(getString(if (b.restoring) R.string.work_restore_title else R.string.work_backup_title))
                    .setProgress(100, (b.progress * 100).roundToInt(), false)
            }
            busy.asking > 0 && importing !is ImportStatus.Running && download == null ->
                builder.setContentTitle(getString(R.string.work_ask_title)).setProgress(0, 0, true)
            importing is ImportStatus.Running -> builder.setContentTitle(getString(R.string.work_import_title))
                .setContentText(getString(R.string.importing, (importing.progress * 100).roundToInt()))
                .setProgress(100, (importing.progress * 100).roundToInt(), false)
            download != null -> {
                val total = download.total
                builder.setContentTitle(getString(R.string.work_download_title))
                if (total != null && total > 0) {
                    builder.setContentText(getString(R.string.downloading, (download.done / MB).toInt(), (total / MB).toInt()))
                        .setProgress(100, (download.done * 100 / total).toInt(), false)
                } else {
                    builder.setProgress(0, 0, true)
                }
                if (download.retrying) builder.setContentText(getString(R.string.download_retrying))
            }
            else -> builder.setContentTitle(getString(R.string.processing_title))
        }
        return builder.build()
    }

    override fun onDestroy() {
        running = false
        release()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "SkyrWork"
        private const val CHANNEL_ID = "processing"
        private const val NOTIFICATION_ID = 2
        private const val WAKE_MAX_MS = 6 * 60 * 60 * 1000L
        private const val GRACE_MS = 3_000L
        private const val UPDATE_MS = 1_000L
        private const val MB = 1_000_000L

        /** true from the moment the service is in the foreground until it decides to stop */
        @Volatile private var running = false

        /**
         * Starts the service unless it is running. Call it after the work is registered in AppGraph.busy, so a
         * service about to stop sees the work and stays. Android refuses the start when the app is in the background
         * and the service isn't running; the work then goes on for as long as Android keeps the app.
         */
        fun keepAlive(context: Context) {
            if (running) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, ProcessingService::class.java))
            } catch (e: IllegalStateException) {
                // ForegroundServiceStartNotAllowedException among others
                Log.w(TAG, "not allowed to start in the background", e)
            }
        }
    }
}
