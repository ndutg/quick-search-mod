package com.tk.quicksearch.mod

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** mod: Quick Settings tile for live wallpaper capture (Patch 13j). */
class ModLiveCaptureTile : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        refresh()
    }

    override fun onClick() {
        super.onClick()
        ModLiveWallpaperCapture.setEnabled(this, !ModLiveWallpaperCapture.isEnabled(this))
        refresh()
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val on = ModLiveWallpaperCapture.isEnabled(this)
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (on) "On" else "Off"
        }
        tile.updateTile()
    }
}
