package com.soraguard.app.vpn

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.soraguard.app.MainActivity
import com.soraguard.app.util.tr

class SoraGuardTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        val current = VpnStateHolder.state.value.status
        if (current.isRunningOrStarting) {
            SoraGuardVpnService.sendCommand(this, SoraGuardVpnService.ACTION_STOP)
            refreshTile(ProtectionStatus.STOPPED)
            return
        }

        val prepareIntent = runCatching { VpnService.prepare(this) }.getOrNull()
        if (prepareIntent != null) {
            val launch = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra("auto_start_vpn", true)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startActivityAndCollapse(
                        android.app.PendingIntent.getActivity(
                            this,
                            42,
                            launch,
                            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
                        )
                    )
                } else {
                    @Suppress("DEPRECATION")
                    startActivityAndCollapse(launch)
                }
            }
        } else {
            SoraGuardVpnService.sendCommand(this, SoraGuardVpnService.ACTION_START)
            refreshTile(ProtectionStatus.STARTING)
        }
    }

    private fun refreshTile(overrideStatus: ProtectionStatus? = null) {
        val tile = qsTile ?: return
        val status = overrideStatus ?: VpnStateHolder.state.value.status
        tile.label = getString(com.soraguard.app.R.string.app_name)
        when (status) {
            ProtectionStatus.RUNNING -> {
                tile.state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = tr(this, "Schutz aktiv", "Active")
                }
            }
            ProtectionStatus.STARTING -> {
                tile.state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = tr(this, "Startet …", "Starting…")
                }
            }
            ProtectionStatus.PAUSED -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = tr(this, "Pausiert", "Paused")
                }
            }
            else -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = tr(this, "Aus", "Off")
                }
            }
        }
        runCatching { tile.updateTile() }
    }

    companion object {
        fun requestUpdate(context: Context) {
            runCatching {
                requestListeningState(context, ComponentName(context, SoraGuardTileService::class.java))
            }
        }
    }
}
