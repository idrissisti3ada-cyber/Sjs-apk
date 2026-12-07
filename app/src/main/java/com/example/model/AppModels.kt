package com.example.model

enum class CodeMode(
    val routeId: String,
    val targetUrl: String,
    val hostMatch: String,
    val displayLabel: String
) {
    MYCODE_G7F(
        routeId = "mycode_g7f",
        targetUrl = "https://shop2game.com",
        hostMatch = "shop2game",
        displayLabel = "MyCodeG7f"
    ),
    GARENA_CODE(
        routeId = "garena_code",
        targetUrl = "https://reward.ff.garena.com",
        hostMatch = "ff.garena",
        displayLabel = "garenaCode"
    )
}

enum class NavRoute(val routeId: String) {
    MYCODE_G7F("mycode_g7f"),
    GARENA_CODE("garena_code"),
    BROWSERS("browsers"),
    SETTINGS("settings"),
    ADMIN("admin")
}

enum class WatchedApp(val packageName: String, val label: String) {
    WHATSAPP("com.whatsapp", "WhatsApp"),
    WHATSAPP_BUSINESS("com.whatsapp.w4b", "WA Business"),
    INSTAGRAM("com.instagram.android", "Instagram")
}

data class LicenseState(
    val isUnlocked: Boolean = false,
    val isAdmin: Boolean = false,
    val expiresAtMillis: Long = 0L,
    val isUnlimited: Boolean = false,
    val expiredNotice: Boolean = false,
    val activeKeyId: String? = null
) {
    fun hasValidAccess(nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (!isUnlocked) return false
        if (isAdmin || isUnlimited) return true
        return expiresAtMillis > 0L && nowMillis < expiresAtMillis
    }

    fun remainingMillis(nowMillis: Long = System.currentTimeMillis()): Long {
        if (!hasValidAccess(nowMillis)) return 0L
        if (isAdmin || isUnlimited) return Long.MAX_VALUE
        return (expiresAtMillis - nowMillis).coerceAtLeast(0L)
    }
}

data class GeneratedKeyRecord(
    val key: String,
    val keyId: String,
    val durationSeconds: Long,
    val note: String,
    val createdAtMillis: Long
)

data class AppSettingsState(
    val activeMode: CodeMode = CodeMode.MYCODE_G7F,
    val monitoringEnabled: Boolean = true,
    val isPaused: Boolean = false,
    val watchWhatsApp: Boolean = true,
    val watchWhatsAppBusiness: Boolean = true,
    val watchInstagram: Boolean = true,
    val autoRedeem: Boolean = true,
    val hapticFeedback: Boolean = true,
    val soundFeedback: Boolean = false,
    val autoStartOnBoot: Boolean = true,
    val darkTheme: Boolean = true,
    val preferredBrowserPackage: String = "com.android.chrome"
) {
    fun enabledPackages(): Set<String> = buildSet {
        if (watchWhatsApp) add(WatchedApp.WHATSAPP.packageName)
        if (watchWhatsAppBusiness) add(WatchedApp.WHATSAPP_BUSINESS.packageName)
        if (watchInstagram) add(WatchedApp.INSTAGRAM.packageName)
    }

    fun hasAnyAppEnabled(): Boolean =
        watchWhatsApp || watchWhatsAppBusiness || watchInstagram
}

data class PermissionStatus(
    val notificationListenerEnabled: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val overlayGranted: Boolean = false,
    val batteryOptimizationIgnored: Boolean = false,
    val postNotificationsGranted: Boolean = true
) {
    val allCoreGranted: Boolean
        get() = notificationListenerEnabled &&
            accessibilityEnabled &&
            overlayGranted &&
            batteryOptimizationIgnored &&
            postNotificationsGranted

    val missingCount: Int
        get() = listOf(
            notificationListenerEnabled,
            accessibilityEnabled,
            overlayGranted,
            batteryOptimizationIgnored,
            postNotificationsGranted
        ).count { !it }
}

data class FloatingTabUiState(
    val pageId: Int,
    val url: String,
    val title: String,
    val isMinimized: Boolean,
    val isConfirmed: Boolean
)

data class CaptureSignalStatus(
    val lastSource: String = "Standby",
    val lastCaptureTimestamp: Long = 0L,
    val lastEventSummary: String = "Waiting for signal"
)
