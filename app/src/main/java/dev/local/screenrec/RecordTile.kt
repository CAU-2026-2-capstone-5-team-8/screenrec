package dev.local.screenrec

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick settings tile: start or stop recording without leaving the app on screen. */
class RecordTile : TileService() {

    override fun onStartListening() {
        update()
    }

    override fun onClick() {
        if (RecorderService.running) {
            RecorderService.stop(this)
            return
        }
        val start = Intent(this, StartActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, start, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION") startActivityAndCollapse(start)
        }
    }

    private fun update() {
        val tile = qsTile ?: return
        val on = RecorderService.running
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (on) "녹화 멈추기" else getString(R.string.app_name)
        tile.updateTile()
    }

    companion object {
        fun refresh(ctx: Context) {
            runCatching { requestListeningState(ctx, ComponentName(ctx, RecordTile::class.java)) }
        }
    }
}
