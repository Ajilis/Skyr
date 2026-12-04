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
import io.github.ajilis.skyr.MainActivity
import io.github.ajilis.skyr.R
import io.github.ajilis.skyr.graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Keeps Skyr alive while meetings are transcribed (AppGraph.process): without it, Android may stop the app a minute
 * after the person leaves it, in the middle of an hour of audio. The work itself runs in the app's scope; this
 * service only shows that it is running, holds the processor awake while the screen is off, and stops when the work
 * is done.
 *
 * Android 15 allows such a service 6 hours a day ([onTimeout]); an hour of audio takes far less.
 */
class ProcessingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching: Job? = null
    private var lastStartId = 0
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        createChannel()
        // within five seconds of startForegroundService, before anything else
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(graph.work.value), serviceType())
        } catch (e: Exception) {
            // Android 15's daily allowance used up, or the type refused: the work goes on while the app is in use
            Log.w(TAG, "could not stay in the foreground", e)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        hold()
        if (watching == null) {
            watching = scope.launch {
                graph.work
                    .map { work -> work.size to (work.values.minOrNull()?.times(100)?.roundToInt() ?: 0) }
                    .distinctUntilChanged()
                    .collect { (count, _) ->
                        if (count == 0) finish()
                        else getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(graph.work.value))
                    }
            }
        }
        // nothing to resume if Android kills the app: MeetingProcessor.recoverInterrupted runs it again at the next start
        return START_NOT_STICKY
    }

    /** Android 15+: the 6-hour allowance is used up; a few seconds are left to stop */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "foreground time allowance used up")
        finish()
    }

    private fun finish() {
        release()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf(lastStartId)
    }

    /** the processor keeps running with the screen off; released when the work ends, at the latest after [WAKE_MAX_MS] */
    private fun hold() {
        if (wakeLock?.isHeld == true) return
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Skyr:processing")
            .apply {
                setReferenceCounted(false)
                acquire(WAKE_MAX_MS)
            }
    }

    private fun release() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    private fun serviceType() =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
        else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.processing_channel), NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun notification(work: Map<String, Float>): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        // the meeting furthest behind; 1 means its transcription is done and its notes are being written
        val progress = work.values.minOrNull() ?: 0f
        val text = when {
            work.size > 1 -> getString(R.string.processing_many, work.size)
            progress >= 1f -> getString(R.string.state_writing_notes)
            else -> getString(R.string.processing_percent, (progress * 100).roundToInt())
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_recording)
            .setContentTitle(getString(R.string.processing_title))
            .setContentText(text)
            .setProgress(100, (progress * 100).roundToInt(), progress >= 1f)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    override fun onDestroy() {
        release()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "SkyrProcessing"
        private const val CHANNEL_ID = "processing"
        private const val NOTIFICATION_ID = 2
        private const val WAKE_MAX_MS = 6 * 60 * 60 * 1000L

        /**
         * Starts the service if it isn't running. Android refuses it when the app was started in the background
         * without the person (rare: Skyr starts work from its screens, its notification and its tile); the work then
         * runs anyway, for as long as Android keeps the app.
         */
        fun keepAlive(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, ProcessingService::class.java))
            } catch (e: IllegalStateException) {
                // ForegroundServiceStartNotAllowedException among others
                Log.w(TAG, "not allowed to start in the background", e)
            }
        }
    }
}
