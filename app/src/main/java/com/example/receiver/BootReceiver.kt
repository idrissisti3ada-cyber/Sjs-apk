package com.example.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.CodesV2Application
import com.example.service.CodeMonitorService

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        val app = context.applicationContext as? CodesV2Application ?: return
        val action = intent.action ?: return

        if (action == Intent.ACTION_USER_PRESENT) {
            app.captureCoordinator.retryPendingClipboardWrite()
            return
        }

        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val settings = app.preferences.getSettingsSync()
            if (settings.autoStartOnBoot &&
                app.preferences.hasValidAccessSync() &&
                settings.hasAnyAppEnabled() &&
                settings.monitoringEnabled
            ) {
                CodeMonitorService.startSafely(context)
            }
        }
    }
}
