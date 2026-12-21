package com.lsfg.android.session

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.lsfg.android.ui.MainActivity

/**
 * Quick settings tile. During a session a tap ends it. Otherwise it opens the app, because
 * starting needs the game and, with MediaProjection, Android's permission to record.
 */
class SessionTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        update()
    }

    override fun onClick() {
        super.onClick()
        if (LsfgForegroundService.isRunning) {
            startService(Intent(this, LsfgForegroundService::class.java).setAction(LsfgForegroundService.ACTION_STOP))
            qsTile?.apply { state = Tile.STATE_INACTIVE; subtitleText("Ending") }?.updateTile()
            return
        }
        val open = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(open)
        }
    }

    private fun update() {
        val tile = qsTile ?: return
        val running = LsfgForegroundService.isRunning
        tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitleText(if (running) "Running · tap to end" else "Tap to open")
        tile.updateTile()
    }

    private fun Tile.subtitleText(text: String): Tile {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) subtitle = text
        return this
    }

    companion object {
        /** Asks the system to redraw the tile after a session starts or ends. */
        fun refresh(ctx: Context) {
            runCatching { requestListeningState(ctx, ComponentName(ctx, SessionTileService::class.java)) }
        }
    }
}
