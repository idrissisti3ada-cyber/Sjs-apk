package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.CodesV2Application
import com.example.MainActivity
import com.example.R
import com.example.model.FloatingTabUiState
import com.example.overlay.FloatingBrowserManager
import com.example.util.PermissionUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class FloatingBrowserService : Service() {

    companion object {
        private const val CHANNEL_ID = "codesv2_browser_channel"
        private const val NOTIFICATION_ID = 1002

        private const val ACTION_OPEN_TAB = "com.example.action.OPEN_TAB"
        private const val ACTION_MINIMIZE_TAB = "com.example.action.MINIMIZE_TAB"
        private const val ACTION_RESTORE_TAB = "com.example.action.RESTORE_TAB"
        private const val ACTION_CLOSE_TAB = "com.example.action.CLOSE_TAB"
        private const val ACTION_FILL_TAB = "com.example.action.FILL_TAB"
        private const val ACTION_CLOSE_ALL = "com.example.action.CLOSE_ALL"

        private const val EXTRA_URL = "extra_url"
        private const val EXTRA_PAGE_ID = "extra_page_id"

        private val _tabsState = MutableStateFlow<List<FloatingTabUiState>>(emptyList())
        val tabsState: StateFlow<List<FloatingTabUiState>> = _tabsState.asStateFlow()

        fun openTab(context: Context, url: String) {
            val app = context.applicationContext as? CodesV2Application ?: return
            if (!app.preferences.hasValidAccessSync()) return
            if (!PermissionUtils.isOverlayGranted(context)) return

            val intent = Intent(context, FloatingBrowserService::class.java).apply {
                action = ACTION_OPEN_TAB
                putExtra(EXTRA_URL, url)
            }
            startSafely(context, intent)
        }

        fun minimizeTab(context: Context, pageId: Int) {
            val intent = Intent(context, FloatingBrowserService::class.java).apply {
                action = ACTION_MINIMIZE_TAB
                putExtra(EXTRA_PAGE_ID, pageId)
            }
            startSafely(context, intent)
        }

        fun restoreTab(context: Context, pageId: Int) {
            val intent = Intent(context, FloatingBrowserService::class.java).apply {
                action = ACTION_RESTORE_TAB
                putExtra(EXTRA_PAGE_ID, pageId)
            }
            startSafely(context, intent)
        }

        fun closeTab(context: Context, pageId: Int) {
            val intent = Intent(context, FloatingBrowserService::class.java).apply {
                action = ACTION_CLOSE_TAB
                putExtra(EXTRA_PAGE_ID, pageId)
            }
            startSafely(context, intent)
        }

        fun fillTab(context: Context, pageId: Int) {
            val intent = Intent(context, FloatingBrowserService::class.java).apply {
                action = ACTION_FILL_TAB
                putExtra(EXTRA_PAGE_ID, pageId)
            }
            startSafely(context, intent)
        }

        fun stopAll(context: Context) {
            runCatching {
                context.stopService(Intent(context, FloatingBrowserService::class.java))
            }
            _tabsState.value = emptyList()
        }

        private fun startSafely(context: Context, intent: Intent) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var manager: FloatingBrowserManager? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForegroundSafely()

        val mgr = FloatingBrowserManager(this)
        manager = mgr

        val app = applicationContext as CodesV2Application
        app.captureCoordinator.onFloatingTabsDistribute = { codes, mode ->
            mgr.distributeAndAutoFill(codes, mode)
        }

        scope.launch {
            mgr.tabsFlow.collect { tabs ->
                _tabsState.value = tabs
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = applicationContext as? CodesV2Application
        if (app == null || !app.preferences.hasValidAccessSync()) {
            manager?.closeAllTabs()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val mgr = manager ?: return START_NOT_STICKY
        when (intent?.action) {
            ACTION_OPEN_TAB -> {
                val url = intent.getStringExtra(EXTRA_URL) ?: "https://shop2game.com"
                mgr.openTab(url)
            }
            ACTION_MINIMIZE_TAB -> {
                mgr.minimizeTab(intent.getIntExtra(EXTRA_PAGE_ID, -1))
            }
            ACTION_RESTORE_TAB -> {
                mgr.restoreTab(intent.getIntExtra(EXTRA_PAGE_ID, -1))
            }
            ACTION_CLOSE_TAB -> {
                mgr.closeTab(intent.getIntExtra(EXTRA_PAGE_ID, -1))
                if (mgr.tabsFlow.value.isEmpty()) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
            ACTION_FILL_TAB -> {
                mgr.manualFillTab(intent.getIntExtra(EXTRA_PAGE_ID, -1))
            }
            ACTION_CLOSE_ALL -> {
                mgr.closeAllTabs()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep floating browser windows alive when app is swiped from Recents
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        val app = applicationContext as? CodesV2Application
        app?.captureCoordinator?.onFloatingTabsDistribute = null
        manager?.closeAllTabs()
        manager = null
        _tabsState.value = emptyList()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundSafely() {
        val notification = buildNotification()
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

    private fun buildNotification(): Notification {
        val launchIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this,
            1,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("Floating browser overlay active")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pi)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.browser_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.browser_channel_desc)
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }
}
