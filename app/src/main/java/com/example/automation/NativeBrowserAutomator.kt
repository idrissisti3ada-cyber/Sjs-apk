package com.example.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.webkit.WebView
import com.example.model.CodeMode

/**
 * Zero-JavaScript Native Android Auto-Paste, Blur & Confirm Click Engine.
 * Uses Android AccessibilityNodeProvider / AccessibilityNodeInfo + native MotionEvent / KeyEvent /
 * Accessibility GestureDescription without any evaluateJavascript or JavascriptInterface calls.
 */
object NativeBrowserAutomator {

    private val mainHandler = Handler(Looper.getMainLooper())

    private val CONFIRM_RETRY_DELAYS_MS = longArrayOf(25L, 30L, 90L, 170L, 280L, 450L)
    private val EXTERNAL_CONFIRM_RETRY_DELAYS_MS = longArrayOf(30L, 40L, 70L, 110L, 160L)

    private val URL_BAR_ID_HINTS = listOf(
        "url_bar", "omnibox", "location_bar", "address", "search_box",
        "mozac_browser_toolbar_url_view", "toolbar_url", "url_field"
    )

    private val CONFIRM_KEYWORDS = listOf("confirm", "confirmer", "تأكيد")
    private val UNSAFE_BLUR_KEYWORDS = listOf(
        "confirm", "confirmer", "تأكيد", "login", "log in", "logout", "log out",
        "sign in", "sign out", "submit", "redeem", "buy", "pay", "cancel", "close"
    )

    val EXTERNAL_BROWSER_PACKAGES = setOf(
        "com.android.chrome",
        "com.lemurbrowser.exts",
        "com.brave.browser",
        "com.microsoft.emmx",
        "org.mozilla.firefox",
        "com.sec.android.app.sbrowser",
        "com.opera.browser"
    )

    /**
     * Native Zero-JS Fill + Blur + Confirm Click inside an in-app Floating WebView.
     */
    fun automateFloatingWebView(
        context: Context,
        webView: WebView,
        code: String,
        mode: CodeMode,
        requestWindowFocusable: (Boolean) -> Unit,
        externalAccessibilityRootProvider: (() -> AccessibilityNodeInfo?)?,
        onConfirmed: () -> Unit,
        onComplete: (Boolean) -> Unit
    ) {
        mainHandler.post {
            val root = getWebViewRootNode(webView, externalAccessibilityRootProvider)
            if (root == null) {
                onComplete(false)
                return@post
            }

            val allNodes = collectVisibleNodes(root, maxNodes = 600)
            val inputs = findEditableInputs(allNodes)
            if (inputs.isEmpty()) {
                onComplete(false)
                return@post
            }

            requestWindowFocusable(true)
            webView.requestFocus()

            val filledOk = fillInputsInWebView(context, webView, inputs, code, mode)
            if (!filledOk) {
                requestWindowFocusable(false)
                onComplete(false)
                return@post
            }

            // Blur input and tap a safe non-interactive element natively
            blurWebViewInputs(webView, inputs, allNodes)

            // Retry Confirm click natively without JavaScript
            attemptWebViewConfirmWithRetries(
                webView = webView,
                externalAccessibilityRootProvider = externalAccessibilityRootProvider,
                attemptIndex = 0,
                onConfirmed = {
                    requestWindowFocusable(false)
                    onConfirmed()
                    onComplete(true)
                },
                onExhausted = {
                    requestWindowFocusable(false)
                    onComplete(true)
                }
            )
        }
    }

    private fun getWebViewRootNode(
        webView: WebView,
        externalRootProvider: (() -> AccessibilityNodeInfo?)?
    ): AccessibilityNodeInfo? {
        val providerNode = runCatching {
            webView.accessibilityNodeProvider?.createAccessibilityNodeInfo(
                AccessibilityNodeProvider.HOST_VIEW_ID
            )
        }.getOrNull()
        if (providerNode != null) return providerNode
        return externalRootProvider?.invoke()
    }

