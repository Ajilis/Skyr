package io.github.ajilis.skyr.tile

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.github.ajilis.skyr.MainActivity
import io.github.ajilis.skyr.R
import io.github.ajilis.skyr.graph
import io.github.ajilis.skyr.recording.RecorderStatus
import io.github.ajilis.skyr.recording.RecordingService

/**
 * The Quick Settings tile: one tap opens a new note and starts recording; while a recording runs, a tap stops it.
 *
 * It opens the app rather than starting the microphone itself: Android only lets a visible app start recording, and
 * the person then sees what is happening, with the reminder to tell the others in the room.
 */
class RecordTileService : TileService() {

    override fun onStartListening() {
        val tile = qsTile ?: return
        val recording = applicationContext.graph.recorder.status.value is RecorderStatus.Recording
        tile.state = if (recording) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(if (recording) R.string.tile_stop else R.string.tile_record)
        tile.updateTile()
    }

    override fun onClick() {
        if (applicationContext.graph.recorder.status.value is RecorderStatus.Recording) {
            RecordingService.stop(this)
            return
        }
        val intent = Intent(this, MainActivity::class.java)
            .setAction(MainActivity.ACTION_NEW_RECORDING)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
