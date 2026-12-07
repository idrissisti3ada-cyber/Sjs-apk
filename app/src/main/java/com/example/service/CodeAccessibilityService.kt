package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.example.CodesV2Application
import com.example.automation.NativeBrowserAutomator
import com.example.engine.CodeExtractor
import com.example.model.CodeMode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors

/**
 * Persistent AccessibilityService that stays active across task removal (swiping app from RAM).
 * Never calls disableSelf(); checks license/pause state cleanly inside onAccessibilityEvent.
 */
class CodeAccessibilityService : AccessibilityService() {

    companion object {
        private const val CONTENT_SCAN_COOLDOWN_MS = 18L
        private const val MAX_TREE_DEPTH = 32
        private const val MAX_NODES_PER_SCAN = 1500
        private const val OCR_MAX_WIDTH = 960

        @Volatile
        var instance: CodeAccessibilityService? = null
            private set

        @Volatile
        var isConnected: Boolean = false
            private set
    }

    private var lastContentScanElapsed = 0L
    private var lastScreenCacheHash = 0
    private val ocrExecutor = Executors.newSingleThreadExecutor()

    private val latinRecognizer: TextRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        isConnected = true

        val app = applicationContext as? CodesV2Application
        if (app != null) {
            app.captureCoordinator.onExternalBrowserAutoFill = { code, mode ->
                triggerExternalBrowserFill(code, mode)
            }
            // Pre-warm ML Kit recognizer on connect
            runCatching { latinRecognizer }

            // Rebind notification listener if needed & ensure monitor foreground service stays alive
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                runCatching {
                    NotificationListenerService.requestRebind(
                        ComponentName(this, CodeNotificationListenerService::class.java)
                    )
                }
            }
            val settings = app.preferences.getSettingsSync()
            if (app.preferences.hasValidAccessSync() &&
                settings.monitoringEnabled &&
                settings.hasAnyAppEnabled()
            ) {
                CodeMonitorService.startSafely(this)
            }
        }
    }

    override fun onInterrupt() {
        // Keep binding intact; do not disableSelf().
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        isConnected = false
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val app = applicationContext as? CodesV2Application ?: return
        if (!app.preferences.hasValidAccessSync()) return

        val settings = app.preferences.getSettingsSync()
        if (!settings.monitoringEnabled || settings.isPaused) return

        val pkg = event.packageName?.toString() ?: return
        if (pkg !in settings.enabledPackages()) return

        val eventType = event.eventType
        if (eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            eventType != AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
        ) {
            return
        }

        // Fast path: check event.text directly before full tree scan
        val eventTexts = event.text
        if (!eventTexts.isNullOrEmpty()) {
            val fastCombined = eventTexts.joinToString("\n")
            val fastCodes = CodeExtractor.extract(fastCombined, settings.activeMode)
            if (fastCodes.isNotEmpty()) {
                app.captureCoordinator.onCodesDetected(
                    rawCodes = fastCodes,
                    sourceLabel = formatAppSource(pkg),
                    bypassBaselineAndCooldown = false
                )
            }
        }

        val nowElapsed = SystemClock.elapsedRealtime()
        if (eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            nowElapsed - lastContentScanElapsed < CONTENT_SCAN_COOLDOWN_MS
        ) {
            return
        }
        lastContentScanElapsed = nowElapsed

        val root = rootInActiveWindow ?: return
        val collectedText = StringBuilder(512)
        val visited = intArrayOf(0)
        traverseBottomUp(root, depth = 0, visited = visited, out = collectedText)

        val fullText = collectedText.toString()
        if (fullText.isBlank()) return

        // Include mode.ordinal in scan cache hash so switching modes never hits a stale hash
        val scanHash = 31 * settings.activeMode.ordinal + fullText.hashCode()
        if (scanHash == lastScreenCacheHash) return
        lastScreenCacheHash = scanHash

        val codes = CodeExtractor.extract(fullText, settings.activeMode)
        if (codes.isNotEmpty()) {
            app.captureCoordinator.onCodesDetected(
                rawCodes = codes,
                sourceLabel = formatAppSource(pkg),
                bypassBaselineAndCooldown = false
            )
        }
    }

    /**
     * Bottom-up traversal (childCount - 1 downTo 0) so newest chat messages are captured first.
     * Skips invisible deep recycled views (depth >= 3 && !node.isVisibleToUser).
     */
    private fun traverseBottomUp(
        node: AccessibilityNodeInfo?,
        depth: Int,
        visited: IntArray,
        out: StringBuilder
    ) {
        if (node == null || depth > MAX_TREE_DEPTH || visited[0] >= MAX_NODES_PER_SCAN) return
        if (depth >= 3 && !node.isVisibleToUser) return

        visited[0]++

        val count = node.childCount
        for (i in count - 1 downTo 0) {
            if (visited[0] >= MAX_NODES_PER_SCAN) break
            val child = runCatching { node.getChild(i) }.getOrNull()
            if (child != null) {
                traverseBottomUp(child, depth + 1, visited, out)
            }
        }

        val text = node.text?.toString()?.trim()
        if (!text.isNullOrEmpty()) {
            out.append(text).append('\n')
        }
        val desc = node.contentDescription?.toString()?.trim()
        if (!desc.isNullOrEmpty() && desc != text) {
            out.append(desc).append('\n')
        }
    }

    fun snapshotVisibleCodes(mode: CodeMode): List<String> {
        val text = collectAllWindowsText()
        if (text.isBlank()) return emptyList()
        return CodeExtractor.extract(text, mode)
    }

    fun findOverlayWebViewRoot(): AccessibilityNodeInfo? {
        val windowList = runCatching { windows }.getOrNull() ?: return null
        for (w in windowList) {
            val root = runCatching { w.root }.getOrNull() ?: continue
            if (root.packageName?.toString() == packageName &&
                w.type != AccessibilityWindowInfo.TYPE_APPLICATION
            ) {
                return root
            }
        }
        return null
    }

    private fun triggerExternalBrowserFill(code: String, mode: CodeMode) {
        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString() ?: return
        if (pkg !in NativeBrowserAutomator.EXTERNAL_BROWSER_PACKAGES) return

        NativeBrowserAutomator.automateExternalBrowser(
            service = this,
            root = root,
            code = code,
            mode = mode,
            onConfirmed = {
                val app = applicationContext as? CodesV2Application
                app?.captureCoordinator?.onBubbleFlashSuccess?.invoke()
            }
        )
    }

    /**
     * Double-tap Instant Screen OCR.
     * Uses takeScreenshot on Android 11+ -> ARGB_8888 -> downscale <= 960px -> ML Kit Latin OCR.
     * Falls back to scanning all windows text nodes on older Android or screenshot failure.
     */
    fun performInstantScreenOcr(onCompleted: (Boolean) -> Unit) {
        val app = applicationContext as? CodesV2Application
        if (app == null || !app.preferences.hasValidAccessSync()) {
            onCompleted(false)
            return
        }
        val settings = app.preferences.getSettingsSync()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    ocrExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            val hwBitmap = runCatching {
                                Bitmap.wrapHardwareBuffer(
                                    screenshot.hardwareBuffer,
                                    screenshot.colorSpace
                                )
                            }.getOrNull()

                            if (hwBitmap == null) {
                                runCatching { screenshot.hardwareBuffer.close() }
                                fallbackNodeOcr(app, settings.activeMode, onCompleted)
                                return
                            }

                            val softwareBitmap = runCatching {
                                hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                            }.getOrNull()
                            hwBitmap.recycle()
                            runCatching { screenshot.hardwareBuffer.close() }

                            if (softwareBitmap == null) {
                                fallbackNodeOcr(app, settings.activeMode, onCompleted)
                                return
                            }

                            val scaledBitmap = if (softwareBitmap.width > OCR_MAX_WIDTH) {
                                val targetH = (softwareBitmap.height * (OCR_MAX_WIDTH / softwareBitmap.width.toFloat()))
                                    .toInt().coerceAtLeast(1)
                                Bitmap.createScaledBitmap(softwareBitmap, OCR_MAX_WIDTH, targetH, true)
                                    .also { softwareBitmap.recycle() }
                            } else {
                                softwareBitmap
                            }

                            val inputImage = InputImage.fromBitmap(scaledBitmap, 0)
                            latinRecognizer.process(inputImage)
                                .addOnSuccessListener { visionText ->
                                    val combined = buildString {
                                        for (block in visionText.textBlocks) {
                                            append(block.text).append('\n')
                                        }
                                        append(visionText.text)
                                    }
                                    scaledBitmap.recycle()
                                    val codes = CodeExtractor.extract(combined, settings.activeMode)
                                    if (codes.isNotEmpty()) {
                                        app.captureCoordinator.onCodesDetected(
                                            rawCodes = codes,
                                            sourceLabel = "Instant OCR",
                                            bypassBaselineAndCooldown = true
                                        )
                                        onCompleted(true)
                                    } else {
                                        fallbackNodeOcr(app, settings.activeMode, onCompleted)
                                    }
                                }
                                .addOnFailureListener {
                                    scaledBitmap.recycle()
                                    fallbackNodeOcr(app, settings.activeMode, onCompleted)
                                }
                        }

                        override fun onFailure(errorCode: Int) {
                            fallbackNodeOcr(app, settings.activeMode, onCompleted)
                        }
                    }
                )
            }.onFailure {
                fallbackNodeOcr(app, settings.activeMode, onCompleted)
            }
        } else {
            fallbackNodeOcr(app, settings.activeMode, onCompleted)
        }
    }

    private fun fallbackNodeOcr(
        app: CodesV2Application,
        mode: CodeMode,
        onCompleted: (Boolean) -> Unit
    ) {
        val text = collectAllWindowsText()
        val codes = CodeExtractor.extract(text, mode)
        if (codes.isNotEmpty()) {
            app.captureCoordinator.onCodesDetected(
                rawCodes = codes,
                sourceLabel = "Screen Scan",
                bypassBaselineAndCooldown = true
            )
            onCompleted(true)
        } else {
            onCompleted(false)
        }
    }

    private fun collectAllWindowsText(): String {
        val sb = StringBuilder(512)
        val visited = intArrayOf(0)
        val windowList = runCatching { windows }.getOrNull()
        if (!windowList.isNullOrEmpty()) {
            for (win in windowList) {
                if (visited[0] >= MAX_NODES_PER_SCAN) break
                val r = runCatching { win.root }.getOrNull() ?: continue
                if (r.packageName?.toString() == packageName) continue
                traverseBottomUp(r, 0, visited, sb)
            }
        } else {
            traverseBottomUp(rootInActiveWindow, 0, visited, sb)
        }
        return sb.toString()
    }

    private fun formatAppSource(pkg: String): String = when (pkg) {
        "com.whatsapp" -> "WhatsApp"
        "com.whatsapp.w4b" -> "WA Business"
        "com.instagram.android" -> "Instagram"
        else -> "Screen"
    }
}
