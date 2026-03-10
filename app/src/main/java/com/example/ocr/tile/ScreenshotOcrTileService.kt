package com.example.ocr.tile

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import com.example.ocr.screenshot.ScreenshotSelectorActivity

class ScreenshotOcrTileService : TileService() {

    private val TAG = "ScreenshotOcrTile"

    override fun onTileAdded() {
        super.onTileAdded()
        updateTileState(Tile.STATE_INACTIVE)
    }

    override fun onStartListening() {
        super.onStartListening()
        updateTileState(Tile.STATE_INACTIVE)
    }

    override fun onClick() {
        super.onClick()
        Log.d(TAG, "Tile clicked")

        try {
            updateTileState(Tile.STATE_ACTIVE)
            val launchIntent = ScreenshotSelectorActivity.newQuickTileIntent(this).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pendingIntent = PendingIntent.getActivity(
                    this,
                    100,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pendingIntent)
            } else {
                startActivity(launchIntent)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error starting screenshot selector", e)
            updateTileState(Tile.STATE_INACTIVE)
        }
    }

    override fun onStopListening() {
        super.onStopListening()
        updateTileState(Tile.STATE_INACTIVE)
    }

    private fun updateTileState(state: Int) {
        qsTile?.apply {
            this.state = state
            label = "屏幕取词"
            contentDescription = "快速启动屏幕取词功能"
            updateTile()
        }
    }
}
