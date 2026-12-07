package com.avdeyking.floatingdock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val isBoot = action == Intent.ACTION_BOOT_COMPLETED
        val isUpdate = action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!isBoot && !isUpdate) return

        val prefs = Prefs(context)
        if (!prefs.enabled) return
        if (isBoot && !prefs.startOnBoot) return
        if (!Settings.canDrawOverlays(context)) return

        try {
            context.startForegroundService(Intent(context, DockService::class.java))
        } catch (_: Exception) {
            // HyperOS may block background starts without autostart permission.
        }
    }
}
