package com.box.bridge.service

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Android Quick Settings Tile to toggle Box Bridge "Live Talk Mode" ON/OFF
 * from anywhere on the phone (WhatsApp, YouTube, Home, Gemini) with one tap.
 */
class LiveTalkTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        LiveTalkMode.toggle(this)
        syncTile()
    }

    private fun syncTile() {
        val tile = qsTile ?: return
        val active = LiveTalkMode.isEnabled()
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Live Talk"
        tile.subtitle = if (active) "Listening" else "Off"
        tile.updateTile()
    }
}
