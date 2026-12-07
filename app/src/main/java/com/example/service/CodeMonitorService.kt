package com.example.service

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.example.CodesV2Application
import com.example.MainActivity
import com.example.R
import com.example.overlay.FloatingBubbleManager
import com.example.util.PermissionUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class CodeMonitorService : Service() {

    companion object {
        private const val CHANNEL_ID = "codesv2_monitor_channel"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_STOP_EXPIRED = "com.example.action.STOP_EXPIRED"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun startSafely(context: Context) {
            val app = context.applicationContext as? CodesV2Application ?: return
            if (!app.preferences.hasValidAccessSync()) return

            val intent = Intent(context, CodeMonitorService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, CodeMonitorService::class.java))
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var expirationJob: Job? = null
    private var bubbleManager: FloatingBubbleManager? = null
    private var screenReceiverRegistered = false

    private val screenUnlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action == Intent.ACTION_USER_PRESENT || action == Intent.ACTION_SCREEN_ON) {
                val app = applicationContext as? CodesV2Application ?: return
                app.captureCoordinator.retryPendingClipboardWrite()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        createNotificationChannel()
        startForegroundSafely()

        val app = applicationContext as CodesV2Application
        bubbleManager = FloatingBubbleManager(
            context = this,
            onSingleTapTogglePause = { handleSingleTapTogglePause(app) },
            onDoubleTapInstantOcr = { handleDoubleTapOcr(app) }
        )

        app.captureCoordinator.onBubbleFlashSuccess = {
            bubbleManager?.flashSuccess()
        }
        app.captureCoordinator.onOverlayCopyRequested = { text, callback ->
            val mgr = bubbleManager
            if (mgr != null && PermissionUtils.isOverlayGranted(this)) {
                mgr.copyViaOverlayFocus(text, callback)
            } else {
                callback(false)
            }
        }

        registerScreenReceiver()
        observeState(app)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = applicationContext as? CodesV2Application
        if (intent?.action == ACTION_STOP_EXPIRED || app == null || !app.preferences.hasValidAccessSync()) {
            tearDownAndStop()
            return START_NOT_STICKY
        }

        if (PermissionUtils.isOverlayGranted(this)) {
            bubbleManager?.show()
        }
        val settings = app.preferences.getSettingsSync()
        bubbleManager?.updateState(settings.activeMode, settings.isPaused)
        scheduleExpirationTimer(app)

        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep Accessibility & Monitor alive when user swipes app from Recents (RAM)!
        val app = applicationContext as? CodesV2Application
        if (app != null && app.preferences.hasValidAccessSync()) {
            val settings = app.preferences.getSettingsSync()
            if (settings.monitoringEnabled && settings.hasAnyAppEnabled()) {
                val restartIntent = Intent(applicationContext, CodeMonitorService::class.java)
                val pi = PendingIntent.getService(
                    this,
                    201,
                    restartIntent,
                    PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
                )
                val am = getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                am?.set(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + 400L,
                    pi
                )
            }
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isRunning = false
        expirationJob?.cancel()
        bubbleManager?.hide()
        bubbleManager = null

        val app = applicationContext as? CodesV2Application
        app?.captureCoordinator?.onBubbleFlashSuccess = null
        app?.captureCoordinator?.onOverlayCopyRequested = null

        if (screenReceiverRegistered) {
            runCatching { unregisterReceiver(screenUnlockReceiver) }
            screenReceiverRegistered = false
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun observeState(app: CodesV2Application) {
        serviceScope.launch {
            app.preferences.settingsFlow.collect { settings ->
                if (!app.preferences.hasValidAccessSync()) {
                    tearDownAndStop()
                    return@collect
                }
                if (PermissionUtils.isOverlayGranted(this@CodeMonitorService)) {
                    bubbleManager?.show()
                }
                bubbleManager?.updateState(settings.activeMode, settings.isPaused)
                updateNotification(settings.activeMode.displayLabel, settings.isPaused)
            }
        }

        serviceScope.launch {
            app.preferences.licenseStateFlow.collect { license ->
                if (!license.hasValidAccess()) {
                    tearDownAndStop()
                } else {
                    scheduleExpirationTimer(app)
                }
            }
        }
    }

    private fun scheduleExpirationTimer(app: CodesV2Application) {
        expirationJob?.cancel()
        expirationJob = serviceScope.launch {
            val license = app.preferences.getLicenseSnapshot()
            if (!license.hasValidAccess()) {
                handleSessionExpired(app)
                return@launch
            }
            if (!license.isAdmin && !license.isUnlimited) {
                val remaining = (license.expiresAtMillis - System.currentTimeMillis()).coerceAtLeast(0L)
                if (remaining > 0L) {
                    delay(remaining)
                }
                if (System.currentTimeMillis() >= license.expiresAtMillis) {
                    handleSessionExpired(app)
                }
            }
        }
    }

    private suspend fun handleSessionExpired(app: CodesV2Application) {
        app.preferences.lockSession(expired = true)
        app.captureCoordinator.clearSessionState()
        FloatingBrowserService.stopAll(this)
        tearDownAndStop()
    }

    private fun handleSingleTapTogglePause(app: CodesV2Application) {
        serviceScope.launch {
            val settings = app.preferences.getSettingsSnapshot()
            val nextPaused = !settings.isPaused
            if (!nextPaused) {
                val visible = CodeAccessibilityService.instance
                    ?.snapshotVisibleCodes(settings.activeMode)
                    .orEmpty()
                    .map { "${settings.activeMode.ordinal}:$it" }
                app.captureCoordinator.activateWaitingSession(visible)
            }
            app.preferences.setPaused(nextPaused)
            app.captureCoordinator.triggerFeedback(haptic = settings.hapticFeedback, sound = false)
        }
    }

    private fun handleDoubleTapOcr(app: CodesV2Application) {
        val acc = CodeAccessibilityService.instance
        if (acc == null) {
            app.captureCoordinator.triggerFeedback(haptic = true, sound = false)
            return
        }
        acc.performInstantScreenOcr { success ->
            if (success) {
                bubbleManager?.flashSuccess()
            }
        }
    }

    private fun tearDownAndStop() {
        bubbleManager?.hide()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun registerScreenReceiver() {
        if (screenReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenUnlockReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screenUnlockReceiver, filter)
        }
        screenReceiverRegistered = true
    }

    private fun startForegroundSafely() {
        val notification = buildNotification("MyCodeG7f", isPaused = false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(modeLabel: String, isPaused: Boolean) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(modeLabel, isPaused))
    }

    private fun buildNotification(modeLabel: String, isPaused: Boolean): Notification {
        val launchIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val statusText = if (isPaused) "$modeLabel • Paused" else "$modeLabel • Listening"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pi)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.monitor_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.monitor_channel_desc)
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }
}
