package com.atalhosgodot

import android.app.ActivityManager
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class AtalhosTile : TileService() {

    override fun onStartListening() {
        definir(rodando())
    }

    override fun onClick() {
        if (rodando()) {
            stopService(Intent(this, OverlayService::class.java))
            definir(false)
        } else if (!Settings.canDrawOverlays(this)) {
            val i = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            @Suppress("DEPRECATION")
            startActivityAndCollapse(i)
        } else {
            startForegroundService(Intent(this, OverlayService::class.java))
            definir(true)
        }
    }

    @Suppress("DEPRECATION")
    private fun rodando(): Boolean {
        val am = getSystemService(ActivityManager::class.java)
        return am.getRunningServices(Int.MAX_VALUE)
            .any { it.service.className == OverlayService::class.java.name }
    }

    private fun definir(ligado: Boolean) {
        qsTile?.let {
            it.state = if (ligado) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            it.updateTile()
        }
    }
}
