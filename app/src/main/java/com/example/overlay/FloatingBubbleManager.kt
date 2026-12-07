package com.example.overlay

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import com.example.model.CodeMode

class FloatingBubbleManager(
    private val context: Context,
    private val onSingleTapTogglePause: () -> Unit,
    private val onDoubleTapInstantOcr: () -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var containerView: FrameLayout? = null
    private var labelView: TextView? = null
    private var params: WindowManager.LayoutParams? = null

    private var isShowing = false
    private var currentMode = CodeMode.MYCODE_G7F
    private var isPaused = false
    private var isSuccessFlashing = false
    private var isOcrFlashing = false

    private var pendingTapRunnable: Runnable? = null
    private var lastTapUpTime = 0L

    private var activeFocusListener: ViewTreeObserver.OnWindowFocusChangeListener? = null
    private var activeFocusTimeoutRunnable: Runnable? = null

    private val sizePx = dp(52)
    private val edgeMarginPx = dp(8)
    private val tapWindowMs = 220L

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        if (isShowing) return
        val screenWidth = context.resources.displayMetrics.widthPixels
        val screenHeight = context.resources.displayMetrics.heightPixels

        val container = FrameLayout(context).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            elevation = dp(10).toFloat()
        }

        val textView = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            text = "G7F"
        }
        container.addView(
            textView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val lp = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenWidth - sizePx - edgeMarginPx
            y = (screenHeight * 0.36f).toInt()
        }

        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var startX = 0
        var startY = 0
        var touchStartRawX = 0f
        var touchStartRawY = 0f
        var moved = false

        container.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x
                    startY = lp.y
                    touchStartRawX = event.rawX
                    touchStartRawY = event.rawY
                    moved = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchStartRawX).toInt()
                    val dy = (event.rawY - touchStartRawY).toInt()
                    if (!moved && (kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop)) {
                        moved = true
                    }
                    if (moved) {
                        val metrics = context.resources.displayMetrics
                        lp.x = (startX + dx).coerceIn(0, metrics.widthPixels - sizePx)
                        lp.y = (startY + dy).coerceIn(dp(24), metrics.heightPixels - sizePx - dp(24))
                        runCatching { windowManager.updateViewLayout(container, lp) }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        snapToNearestEdge(container, lp)
                    } else {
                        handleTap()
                    }
                    true
                }

                else -> false
            }
        }

        runCatching {
            windowManager.addView(container, lp)
            containerView = container
            labelView = textView
            params = lp
            isShowing = true
            refreshAppearance()
        }
    }

    fun hide() {
        cancelPendingFocusSync()
        pendingTapRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingTapRunnable = null
        val view = containerView
        if (isShowing && view != null) {
            runCatching { windowManager.removeView(view) }
        }
        containerView = null
        labelView = null
        params = null
        isShowing = false
    }

    fun updateState(mode: CodeMode, paused: Boolean) {
        currentMode = mode
        isPaused = paused
        mainHandler.post { refreshAppearance() }
    }

    fun flashSuccess() {
        mainHandler.post {
            isSuccessFlashing = true
            isOcrFlashing = false
            refreshAppearance()
            mainHandler.postDelayed({
                isSuccessFlashing = false
                refreshAppearance()
            }, 1200L)
        }
    }

    fun flashOcrScanning() {
        mainHandler.post {
            isOcrFlashing = true
            refreshAppearance()
            mainHandler.postDelayed({
                isOcrFlashing = false
                refreshAppearance()
            }, 850L)
        }
    }

    /**
     * Android 10+ Background Clipboard Focus Sync:
     * Briefly clears FLAG_NOT_FOCUSABLE, requests window focus, writes PrimaryClip once focused
     * (or on 75ms timeout fallback), then restores FLAG_NOT_FOCUSABLE cleanly.
     */
    fun copyViaOverlayFocus(text: String, onDone: (Boolean) -> Unit) {
        mainHandler.post {
            val view = containerView
            val lp = params
            if (!isShowing || view == null || lp == null) {
                onDone(false)
                return@post
            }

            cancelPendingFocusSync()
            var completed = false

            fun writeAndRestore() {
                if (completed) return
                completed = true
                cancelPendingFocusSync()

                val success = runCatching {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("code", text))
                    true
                }.getOrDefault(false)

                mainHandler.post {
                    val currentView = containerView
                    val currentLp = params
                    if (isShowing && currentView != null && currentLp != null) {
                        currentLp.flags = currentLp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        runCatching { windowManager.updateViewLayout(currentView, currentLp) }
                    }
                    onDone(success)
                }
            }

            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            runCatching { windowManager.updateViewLayout(view, lp) }
            view.requestFocus()

            val listener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
                if (hasFocus) {
                    writeAndRestore()
                }
            }
            activeFocusListener = listener
            view.viewTreeObserver.addOnWindowFocusChangeListener(listener)

            val timeoutRunnable = Runnable { writeAndRestore() }
            activeFocusTimeoutRunnable = timeoutRunnable
            mainHandler.postDelayed(timeoutRunnable, 75L)
        }
    }

    private fun cancelPendingFocusSync() {
        activeFocusTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        activeFocusTimeoutRunnable = null
        val listener = activeFocusListener
        val view = containerView
        if (listener != null && view != null && view.viewTreeObserver.isAlive) {
            runCatching { view.viewTreeObserver.removeOnWindowFocusChangeListener(listener) }
        }
        activeFocusListener = null
    }

    private fun handleTap() {
        val now = System.currentTimeMillis()
        val pending = pendingTapRunnable
        if (pending != null && now - lastTapUpTime <= tapWindowMs) {
            mainHandler.removeCallbacks(pending)
            pendingTapRunnable = null
            lastTapUpTime = 0L
            flashOcrScanning()
            onDoubleTapInstantOcr()
        } else {
            lastTapUpTime = now
            val singleRunnable = Runnable {
                pendingTapRunnable = null
                onSingleTapTogglePause()
            }
            pendingTapRunnable = singleRunnable
            mainHandler.postDelayed(singleRunnable, tapWindowMs)
        }
    }

    private fun snapToNearestEdge(view: View, lp: WindowManager.LayoutParams) {
        val screenWidth = context.resources.displayMetrics.widthPixels
        val centerX = lp.x + sizePx / 2
        val targetX = if (centerX < screenWidth / 2) {
            edgeMarginPx
        } else {
            screenWidth - sizePx - edgeMarginPx
        }

        ValueAnimator.ofInt(lp.x, targetX).apply {
            duration = 160L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                lp.x = anim.animatedValue as Int
                if (isShowing) {
                    runCatching { windowManager.updateViewLayout(view, lp) }
                }
            }
            start()
        }
    }

    private fun refreshAppearance() {
        val container = containerView ?: return
        val tv = labelView ?: return

        val bgColor = when {
            isSuccessFlashing -> Color.parseColor("#10B981")
            isPaused -> Color.parseColor("#475569")
            currentMode == CodeMode.MYCODE_G7F -> Color.parseColor("#10B981")
            else -> Color.parseColor("#38BDF8")
        }

        val strokeColor = when {
            isOcrFlashing -> Color.parseColor("#FBBF24")
            isPaused -> Color.parseColor("#94A3B8")
            else -> Color.parseColor("#E2E8F0")
        }

        val drawable = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(bgColor)
            setStroke(dp(2), strokeColor)
        }
        container.background = drawable

        tv.text = when {
            isSuccessFlashing -> "✅"
            isOcrFlashing -> "OCR"
            isPaused -> "❚❚"
            currentMode == CodeMode.MYCODE_G7F -> "G7F"
            else -> "FF"
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()
}