    private fun fillInputsInWebView(
        context: Context,
        webView: WebView,
        inputs: List<AccessibilityNodeInfo>,
        code: String,
        mode: CodeMode
    ): Boolean {
        val assignments = resolveInputAssignments(inputs, code, mode)
        if (assignments.isEmpty()) return false

        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        var anyFilled = false

        for ((inputNode, chunk) in assignments) {
            inputNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            tapNodeInsideWebView(webView, inputNode)

            val existingLen = inputNode.text?.length ?: 0
            if (existingLen > 0) {
                val clearArgs = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
                }
                inputNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, clearArgs)
            }

            val setArgs = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, chunk)
            }
            var filled = inputNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setArgs)

            runCatching { inputNode.refresh() }
            val currentText = inputNode.text?.toString().orEmpty()
            if (!filled || (!currentText.contains(chunk, ignoreCase = true) && currentText != chunk)) {
                val pasted = runCatching {
                    cm?.setPrimaryClip(ClipData.newPlainText("chunk", chunk))
                    inputNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                }.getOrDefault(false)

                if (!pasted) {
                    dispatchNativeKeys(webView, chunk)
                }
                filled = true
            }
            if (filled) anyFilled = true
        }
        return anyFilled
    }

    private fun dispatchNativeKeys(webView: WebView, text: String) {
        val kcm = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
        val events = kcm.getEvents(text.toCharArray())
        if (events != null) {
            for (ev in events) {
                webView.dispatchKeyEvent(ev)
            }
        } else {
            val downTime = SystemClock.uptimeMillis()
            val multipleEvent = KeyEvent(downTime, text, 0, 0)
            webView.dispatchKeyEvent(multipleEvent)
        }
    }

    private fun blurWebViewInputs(
        webView: WebView,
        inputs: List<AccessibilityNodeInfo>,
        allNodes: List<AccessibilityNodeInfo>
    ) {
        for (input in inputs) {
            input.performAction(AccessibilityNodeInfo.ACTION_CLEAR_FOCUS)
        }
        webView.clearFocus()

        val safeNode = findSafeNonInteractiveNode(allNodes, inputs)
        if (safeNode != null) {
            tapNodeInsideWebView(webView, safeNode)
            safeNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } else {
            tapWebViewPoint(webView, 12f, 12f)
        }
    }

    private fun attemptWebViewConfirmWithRetries(
        webView: WebView,
        externalAccessibilityRootProvider: (() -> AccessibilityNodeInfo?)?,
        attemptIndex: Int,
        onConfirmed: () -> Unit,
        onExhausted: () -> Unit
    ) {
        val root = getWebViewRootNode(webView, externalAccessibilityRootProvider)
        if (root != null) {
            val nodes = collectVisibleNodes(root, maxNodes = 600)
            val confirmTarget = findConfirmTarget(nodes)
            if (confirmTarget != null) {
                val clickableAncestor = findClickableAncestor(confirmTarget, maxLevels = 3)
                clickableAncestor?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                confirmTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                tapNodeInsideWebView(webView, clickableAncestor ?: confirmTarget)
                onConfirmed()
                return
            }
        }

        if (attemptIndex < CONFIRM_RETRY_DELAYS_MS.size) {
            val delayMs = CONFIRM_RETRY_DELAYS_MS[attemptIndex]
            mainHandler.postDelayed({
                attemptWebViewConfirmWithRetries(
                    webView = webView,
                    externalAccessibilityRootProvider = externalAccessibilityRootProvider,
                    attemptIndex = attemptIndex + 1,
                    onConfirmed = onConfirmed,
                    onExhausted = onExhausted
                )
            }, delayMs)
        } else {
            onExhausted()
        }
    }

    /**
     * Native Zero-JS Fill + Blur + Confirm Click inside External Browsers via AccessibilityService.
     */
    fun automateExternalBrowser(
        service: AccessibilityService,
        root: AccessibilityNodeInfo,
        code: String,
        mode: CodeMode,
        onConfirmed: () -> Unit
    ): Boolean {
        val allNodes = collectVisibleNodes(root, maxNodes = 900)
        if (!isMatchingRedeemPage(allNodes, mode)) {
            return false
        }

        val inputs = findEditableInputs(allNodes)
        if (inputs.isEmpty()) return false

        val assignments = resolveInputAssignments(inputs, code, mode)
        if (assignments.isEmpty()) return false

        val cm = service.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        var filledAny = false
        for ((inputNode, chunk) in assignments) {
            inputNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, chunk)
            }
            var ok = inputNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (!ok) {
                runCatching {
                    cm?.setPrimaryClip(ClipData.newPlainText("code", chunk))
                }
                ok = inputNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            }
            if (ok) filledAny = true
            inputNode.performAction(AccessibilityNodeInfo.ACTION_CLEAR_FOCUS)
        }

        if (!filledAny) return false

        val safeNode = findSafeNonInteractiveNode(allNodes, inputs)
        safeNode?.performAction(AccessibilityNodeInfo.ACTION_CLICK)

        attemptExternalConfirmWithRetries(
            service = service,
            attemptIndex = 0,
            onConfirmed = onConfirmed
        )
        return true
    }

    private fun attemptExternalConfirmWithRetries(
        service: AccessibilityService,
        attemptIndex: Int,
        onConfirmed: () -> Unit
    ) {
        val root = service.rootInActiveWindow
        if (root != null) {
            val nodes = collectVisibleNodes(root, maxNodes = 800)
            val confirmTarget = findConfirmTarget(nodes)
            if (confirmTarget != null) {
                val clickableAncestor = findClickableAncestor(confirmTarget, maxLevels = 3)
                val clicked = if (clickableAncestor != null) {
                    clickableAncestor.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } else {
                    confirmTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }
                if (!clicked) {
                    dispatchAccessibilityTap(service, clickableAncestor ?: confirmTarget)
                }
                onConfirmed()
                return
            }
        }

        if (attemptIndex < EXTERNAL_CONFIRM_RETRY_DELAYS_MS.size) {
            val delayMs = EXTERNAL_CONFIRM_RETRY_DELAYS_MS[attemptIndex]
            mainHandler.postDelayed({
                attemptExternalConfirmWithRetries(service, attemptIndex + 1, onConfirmed)
            }, delayMs)
        }
    }

    private fun dispatchAccessibilityTap(service: AccessibilityService, node: AccessibilityNodeInfo) {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        if (bounds.isEmpty || bounds.centerX() <= 0 || bounds.centerY() <= 0) return

        val path = Path().apply {
            moveTo(bounds.centerX().toFloat(), bounds.centerY().toFloat())
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 18L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        runCatching { service.dispatchGesture(gesture, null, null) }
    }

    private fun tapNodeInsideWebView(webView: WebView, node: AccessibilityNodeInfo) {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        if (bounds.isEmpty) return

        val loc = IntArray(2)
        webView.getLocationOnScreen(loc)
        val localX = (bounds.centerX() - loc[0]).toFloat().coerceIn(2f, (webView.width - 2).coerceAtLeast(2).toFloat())
        val localY = (bounds.centerY() - loc[1]).toFloat().coerceIn(2f, (webView.height - 2).coerceAtLeast(2).toFloat())
        tapWebViewPoint(webView, localX, localY)
    }

    private fun tapWebViewPoint(webView: WebView, x: Float, y: Float) {
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(downTime, downTime + 12L, MotionEvent.ACTION_UP, x, y, 0)
        webView.dispatchTouchEvent(down)
        webView.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
    }

    private fun isMatchingRedeemPage(nodes: List<AccessibilityNodeInfo>, mode: CodeMode): Boolean {
        val expectedHost = mode.hostMatch
        for (node in nodes) {
            val text = node.text?.toString().orEmpty()
            val desc = node.contentDescription?.toString().orEmpty()
            if (text.contains(expectedHost, ignoreCase = true) ||
                desc.contains(expectedHost, ignoreCase = true)
            ) {
                return true
            }
        }
        return false
    }

    private fun findEditableInputs(nodes: List<AccessibilityNodeInfo>): List<AccessibilityNodeInfo> {
        return nodes.filter { node ->
            if (!node.isVisibleToUser || !node.isEnabled) return@filter false
            val isEdit = node.isEditable ||
                node.className?.toString()?.contains("EditText", ignoreCase = true) == true
            if (!isEdit) return@filter false

            val resId = node.viewIdResourceName.orEmpty().lowercase()
            val hint = node.hintText?.toString().orEmpty().lowercase()
            if (URL_BAR_ID_HINTS.any { resId.contains(it) }) return@filter false
            if (hint.contains("search or type url") || hint.contains("search or enter address")) {
                return@filter false
            }
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            bounds.width() > 8 && bounds.height() > 8
        }
    }

    private fun resolveInputAssignments(
        inputs: List<AccessibilityNodeInfo>,
        code: String,
        mode: CodeMode
    ): List<Pair<AccessibilityNodeInfo, String>> {
        if (inputs.isEmpty()) return emptyList()

        if (mode == CodeMode.GARENA_CODE && code.length == 12) {
            val fourCharInputs = inputs.filter { it.maxTextLength == 4 }
            if (fourCharInputs.size >= 3) {
                return listOf(
                    fourCharInputs[0] to code.substring(0, 4),
                    fourCharInputs[1] to code.substring(4, 8),
                    fourCharInputs[2] to code.substring(8, 12)
                )
            }
            if (inputs.size == 3) {
                return listOf(
                    inputs[0] to code.substring(0, 4),
                    inputs[1] to code.substring(4, 8),
                    inputs[2] to code.substring(8, 12)
                )
            }
        }

        val preferred = inputs.firstOrNull { node ->
            val hint = node.hintText?.toString().orEmpty().lowercase()
            val desc = node.contentDescription?.toString().orEmpty().lowercase()
            val id = node.viewIdResourceName.orEmpty().lowercase()
            hint.contains("code") || hint.contains("pin") || hint.contains("voucher") ||
                desc.contains("code") || id.contains("code") || id.contains("redeem")
        } ?: inputs.first()

        return listOf(preferred to code)
    }

    private fun findSafeNonInteractiveNode(
        nodes: List<AccessibilityNodeInfo>,
        inputs: List<AccessibilityNodeInfo>
    ): AccessibilityNodeInfo? {
        val inputSet = inputs.toHashSet()
        return nodes.firstOrNull { node ->
            if (!node.isVisibleToUser || node in inputSet || node.isEditable) return@firstOrNull false
            if (node.isClickable) return@firstOrNull false
            val text = node.text?.toString()?.trim().orEmpty()
            if (text.length < 3) return@firstOrNull false
            val lower = text.lowercase()
            UNSAFE_BLUR_KEYWORDS.none { lower.contains(it) }
        }
    }

    private fun findConfirmTarget(nodes: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        var fallbackCustomMatch: AccessibilityNodeInfo? = null
        for (node in nodes) {
            if (!node.isVisibleToUser || !node.isEnabled) continue
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            if (bounds.width() <= 4 || bounds.height() <= 4) continue

            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val resId = node.viewIdResourceName.orEmpty()
            val hint = node.hintText?.toString().orEmpty()

            val matches = CONFIRM_KEYWORDS.any { kw ->
                text.equals(kw, ignoreCase = true) ||
                    text.contains(kw, ignoreCase = true) ||
                    desc.contains(kw, ignoreCase = true) ||
                    resId.contains(kw, ignoreCase = true) ||
                    hint.contains(kw, ignoreCase = true)
            }
            if (!matches) continue

            val cls = node.className?.toString().orEmpty()
            val isExplicitButton = cls.contains("Button", ignoreCase = true) || node.isClickable
            if (isExplicitButton) {
                return node
            }
            if (fallbackCustomMatch == null) {
                fallbackCustomMatch = node
            }
        }
        return fallbackCustomMatch
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo, maxLevels: Int): AccessibilityNodeInfo? {
        if (node.isClickable && node.isEnabled) return node
        var current: AccessibilityNodeInfo? = node.parent
        var depth = 0
        while (current != null && depth < maxLevels) {
            if (current.isClickable && current.isEnabled && current.isVisibleToUser) {
                return current
            }
            current = current.parent
            depth++
        }
        return null
    }

    private fun collectVisibleNodes(
        root: AccessibilityNodeInfo,
        maxNodes: Int
    ): List<AccessibilityNodeInfo> {
        val result = ArrayList<AccessibilityNodeInfo>(64)
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty() && result.size < maxNodes) {
            val node = queue.removeFirst()
            if (!node.isVisibleToUser) continue
            result.add(node)
            val count = node.childCount
            for (i in 0 until count) {
                val child = node.getChild(i)
                if (child != null) queue.add(child)
            }
        }
        return result
    }
}
