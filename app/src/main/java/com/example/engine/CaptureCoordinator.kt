package com.example.engine

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.example.data.AppPreferencesRepository
import com.example.model.CaptureSignalStatus
import com.example.model.CodeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Coordinates code detections from Notifications, Accessibility, and Instant Screen OCR.
 * Stores ZERO copied-code history. Uses a 5s time-based cooldown and explicit baseline snapshots.
 */
class CaptureCoordinator(
    private val context: Context,
    private val preferences: AppPreferencesRepository
) {
    companion object {
        const val DUPLICATE_COOLDOWN_MS = 5_000L
        private const val PRUNE_THRESHOLD = 24
        private const val HARD_CLEAR_THRESHOLD = 128
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val lock = Any()
    private val baselineIgnoredKeys = HashSet<String>()
    private val recentCaptures = HashMap<String, Long>()

    @Volatile
    var pendingClipboardText: String? = null
        private set

    // Registered callbacks from active services
    var onBubbleFlashSuccess: (() -> Unit)? = null
    var onOverlayCopyRequested: ((String, (Boolean) -> Unit) -> Unit)? = null
    var onFloatingTabsDistribute: ((List<String>, CodeMode) -> Int)? = null
    var onExternalBrowserAutoFill: ((String, CodeMode) -> Unit)? = null

    private val _signalStatus = MutableStateFlow(CaptureSignalStatus())
    val signalStatus: StateFlow<CaptureSignalStatus> = _signalStatus.asStateFlow()

    /**
     * Snapshot baseline visible codes ONLY when starting/resuming monitoring or switching case modes.
     * Never called on TYPE_WINDOW_STATE_CHANGED to prevent the capture stall bug.
     */
    fun activateWaitingSession(visibleCodes: Collection<String> = emptyList()) {
        synchronized(lock) {
            baselineIgnoredKeys.clear()
            baselineIgnoredKeys.addAll(visibleCodes)
        }
    }

    fun clearSessionState() {
        synchronized(lock) {
            baselineIgnoredKeys.clear()
            recentCaptures.clear()
        }
        pendingClipboardText = null
        _signalStatus.value = CaptureSignalStatus(
            lastSource = "Locked",
            lastCaptureTimestamp = 0L,
            lastEventSummary = "Session locked"
        )
    }

    fun onCodesDetected(
        rawCodes: List<String>,
        sourceLabel: String,
        bypassBaselineAndCooldown: Boolean = false
    ) {
        if (rawCodes.isEmpty()) return
        if (!preferences.hasValidAccessSync()) return
        val settings = preferences.getSettingsSync()
        if (!bypassBaselineAndCooldown && (!settings.monitoringEnabled || settings.isPaused)) {
            return
        }

        val now = System.currentTimeMillis()
        val accepted = ArrayList<String>()

        synchronized(lock) {
            if (recentCaptures.size > HARD_CLEAR_THRESHOLD) {
                recentCaptures.clear()
            } else if (recentCaptures.size >= PRUNE_THRESHOLD) {
                val it = recentCaptures.entries.iterator()
                while (it.hasNext()) {
                    if (now - it.next().value >= DUPLICATE_COOLDOWN_MS) {
                        it.remove()
                    }
                }
            }

            for (code in rawCodes) {
                val dedupeKey = "${settings.activeMode.ordinal}:$code"
                if (!bypassBaselineAndCooldown) {
                    if (dedupeKey in baselineIgnoredKeys) continue
                    val prevTime = recentCaptures[dedupeKey]
                    if (prevTime != null && now - prevTime < DUPLICATE_COOLDOWN_MS) continue
                }
                recentCaptures[dedupeKey] = now
                accepted.add(code)
            }
        }

        if (accepted.isEmpty()) return

        val primaryCode = accepted.last()
        scope.launch {
            copyCodeToClipboard(primaryCode)
            triggerFeedback(settings.hapticFeedback, settings.soundFeedback)
            onBubbleFlashSuccess?.invoke()

            var distributedCount = 0
            if (settings.autoRedeem) {
                distributedCount = onFloatingTabsDistribute?.invoke(accepted, settings.activeMode) ?: 0
                if (distributedCount == 0) {
                    onExternalBrowserAutoFill?.invoke(primaryCode, settings.activeMode)
                }
            }

            val summary = if (distributedCount > 0) {
                "Captured ${accepted.size} • Filled $distributedCount tab(s)"
            } else {
                "Captured ${accepted.size} (${settings.activeMode.displayLabel})"
            }
            _signalStatus.value = CaptureSignalStatus(
                lastSource = sourceLabel,
                lastCaptureTimestamp = now,
                lastEventSummary = summary
            )
        }
    }

    fun copyCodeToClipboard(code: String) {
        val overlayCopy = onOverlayCopyRequested
        if (overlayCopy != null) {
            overlayCopy(code) { success ->
                if (!success) {
                    writeClipboardDirect(code)
                } else {
                    pendingClipboardText = null
                }
            }
        } else {
            writeClipboardDirect(code)
        }
    }

    fun retryPendingClipboardWrite() {
        val pending = pendingClipboardText ?: return
        if (!preferences.hasValidAccessSync()) {
            pendingClipboardText = null
            return
        }
        copyCodeToClipboard(pending)
    }

    private fun writeClipboardDirect(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val written = runCatching {
            cm?.setPrimaryClip(ClipData.newPlainText("code", text))
            true
        }.getOrDefault(false)
        pendingClipboardText = if (written) null else text
    }

    fun setPendingClipboard(text: String) {
        pendingClipboardText = text
    }

    fun triggerFeedback(haptic: Boolean, sound: Boolean) {
        if (haptic) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                    vm?.defaultVibrator?.vibrate(
                        VibrationEffect.createOneShot(40L, VibrationEffect.DEFAULT_AMPLITUDE)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    val v = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        v?.vibrate(VibrationEffect.createOneShot(40L, VibrationEffect.DEFAULT_AMPLITUDE))
                    } else {
                        @Suppress("DEPRECATION")
                        v?.vibrate(40L)
                    }
                }
            }
        }
        if (sound) {
            runCatching {
                val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
                tone.startTone(ToneGenerator.TONE_PROP_ACK, 120)
            }
        }
    }
}
