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
                val alwaysOn = SoraGuardVpnService.queryAlwaysOnEnabled(context)
                val shouldRestore = when (action) {
                    Intent.ACTION_MY_PACKAGE_REPLACED ->
                        settings.protectionWanted || settings.autoStartOnBoot || alwaysOn
                    else ->
                        settings.autoStartOnBoot || alwaysOn
                }
                val vpnPrepared = runCatching { VpnService.prepare(context) }.getOrNull() == null
                val started = if (shouldRestore && vpnPrepared) {
                    SoraGuardVpnService.sendCommand(context, SoraGuardVpnService.ACTION_START)
                } else {
                    false
                }
                if (!started) {
                    // If Android 14/15 blocked background FGS after package replacement, preserve
                    // protectionWanted=true so MainActivity auto-resumes immediately in foreground.
                    if (action == Intent.ACTION_MY_PACKAGE_REPLACED && shouldRestore && vpnPrepared && !settings.protectionWanted) {
                        runCatching { app.settingsStore.update { it.copy(protectionWanted = true) } }
                    }
                    // Refresh widgets after reboot/update so launchers never keep a stale "Active" badge
                    SoraGuardWidgetProvider.requestUpdate(context, force = true)
                }
            } catch (_: Throwable) {
                // Guard against OEM background-start limits or locked storage;
                // MainActivity will also auto-restore in foreground on next launch.
            } finally {
                pending.finish()
            }
        }
    }
}
