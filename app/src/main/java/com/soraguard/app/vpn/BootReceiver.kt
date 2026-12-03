package com.soraguard.app.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.soraguard.app.SoraGuardApplication
import com.soraguard.app.widget.SoraGuardWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return

        val app = context.applicationContext as? SoraGuardApplication ?: return
        val pending = goAsync()
        app.appScope.launch(Dispatchers.IO) {
            try {
                val settings = app.settingsStore.current()
                val shouldRestore = when (action) {
                    Intent.ACTION_MY_PACKAGE_REPLACED -> settings.protectionWanted
                    else -> settings.autoStartOnBoot
                }
                if (shouldRestore && VpnService.prepare(context) == null) {
                    SoraGuardVpnService.sendCommand(context, SoraGuardVpnService.ACTION_START)
                } else {
                    // Refresh widgets after reboot so launchers never keep a stale pre-reboot "Active" badge
                    SoraGuardWidgetProvider.requestUpdate(context, force = true)
                }
            } catch (_: Throwable) {
                // Guard against OEM background-start limits or locked storage
            } finally {
                pending.finish()
            }
        }
    }
}
