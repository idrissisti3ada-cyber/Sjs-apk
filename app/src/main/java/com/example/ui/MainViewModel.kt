package com.example.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.CodesV2Application
import com.example.crypto.KeyValidationResult
import com.example.crypto.LicenseKeyEngine
import com.example.model.AppSettingsState
import com.example.model.CaptureSignalStatus
import com.example.model.CodeMode
import com.example.model.FloatingTabUiState
import com.example.model.GeneratedKeyRecord
import com.example.model.LicenseState
import com.example.model.PermissionStatus
import com.example.service.CodeAccessibilityService
import com.example.service.CodeMonitorService
import com.example.service.FloatingBrowserService
import com.example.util.PermissionUtils
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class InstalledBrowserInfo(
    val packageName: String,
    val label: String,
    val isInstalled: Boolean
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as CodesV2Application
    private val prefs = app.preferences
    private val coordinator = app.captureCoordinator

    val licenseState: StateFlow<LicenseState> = prefs.licenseStateFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, LicenseState())

    val settingsState: StateFlow<AppSettingsState> = prefs.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettingsState())

    val generatedKeys: StateFlow<List<GeneratedKeyRecord>> = prefs.generatedKeysFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val floatingTabs: StateFlow<List<FloatingTabUiState>> = FloatingBrowserService.tabsState

    val signalStatus: StateFlow<CaptureSignalStatus> = coordinator.signalStatus

    private val _nowMillis = MutableStateFlow(System.currentTimeMillis())
    val nowMillis: StateFlow<Long> = _nowMillis.asStateFlow()

    private val _permissionStatus = MutableStateFlow(PermissionUtils.getStatus(app))
    val permissionStatus: StateFlow<PermissionStatus> = _permissionStatus.asStateFlow()

    private val _keyError = MutableStateFlow<String?>(null)
    val keyError: StateFlow<String?> = _keyError.asStateFlow()

    private val _latestGeneratedKey = MutableStateFlow<GeneratedKeyRecord?>(null)
    val latestGeneratedKey: StateFlow<GeneratedKeyRecord?> = _latestGeneratedKey.asStateFlow()

    private val _wizardDismissedThisSession = MutableStateFlow(false)
    val wizardDismissedThisSession: StateFlow<Boolean> = _wizardDismissedThisSession.asStateFlow()

    private val _installedBrowsers = MutableStateFlow<List<InstalledBrowserInfo>>(emptyList())
    val installedBrowsers: StateFlow<List<InstalledBrowserInfo>> = _installedBrowsers.asStateFlow()

    private val _uiToastMessage = MutableStateFlow<String?>(null)
    val uiToastMessage: StateFlow<String?> = _uiToastMessage.asStateFlow()

    init {
        refreshPermissions()
        refreshInstalledBrowsers()
        startTickerAndExpirationWatcher()
    }

    private fun startTickerAndExpirationWatcher() {
        viewModelScope.launch {
            while (true) {
                val now = System.currentTimeMillis()
                _nowMillis.value = now
                val lic = licenseState.value
                if (lic.isUnlocked && !lic.isAdmin && !lic.isUnlimited && lic.expiresAtMillis > 0L) {
                    if (now >= lic.expiresAtMillis) {
                        lockApp(expired = true)
                    }
                }
                delay(1000L)
            }
        }
    }

    fun refreshPermissions() {
        _permissionStatus.value = PermissionUtils.getStatus(app)
        val lic = licenseState.value
        val settings = settingsState.value
        if (lic.hasValidAccess() && settings.monitoringEnabled && settings.hasAnyAppEnabled()) {
            if (!CodeMonitorService.isRunning && PermissionUtils.isOverlayGranted(app)) {
                CodeMonitorService.startSafely(app)
            }
        }
    }

    fun refreshInstalledBrowsers() {
        val pm = app.packageManager
        val known = listOf(
            "com.android.chrome" to "Chrome",
            "com.lemurbrowser.exts" to "Lemur Browser",
            "com.brave.browser" to "Brave",
            "com.microsoft.emmx" to "Edge",
            "org.mozilla.firefox" to "Firefox",
            "com.sec.android.app.sbrowser" to "Samsung Internet",
            "com.opera.browser" to "Opera"
        )
        val resolved = known.map { (pkg, label) ->
            val installed = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkg, 0)
                }
                true
            }.getOrDefault(false)
            InstalledBrowserInfo(pkg, label, installed)
        }
        _installedBrowsers.value = resolved
    }

    fun submitAccessKey(rawInput: String) {
        viewModelScope.launch {
            _keyError.value = null
            val usedIds = prefs.getUsedKeyIdsSnapshot()
            when (val result = LicenseKeyEngine.validateKey(rawInput, usedIds)) {
                is KeyValidationResult.AdminSuccess -> {
                    prefs.unlockAdmin()
                    _wizardDismissedThisSession.value = false
                    startMonitorIfEligible()
                }
                is KeyValidationResult.UserSuccess -> {
                    prefs.unlockUserKey(result.keyId, result.durationSeconds)
                    _wizardDismissedThisSession.value = false
                    startMonitorIfEligible()
                }
                is KeyValidationResult.Error -> {
                    _keyError.value = result.message
                }
            }
        }
    }

    fun clearKeyError() {
        _keyError.value = null
    }

    fun lockApp(expired: Boolean = false) {
        viewModelScope.launch {
            prefs.lockSession(expired = expired)
            coordinator.clearSessionState()
            FloatingBrowserService.stopAll(app)
            CodeMonitorService.stop(app)
            _keyError.value = null
        }
    }

    fun switchMode(mode: CodeMode) {
        viewModelScope.launch {
            if (settingsState.value.activeMode == mode) return@launch
            prefs.setActiveMode(mode)
            val visible = CodeAccessibilityService.instance
                ?.snapshotVisibleCodes(mode)
                .orEmpty()
                .map { "${mode.ordinal}:$it" }
            coordinator.activateWaitingSession(visible)
        }
    }

    fun toggleMonitoring() {
        viewModelScope.launch {
            val current = settingsState.value
            val next = !current.monitoringEnabled
            prefs.setMonitoringEnabled(next)
            if (next) {
                val visible = CodeAccessibilityService.instance
                    ?.snapshotVisibleCodes(current.activeMode)
                    .orEmpty()
                    .map { "${current.activeMode.ordinal}:$it" }
                coordinator.activateWaitingSession(visible)
                if (prefs.hasValidAccessSync() && current.hasAnyAppEnabled()) {
                    CodeMonitorService.startSafely(app)
                }
            } else {
                CodeMonitorService.stop(app)
            }
        }
    }

    fun togglePause() {
        viewModelScope.launch {
            val current = settingsState.value
            val nextPaused = !current.isPaused
            if (!nextPaused) {
                val visible = CodeAccessibilityService.instance
                    ?.snapshotVisibleCodes(current.activeMode)
                    .orEmpty()
                    .map { "${current.activeMode.ordinal}:$it" }
                coordinator.activateWaitingSession(visible)
            }
            prefs.setPaused(nextPaused)
        }
    }

    fun setWatchWhatsApp(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setWatchWhatsApp(enabled)
            syncServiceWithAppToggles()
        }
    }

    fun setWatchWhatsAppBusiness(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setWatchWhatsAppBusiness(enabled)
            syncServiceWithAppToggles()
        }
    }

    fun setWatchInstagram(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setWatchInstagram(enabled)
            syncServiceWithAppToggles()
        }
    }

    private suspend fun syncServiceWithAppToggles() {
        val s = prefs.getSettingsSnapshot()
        if (prefs.hasValidAccessSync() && s.monitoringEnabled && s.hasAnyAppEnabled()) {
            CodeMonitorService.startSafely(app)
        } else if (!s.hasAnyAppEnabled()) {
            CodeMonitorService.stop(app)
        }
    }

    fun setAutoRedeem(enabled: Boolean) {
        viewModelScope.launch { prefs.setAutoRedeem(enabled) }
    }

    fun setHapticFeedback(enabled: Boolean) {
        viewModelScope.launch { prefs.setHapticFeedback(enabled) }
    }

    fun setSoundFeedback(enabled: Boolean) {
        viewModelScope.launch { prefs.setSoundFeedback(enabled) }
    }

    fun setAutoStartOnBoot(enabled: Boolean) {
        viewModelScope.launch { prefs.setAutoStartOnBoot(enabled) }
    }

    fun setDarkTheme(enabled: Boolean) {
        viewModelScope.launch { prefs.setDarkTheme(enabled) }
    }

    fun setPreferredBrowser(packageName: String) {
        viewModelScope.launch { prefs.setPreferredBrowser(packageName) }
    }

    fun generateAdminKey(durationSeconds: Long, note: String) {
        viewModelScope.launch {
            val generated = LicenseKeyEngine.generateUserKey(durationSeconds)
            val record = GeneratedKeyRecord(
                key = generated.formattedKey,
                keyId = generated.keyId,
                durationSeconds = durationSeconds,
                note = note.trim(),
                createdAtMillis = System.currentTimeMillis()
            )
            prefs.saveGeneratedKey(record)
            _latestGeneratedKey.value = record
            copyTextToClipboard(generated.formattedKey)
            postToast("Key generated & copied")
        }
    }

    fun deleteGeneratedKey(keyId: String) {
        viewModelScope.launch {
            prefs.deleteGeneratedKey(keyId)
            if (_latestGeneratedKey.value?.keyId == keyId) {
                _latestGeneratedKey.value = null
            }
        }
    }

    fun copyTextToClipboard(text: String) {
        runCatching {
            val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("text", text))
        }
    }

    fun readClipboardText(): String {
        return runCatching {
            val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.primaryClip?.getItemAt(0)?.coerceToText(app)?.toString().orEmpty()
        }.getOrDefault("")
    }

    fun openFloatingBrowser(url: String) {
        if (!PermissionUtils.isOverlayGranted(app)) {
            postToast("Grant Display Over Other Apps permission first")
            PermissionUtils.openOverlaySettings(app)
            return
        }
        FloatingBrowserService.openTab(app, url)
    }

    fun minimizeFloatingTab(pageId: Int) = FloatingBrowserService.minimizeTab(app, pageId)
    fun restoreFloatingTab(pageId: Int) = FloatingBrowserService.restoreTab(app, pageId)
    fun closeFloatingTab(pageId: Int) = FloatingBrowserService.closeTab(app, pageId)
    fun fillFloatingTab(pageId: Int) = FloatingBrowserService.fillTab(app, pageId)
    fun closeAllFloatingTabs() = FloatingBrowserService.stopAll(app)

    fun launchExternalBrowser(url: String, packageName: String? = null) {
        val targetPkg = packageName ?: settingsState.value.preferredBrowserPackage
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (!targetPkg.isNullOrBlank()) {
                setPackage(targetPkg)
            }
        }
        runCatching {
            app.startActivity(intent)
        }.onFailure {
            val fallback = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { app.startActivity(fallback) }
        }
    }

    fun triggerInstantOcrFromApp() {
        val acc = CodeAccessibilityService.instance
        if (acc == null) {
            postToast("Enable Accessibility Service for Screen OCR")
            return
        }
        acc.performInstantScreenOcr { ok ->
            postToast(if (ok) "OCR scan completed" else "No matching code found on screen")
        }
    }

    fun dismissWizardForSession() {
        _wizardDismissedThisSession.value = true
    }

    fun reopenWizard() {
        _wizardDismissedThisSession.value = false
    }

    fun postToast(message: String) {
        _uiToastMessage.value = message
    }

    fun clearToast() {
        _uiToastMessage.value = null
    }

    private suspend fun startMonitorIfEligible() {
        val settings = prefs.getSettingsSnapshot()
        if (settings.monitoringEnabled && settings.hasAnyAppEnabled()) {
            val visible = CodeAccessibilityService.instance
                ?.snapshotVisibleCodes(settings.activeMode)
                .orEmpty()
                .map { "${settings.activeMode.ordinal}:$it" }
            coordinator.activateWaitingSession(visible)
            CodeMonitorService.startSafely(app)
        }
    }
}
