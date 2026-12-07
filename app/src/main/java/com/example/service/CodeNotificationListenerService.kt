package com.example.service

import android.app.Notification
import android.content.ComponentName
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.example.CodesV2Application
import com.example.engine.CodeExtractor

class CodeNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        isConnected = true
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        isConnected = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching {
                requestRebind(ComponentName(this, CodeNotificationListenerService::class.java))
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val app = applicationContext as? CodesV2Application ?: return
        if (!app.preferences.hasValidAccessSync()) return

        val settings = app.preferences.getSettingsSync()
        if (!settings.monitoringEnabled || settings.isPaused) return

        val pkg = sbn.packageName ?: return
        if (pkg !in settings.enabledPackages()) return

        val extras = sbn.notification?.extras ?: return
        val combinedText = extractNotificationText(extras)
        if (combinedText.isBlank()) return

        val codes = CodeExtractor.extract(combinedText, settings.activeMode)
        if (codes.isNotEmpty()) {
            val sourceLabel = when (pkg) {
                "com.whatsapp" -> "WhatsApp Notif"
                "com.whatsapp.w4b" -> "WA Business Notif"
                "com.instagram.android" -> "Instagram Notif"
                else -> "Notification"
            }
            app.captureCoordinator.onCodesDetected(
                rawCodes = codes,
                sourceLabel = sourceLabel,
                bypassBaselineAndCooldown = false
            )
        }
    }

    private fun extractNotificationText(extras: Bundle): String {
        val parts = ArrayList<String>(8)

        fun addIfNotBlank(cs: CharSequence?) {
            val s = cs?.toString()?.trim()
            if (!s.isNullOrEmpty()) parts.add(s)
        }

        addIfNotBlank(extras.getCharSequence(Notification.EXTRA_TITLE))
        addIfNotBlank(extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE))
        addIfNotBlank(extras.getCharSequence(Notification.EXTRA_TEXT))
        addIfNotBlank(extras.getCharSequence(Notification.EXTRA_BIG_TEXT))

        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        if (lines != null) {
            for (line in lines) addIfNotBlank(line)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            @Suppress("DEPRECATION")
            val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
            if (messages != null) {
                for (item in messages) {
                    val bundle = item as? Bundle ?: continue
                    addIfNotBlank(bundle.getCharSequence("sender"))
                    addIfNotBlank(bundle.getCharSequence("text"))
                }
            }
        }

        return parts.joinToString("\n")
    }

    companion object {
        @Volatile
        var isConnected: Boolean = false
            private set
    }
}
