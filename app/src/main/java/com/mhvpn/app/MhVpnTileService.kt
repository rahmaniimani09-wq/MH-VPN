package com.mhvpn.app

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * کاشی تنظیمات سریع: اتصال و قطع VPN از نوار بالای گوشی.
 *
 * اگر مجوز VPN قبلاً گرفته شده باشد، اتصال بدون باز کردن برنامه برقرار می‌شود؛ وگرنه
 * پنجرهٔ اجازهٔ اندروید باز می‌شود.
 */
class MhVpnTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        try {
            if (isActive()) {
                startService(
                    Intent(this, MhVpnService::class.java).apply {
                        action = MhVpnService.ACTION_DISCONNECT
                    }
                )
            } else {
                val prepareIntent = VpnService.prepare(this)
                if (prepareIntent != null) {
                    requestVpnPermission(prepareIntent)
                } else {
                    val connect = Intent(this, MhVpnService::class.java).apply {
                        action = MhVpnService.ACTION_CONNECT
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        startForegroundService(connect)
                    } else {
                        startService(connect)
                    }
                }
            }
        } catch (_: Throwable) {
        }
        updateTile()
    }

    private fun requestVpnPermission(prepareIntent: Intent) {
        val pending = PendingIntent.getActivity(
            this,
            0,
            prepareIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(prepareIntent)
        }
    }

    private fun isActive(): Boolean =
        MhVpnService.currentState == MhVpnService.STATE_CONNECTED ||
            MhVpnService.currentState == MhVpnService.STATE_CONNECTING

    private fun updateTile() {
        try {
            val tile = qsTile ?: return
            val active = isActive()
            tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.label = "MH VPN"
            tile.icon = Icon.createWithResource(this, R.mipmap.ic_launcher)
            tile.updateTile()
        } catch (_: Throwable) {
        }
    }
}
