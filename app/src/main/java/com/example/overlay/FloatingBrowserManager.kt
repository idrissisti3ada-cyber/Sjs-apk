package com.example.overlay

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.example.CodesV2Application
import com.example.automation.NativeBrowserAutomator
import com.example.engine.CodeExtractor
import com.example.engine.PageDistributionPlanner
import com.example.model.CodeMode
import com.example.model.FloatingTabUiState
import com.example.service.CodeAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class FloatingBrowserManager(private val context: Context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var nextPageId = 1
    private val windows = LinkedHashMap<Int, BrowserWindowHolder>()

    private val _tabsFlow = MutableStateFlow<List<FloatingTabUiState>>(emptyList())
    val tabsFlow: StateFlow<List<FloatingTabUiState>> = _tabsFlow.asStateFlow()

    inner class BrowserWindowHolder(
        val pageId: Int,
        var currentUrl: String,
        var pageTitle: String,
        var isMinimized: Boolean = false,
        var isConfirmed: Boolean = false,
        val rootContainer: FrameLayout,
        val bubbleView: TextView,
        val webView: WebView,
        val headerTitleView: TextView,
        val urlInput: EditText,
        val windowParams: WindowManager.LayoutParams,
        val bubbleParams: WindowManager.LayoutParams
    )

    fun openTab(url: String) {
        val pageId = nextPageId++
        val metrics = context.resources.displayMetrics
        val defaultW = (metrics.widthPixels * 0.84f).toInt().coerceAtLeast(dp(260))
        val defaultH = (metrics.heightPixels * 0.50f).toInt().coerceAtLeast(dp(280))
        val stagger = ((pageId - 1) % 5) * dp(18)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val winParams = WindowManager.LayoutParams(
            defaultW,
            defaultH,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = ((metrics.widthPixels - defaultW) / 2 + stagger).coerceIn(0, metrics.widthPixels - defaultW)
            y = (dp(56) + stagger).coerceIn(dp(24), metrics.heightPixels - defaultH - dp(24))
        }

        val bubbleSize = dp(48)
        val bubbleParams = WindowManager.LayoutParams(
            bubbleSize,
            bubbleSize,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = metrics.widthPixels - bubbleSize - dp(8)
            y = (dp(120) + ((pageId - 1) * dp(56))).coerceIn(dp(40), metrics.heightPixels - bubbleSize - dp(40))
        }

        val rootContainer = FrameLayout(context).apply {
            background = roundedRectDrawable("#0F172A", "#2B3648", dp(14), dp(1))
            elevation = dp(12).toFloat()
        }

        val mainColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        // Top Drag Header + Window Controls
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(6), dp(6))
            setBackgroundColor(Color.parseColor("#111827"))
        }

        val headerTitle = TextView(context).apply {
            text = formatHeaderTitle(pageId, url, "Tab", false)
            setTextColor(Color.parseColor("#F1F5F9"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val webView = createConfiguredWebView(pageId)
        val urlInput = EditText(context).apply {
            setText(url)
            setTextColor(Color.parseColor("#E2E8F0"))
            setHintTextColor(Color.parseColor("#64748B"))
            hint = "https://..."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_GO
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = roundedRectDrawable("#1A2334", "#2B3648", dp(8), dp(1))
            layoutParams = LinearLayout.LayoutParams(0, dp(32), 1f)
        }

        val bubbleView = TextView(context).apply {
            text = "W$pageId"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            background = ovalDrawable("#1E293B", "#38BDF8", dp(2))
            elevation = dp(10).toFloat()
            visibility = View.GONE
        }

        val holder = BrowserWindowHolder(
            pageId = pageId,
            currentUrl = url,
            pageTitle = "Tab",
            rootContainer = rootContainer,
            bubbleView = bubbleView,
            webView = webView,
            headerTitleView = headerTitle,
            urlInput = urlInput,
            windowParams = winParams,
            bubbleParams = bubbleParams
        )

        fun setWindowFocusable(focusable: Boolean) {
            if (holder.isMinimized) return
            val hasNotFocusable = (winParams.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0
            if (focusable && hasNotFocusable) {
                winParams.flags = winParams.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                runCatching { windowManager.updateViewLayout(rootContainer, winParams) }
            } else if (!focusable && !hasNotFocusable) {
                winParams.flags = winParams.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                runCatching { windowManager.updateViewLayout(rootContainer, winParams) }
            }
        }

        rootContainer.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_OUTSIDE -> setWindowFocusable(false)
                MotionEvent.ACTION_DOWN -> setWindowFocusable(true)
            }
            false
        }

        urlInput.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) setWindowFocusable(true)
        }
        urlInput.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_GO ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                val target = normalizeUrl(urlInput.text.toString())
                holder.isConfirmed = false
                holder.currentUrl = target
                webView.loadUrl(target)
                updateHolderHeader(holder)
                emitTabs()
                true
            } else {
                false
            }
        }

        headerRow.addView(headerTitle)
        headerRow.addView(createControlBtn("‹") { if (webView.canGoBack()) webView.goBack() })
        headerRow.addView(createControlBtn("↻") {
            holder.isConfirmed = false
            webView.reload()
            updateHolderHeader(holder)
            emitTabs()
        })
        headerRow.addView(createControlBtn("+") { openTab(holder.currentUrl) })
        headerRow.addView(createControlBtn("—") { minimizeTab(pageId) })
        headerRow.addView(createControlBtn("✕", "#F87171") { closeTab(pageId) })

        attachHeaderDragToMoveOrMinimize(headerTitle, holder)

        // URL + Quick-Launch Bar
        val urlBarRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(4), dp(6), dp(4))
            setBackgroundColor(Color.parseColor("#0B1120"))
        }
        urlBarRow.addView(urlInput)
        urlBarRow.addView(createQuickChip("shop2game", "#10B981") {
            val u = CodeMode.MYCODE_G7F.targetUrl
            holder.isConfirmed = false
            holder.currentUrl = u
            urlInput.setText(u)
            webView.loadUrl(u)
            updateHolderHeader(holder)
            emitTabs()
        })
        urlBarRow.addView(createQuickChip("reward.ff", "#38BDF8") {
            val u = CodeMode.GARENA_CODE.targetUrl
            holder.isConfirmed = false
            holder.currentUrl = u
            urlInput.setText(u)
            webView.loadUrl(u)
            updateHolderHeader(holder)
            emitTabs()
        })
        urlBarRow.addView(createQuickChip("Fill", "#F59E0B") {
            manualFillFromClipboard(holder, ::setWindowFocusable)
        })

        // WebView container
        val webContainer = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        webView.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
        webView.setOnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                setWindowFocusable(true)
            }
            false
        }
        webContainer.addView(webView)

        mainColumn.addView(headerRow)
        mainColumn.addView(urlBarRow)
        mainColumn.addView(webContainer)
        rootContainer.addView(mainColumn)

        // Bottom-right ◢ resize corner handle
        val resizeHandle = TextView(context).apply {
            text = "◢"
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(4), dp(4), dp(2))
        }
        val resizeLp = FrameLayout.LayoutParams(dp(28), dp(28), Gravity.BOTTOM or Gravity.END)
        attachResizeHandle(resizeHandle, holder)
        rootContainer.addView(resizeHandle, resizeLp)

        attachBubbleDragAndTap(bubbleView, holder)

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                super.onPageFinished(view, loadedUrl)
                if (!loadedUrl.isNullOrBlank()) {
                    holder.currentUrl = loadedUrl
                    urlInput.setText(loadedUrl)
                }
                updateHolderHeader(holder)
                emitTabs()
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView?, title: String?) {
                super.onReceivedTitle(view, title)
                if (!title.isNullOrBlank()) {
                    holder.pageTitle = title
                    updateHolderHeader(holder)
                    emitTabs()
                }
            }
        }

        windows[pageId] = holder
        runCatching {
            windowManager.addView(rootContainer, winParams)
            windowManager.addView(bubbleView, bubbleParams)
        }
        webView.loadUrl(normalizeUrl(url))
        emitTabs()
    }

    fun minimizeTab(pageId: Int) {
        val holder = windows[pageId] ?: return
        if (holder.isMinimized) return
        holder.isMinimized = true
        holder.rootContainer.visibility = View.GONE
        holder.bubbleView.visibility = View.VISIBLE
        updateHolderBubble(holder)
        emitTabs()
    }

    fun restoreTab(pageId: Int) {
        val holder = windows[pageId] ?: return
        if (holder.isMinimized) {
            holder.isMinimized = false
            holder.bubbleView.visibility = View.GONE
            holder.rootContainer.visibility = View.VISIBLE
        }
        bringToFront(holder)
        emitTabs()
    }

    fun closeTab(pageId: Int) {
        val holder = windows.remove(pageId) ?: return
        runCatching { windowManager.removeView(holder.rootContainer) }
        runCatching { windowManager.removeView(holder.bubbleView) }
        runCatching {
            holder.webView.stopLoading()
            holder.webView.destroy()
        }
        emitTabs()
    }

    fun closeAllTabs() {
        val ids = windows.keys.toList()
        ids.forEach { closeTab(it) }
    }

    fun manualFillTab(pageId: Int) {
        val holder = windows[pageId] ?: return
        manualFillFromClipboard(holder) { focusable ->
            if (!holder.isMinimized) {
                if (focusable) {
                    holder.windowParams.flags =
                        holder.windowParams.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                } else {
                    holder.windowParams.flags =
                        holder.windowParams.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                }
                runCatching { windowManager.updateViewLayout(holder.rootContainer, holder.windowParams) }
            }
        }
    }

    /**
     * Distributes incoming captured codes across matching open floating browser tabs
     * and runs the Zero-JS Native Auto-Paste + Blur + Confirm Click engine.
     */
    fun distributeAndAutoFill(codes: List<String>, mode: CodeMode): Int {
        if (codes.isEmpty() || windows.isEmpty()) return 0
        val app = context.applicationContext as? CodesV2Application ?: return 0

        val tabStates = windows.values.map {
            FloatingTabUiState(
                pageId = it.pageId,
                url = it.currentUrl,
                title = it.pageTitle,
                isMinimized = it.isMinimized,
                isConfirmed = it.isConfirmed
            )
        }

        var filledTabs = 0
        scope.launch {
            val lastPageId = app.preferences.getLastProcessedPageIdSnapshot()
            val plan = PageDistributionPlanner.planDistribution(
                codes = codes,
                tabs = tabStates,
                mode = mode,
                lastProcessedPageId = lastPageId
            )

            if (plan.assignments.isEmpty()) return@launch
            plan.nextLastProcessedPageId?.let { app.preferences.setLastProcessedPageId(it) }

            for (assignment in plan.assignments) {
                val holder = windows[assignment.pageId] ?: continue
                runNativeAutomationOnHolder(holder, assignment.code, mode)
            }
        }

        // Return immediate synchronous matching count for status display
        val matchingCount = tabStates.count { it.url.contains(mode.hostMatch, ignoreCase = true) }
        filledTabs = minOf(codes.size, matchingCount)
        return filledTabs
    }

    private fun runNativeAutomationOnHolder(
        holder: BrowserWindowHolder,
        code: String,
        mode: CodeMode
    ) {
        NativeBrowserAutomator.automateFloatingWebView(
            context = context,
            webView = holder.webView,
            code = code,
            mode = mode,
            requestWindowFocusable = { focusable ->
                if (!holder.isMinimized) {
                    if (focusable) {
                        holder.windowParams.flags =
                            holder.windowParams.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                    } else {
                        holder.windowParams.flags =
                            holder.windowParams.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    }
                    runCatching {
                        windowManager.updateViewLayout(holder.rootContainer, holder.windowParams)
                    }
                }
            },
            externalAccessibilityRootProvider = {
                CodeAccessibilityService.instance?.findOverlayWebViewRoot()
            },
            onConfirmed = {
                holder.isConfirmed = true
                updateHolderHeader(holder)
                updateHolderBubble(holder)
                emitTabs()
                val app = context.applicationContext as? CodesV2Application
                app?.captureCoordinator?.onBubbleFlashSuccess?.invoke()
            },
            onComplete = { /* done */ }
        )
    }

    private fun manualFillFromClipboard(
        holder: BrowserWindowHolder,
        setFocusable: (Boolean) -> Unit
    ) {
        setFocusable(true)
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        if (clipText.isBlank()) {
            setFocusable(false)
            return
        }

        val mode = if (holder.currentUrl.contains("ff.garena", ignoreCase = true)) {
            CodeMode.GARENA_CODE
        } else if (holder.currentUrl.contains("shop2game", ignoreCase = true)) {
            CodeMode.MYCODE_G7F
        } else {
            val app = context.applicationContext as? CodesV2Application
            app?.preferences?.getSettingsSync()?.activeMode ?: CodeMode.MYCODE_G7F
        }

        val extracted = CodeExtractor.extract(clipText, mode).firstOrNull() ?: clipText.trim()
        runNativeAutomationOnHolder(holder, extracted, mode)
    }

    private fun bringToFront(holder: BrowserWindowHolder) {
        if (holder.isMinimized) return
        runCatching {
            windowManager.removeView(holder.rootContainer)
            windowManager.addView(holder.rootContainer, holder.windowParams)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(pageId: Int): WebView {
        return WebView(context).apply {
            id = View.generateViewId()
            // Websites (shop2game / reward.ff.garena) require JS to render as normal web pages;
            // CodesV2 performs ZERO JavaScript injection for auto-paste, blur, or confirm click.
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            tag = "floating_webview_$pageId"
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachHeaderDragToMoveOrMinimize(
        dragTarget: View,
        holder: BrowserWindowHolder
    ) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var startX = 0
        var startY = 0
        var rawStartX = 0f
        var rawStartY = 0f
        var moved = false

        dragTarget.setOnTouchListener { _, ev ->
            val metrics = context.resources.displayMetrics
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = holder.windowParams.x
                    startY = holder.windowParams.y
                    rawStartX = ev.rawX
                    rawStartY = ev.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - rawStartX).toInt()
                    val dy = (ev.rawY - rawStartY).toInt()
                    if (!moved && (kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop)) {
                        moved = true
                    }
                    if (moved) {
                        holder.windowParams.x = (startX + dx).coerceIn(
                            -holder.windowParams.width / 2,
                            metrics.widthPixels - holder.windowParams.width / 2
                        )
                        holder.windowParams.y = (startY + dy).coerceIn(
                            dp(20),
                            metrics.heightPixels - dp(80)
                        )
                        runCatching {
                            windowManager.updateViewLayout(holder.rootContainer, holder.windowParams)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        val edgeSnapThreshold = dp(24)
                        val nearLeftEdge = ev.rawX <= edgeSnapThreshold
                        val nearRightEdge = ev.rawX >= metrics.widthPixels - edgeSnapThreshold
                        if (nearLeftEdge || nearRightEdge) {
                            holder.bubbleParams.x = if (nearLeftEdge) {
                                dp(8)
                            } else {
                                metrics.widthPixels - holder.bubbleParams.width - dp(8)
                            }
                            holder.bubbleParams.y = holder.windowParams.y.coerceIn(
                                dp(32),
                                metrics.heightPixels - holder.bubbleParams.height - dp(32)
                            )
                            runCatching {
                                windowManager.updateViewLayout(holder.bubbleView, holder.bubbleParams)
                            }
                            minimizeTab(holder.pageId)
                        }
                    }
                    true
                }
                else -> false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachResizeHandle(handle: View, holder: BrowserWindowHolder) {
        var startW = 0
        var startH = 0
        var rawStartX = 0f
        var rawStartY = 0f

        handle.setOnTouchListener { _, ev ->
            val metrics = context.resources.displayMetrics
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startW = holder.windowParams.width
                    startH = holder.windowParams.height
                    rawStartX = ev.rawX
                    rawStartY = ev.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dw = (ev.rawX - rawStartX).toInt()
                    val dh = (ev.rawY - rawStartY).toInt()
                    holder.windowParams.width = (startW + dw).coerceIn(dp(230), metrics.widthPixels - dp(16))
                    holder.windowParams.height = (startH + dh).coerceIn(dp(220), metrics.heightPixels - dp(48))
                    runCatching {
                        windowManager.updateViewLayout(holder.rootContainer, holder.windowParams)
                    }
                    true
                }
                else -> true
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachBubbleDragAndTap(bubble: TextView, holder: BrowserWindowHolder) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var startX = 0
        var startY = 0
        var rawStartX = 0f
        var rawStartY = 0f
        var moved = false

        bubble.setOnTouchListener { _, ev ->
            val metrics = context.resources.displayMetrics
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = holder.bubbleParams.x
                    startY = holder.bubbleParams.y
                    rawStartX = ev.rawX
                    rawStartY = ev.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - rawStartX).toInt()
                    val dy = (ev.rawY - rawStartY).toInt()
                    if (!moved && (kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop)) {
                        moved = true
                    }
                    if (moved) {
                        holder.bubbleParams.x = (startX + dx).coerceIn(0, metrics.widthPixels - holder.bubbleParams.width)
                        holder.bubbleParams.y = (startY + dy).coerceIn(dp(24), metrics.heightPixels - holder.bubbleParams.height - dp(24))
                        runCatching { windowManager.updateViewLayout(bubble, holder.bubbleParams) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        restoreTab(holder.pageId)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun createControlBtn(
        label: String,
        textColorHex: String = "#CBD5E1",
        onClick: () -> Unit
    ): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(Color.parseColor(textColorHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(7), dp(3), dp(7), dp(3))
            minimumWidth = dp(28)
            minimumHeight = dp(28)
            setOnClickListener { onClick() }
        }
    }

    private fun createQuickChip(label: String, accentHex: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(Color.parseColor(accentHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(7), dp(4), dp(7), dp(4))
            background = roundedRectDrawable("#1A2334", accentHex, dp(6), dp(1))
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(28)
            ).apply {
                marginStart = dp(4)
            }
            layoutParams = lp
            setOnClickListener { onClick() }
        }
    }

    private fun updateHolderHeader(holder: BrowserWindowHolder) {
        holder.headerTitleView.text = formatHeaderTitle(
            holder.pageId,
            holder.currentUrl,
            holder.pageTitle,
            holder.isConfirmed
        )
    }

    private fun updateHolderBubble(holder: BrowserWindowHolder) {
        holder.bubbleView.text = if (holder.isConfirmed) "W${holder.pageId}✅" else "W${holder.pageId}"
        holder.bubbleView.background = if (holder.isConfirmed) {
            ovalDrawable("#10B981", "#A7F3D0", dp(2))
        } else {
            ovalDrawable("#1E293B", "#38BDF8", dp(2))
        }
    }

    private fun formatHeaderTitle(
        pageId: Int,
        url: String,
        title: String,
        confirmed: Boolean
    ): String {
        val host = runCatching { Uri.parse(url).host.orEmpty() }.getOrDefault("").ifBlank { "web" }
        val cleanTitle = title.take(14)
        val suffix = if (confirmed) " ✅" else ""
        return "$cleanTitle #$pageId • $host$suffix"
    }

    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return CodeMode.MYCODE_G7F.targetUrl
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    private fun emitTabs() {
        _tabsFlow.value = windows.values.map {
            FloatingTabUiState(
                pageId = it.pageId,
                url = it.currentUrl,
                title = it.pageTitle,
                isMinimized = it.isMinimized,
                isConfirmed = it.isConfirmed
            )
        }
    }

    private fun roundedRectDrawable(
        fillHex: String,
        strokeHex: String,
        radiusPx: Int,
        strokePx: Int
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx.toFloat()
            setColor(Color.parseColor(fillHex))
            setStroke(strokePx, Color.parseColor(strokeHex))
        }
    }

    private fun ovalDrawable(fillHex: String, strokeHex: String, strokePx: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(fillHex))
            setStroke(strokePx, Color.parseColor(strokeHex))
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()
}
