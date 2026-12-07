package com.example.blocker

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.example.domain.KrishnaSmaranamCatalog

/**
 * Rock-solid, flicker-free TYPE_ACCESSIBILITY_OVERLAY fallback shield.
 *
 * When already visible, subsequent showShield() calls update the existing views
 * in-place instead of removing and re-adding the WindowManager view — completely
 * eliminating flickering on OEM floating/mini-window retries.
 */
class FreedomOverlayManager(
    private val context: Context,
    private val useAccessibilityOverlay: Boolean = true
) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var activeView: View? = null
    private var titleViewRef: TextView? = null
    private var subtitleViewRef: TextView? = null
    private var actionButtonRef: Button? = null
    private var removeRunnable: Runnable? = null

    private var inspectionVeilView: View? = null
    private var veilAutoRemoveRunnable: Runnable? = null

    val isVisible: Boolean
        get() = activeView != null

    val isInspectionVeilVisible: Boolean
        get() = inspectionVeilView != null

    fun showShield(
        title: String,
        subtitle: String,
        persistent: Boolean = false,
        onDismissAction: (() -> Unit)? = null
    ) {
        showInstantShield(
            title = title,
            subtitle = subtitle,
            durationMs = if (persistent) 0L else 950L,
            onDismissAction = onDismissAction
        )
    }

    fun showInstantShield(
        title: String,
        subtitle: String,
        durationMs: Long = 950L,
        onDismissAction: (() -> Unit)? = null
    ) {
        if (!useAccessibilityOverlay && !Settings.canDrawOverlays(context)) return

        mainHandler.post {
            val reminder = KrishnaSmaranamCatalog.nextActiveServiceReminder()

            // Update existing overlay in-place to guarantee ZERO flicker
            val existing = activeView
            if (existing != null && existing.isAttachedToWindow) {
                titleViewRef?.text = reminder
                subtitleViewRef?.text = if (subtitle.isNotBlank()) "$title · $subtitle" else title
                actionButtonRef?.apply {
                    visibility = if (onDismissAction != null) View.VISIBLE else View.GONE
                    setOnClickListener {
                        removeOverlayInternal()
                        onDismissAction?.invoke()
                    }
                }
                scheduleAutoRemove(durationMs)
                return@post
            }

            removeOverlayInternal()

            val density = context.resources.displayMetrics.density
            fun dp(value: Int): Int = (value * density).toInt()

            val container = FrameLayout(context).apply {
                setBackgroundColor(Color.parseColor("#FA0B1C33"))
            }
            val column = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(28), dp(28), dp(28), dp(28))
            }
            val badgeView = TextView(context).apply {
                text = "SMARANAM · KRISHNA-SMARANAM"
                setTextColor(Color.parseColor("#E2BE74"))
                textSize = 11.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                letterSpacing = 0.14f
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, dp(14))
            }
            val titleView = TextView(context).apply {
                text = reminder
                setTextColor(Color.parseColor("#FAF4E8"))
                textSize = 20f
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                gravity = Gravity.CENTER
                setLineSpacing(dp(4).toFloat(), 1f)
            }
            val subView = TextView(context).apply {
                text = if (subtitle.isNotBlank()) "$title · $subtitle" else title
                setTextColor(Color.parseColor("#B5C8DC"))
                textSize = 13.5f
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, dp(22))
            }
            val mantraBoxBg = GradientDrawable().apply {
                setColor(Color.parseColor("#162B47"))
                setStroke(dp(1), Color.parseColor("#88E2BE74"))
                cornerRadius = dp(18).toFloat()
            }
            val mantraView = TextView(context).apply {
                text = KrishnaSmaranamCatalog.MAHAMANTRA_TEXT
                setTextColor(Color.parseColor("#FAF4E8"))
                textSize = 16.5f
                typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
                gravity = Gravity.CENTER
                setLineSpacing(dp(6).toFloat(), 1f)
                background = mantraBoxBg
                setPadding(dp(20), dp(16), dp(20), dp(16))
            }
            val pillBg = GradientDrawable().apply {
                setColor(Color.parseColor("#3BB69E"))
                cornerRadius = dp(28).toFloat()
            }
            val homeBtn = Button(context).apply {
                text = "Return to My Duty"
                isAllCaps = false
                setTextColor(Color.parseColor("#061B1A"))
                textSize = 15f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                background = pillBg
                setPadding(dp(32), dp(14), dp(32), dp(14))
                visibility = if (onDismissAction != null) View.VISIBLE else View.GONE
                setOnClickListener {
                    removeOverlayInternal()
                    onDismissAction?.invoke()
                }
            }

            column.addView(badgeView)
            column.addView(titleView)
            column.addView(subView)
            column.addView(
                mantraView,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(24)
                }
            )
            column.addView(
                homeBtn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = dp(12)
                    marginEnd = dp(12)
                }
            )

            container.addView(
                column,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )

            val windowType = resolveWindowType()
            val flags = if (onDismissAction != null) {
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            } else {
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                windowType,
                flags,
                PixelFormat.TRANSLUCENT
            )

            runCatching {
                windowManager.addView(container, params)
                activeView = container
                titleViewRef = titleView
                subtitleViewRef = subView
                actionButtonRef = homeBtn
                scheduleAutoRemove(durationMs)
            }
        }
    }

    /**
     * Kept for API compatibility; intentionally a flicker-free no-op.
     *
     * Root-cause note: Rendering a full-screen opaque `TYPE_ACCESSIBILITY_OVERLAY` veil during
     * active visual inspection caused two severe defects on Android 11+:
     *  1. `AccessibilityService.takeScreenshot(Display.DEFAULT_DISPLAY)` captures accessibility
     *     overlays, causing the blue veil to photobomb its own screenshot, yield `UNCERTAIN`,
     *     dismiss, re-trigger a forced recheck, and flash/flicker repeatedly.
     *  2. Whenever on-device analysis returned `UNCERTAIN` on ambiguous or slowly loading views,
     *     repeated veil show/hide cycles appeared visibly glitchy.
     *
     * Visual scanning now runs silently in the background (~80–220 ms) with zero screen flicker,
     * and the steady in-place Krishna Smaranam block shield ([showShield]) is displayed immediately
     * once `UNSAFE` is confirmed.
     */
    @Suppress("UNUSED_PARAMETER")
    fun showTransientInspectionVeil(maxDurationMs: Long = 850L) {
        // Intentionally no-op: never flash a full-screen blue cover during visual checks.
    }

    fun dismissTransientInspectionVeil() {
        if (inspectionVeilView != null) {
            mainHandler.post { removeInspectionVeilInternal() }
        }
    }

    fun dismiss() {
        mainHandler.post {
            removeInspectionVeilInternal()
            removeOverlayInternal()
        }
    }

    private fun scheduleAutoRemove(durationMs: Long) {
        removeRunnable?.let { mainHandler.removeCallbacks(it) }
        removeRunnable = null
        if (durationMs > 0L) {
            val runnable = Runnable { removeOverlayInternal() }
            removeRunnable = runnable
            mainHandler.postDelayed(runnable, durationMs)
        }
    }

    private fun scheduleVeilAutoRemove(durationMs: Long) {
        veilAutoRemoveRunnable?.let { mainHandler.removeCallbacks(it) }
        veilAutoRemoveRunnable = null
        val runnable = Runnable { removeInspectionVeilInternal() }
        veilAutoRemoveRunnable = runnable
        mainHandler.postDelayed(runnable, durationMs)
    }

    private fun resolveWindowType(): Int {
        if (useAccessibilityOverlay) {
            return WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun removeInspectionVeilInternal() {
        veilAutoRemoveRunnable?.let { mainHandler.removeCallbacks(it) }
        veilAutoRemoveRunnable = null
        inspectionVeilView?.let { view ->
            runCatching { windowManager.removeViewImmediate(view) }
        }
        inspectionVeilView = null
    }

    private fun removeOverlayInternal() {
        removeRunnable?.let { mainHandler.removeCallbacks(it) }
        removeRunnable = null
        activeView?.let { view ->
            runCatching { windowManager.removeViewImmediate(view) }
        }
        activeView = null
        titleViewRef = null
        subtitleViewRef = null
        actionButtonRef = null
    }
}
