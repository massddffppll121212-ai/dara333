package com.example.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.input.InputManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.res.ResourcesCompat
import com.example.MainActivity
import com.example.R
import com.example.SmartAssistantApplication
import com.example.domain.model.GuidanceSessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground overlay service rendering:
 * 1) Optional touch-passthrough pointer & glowing highlight ring window (when visual pointer mode is active),
 *    complying with Android 12+ maximum obscuring opacity rules.
 * 2) Draggable, minimizable, closable Arabic RTL Floating Smart Guide / Guidance card with:
 *    التالي، السابق، اشرح أكثر، لم أجد هذا الخيار، إيقاف الإرشاد.
 */
class GuidanceOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var coordinator: GuidanceSessionCoordinator

    internal var pointerView: FloatingPointerCanvasView? = null
        private set
    internal var cardContainer: LinearLayout? = null
        private set
    internal var cardLayoutParams: WindowManager.LayoutParams? = null
        private set

    internal var headerDragHandle: LinearLayout? = null
        private set
    internal var expandedContentContainer: LinearLayout? = null
        private set
    internal var minimizedContentContainer: LinearLayout? = null
        private set
    internal var modeBadgeText: TextView? = null
        private set
    internal var stepCounterText: TextView? = null
        private set
    internal var screenContextText: TextView? = null
        private set
    internal var stepTitleText: TextView? = null
        private set
    internal var stepInstructionText: TextView? = null
        private set
    internal var extraFeedbackText: TextView? = null
        private set
    internal var nextButton: Button? = null
        private set
    internal var prevButton: Button? = null
        private set
    internal var moreInfoButton: Button? = null
        private set
    internal var optionNotFoundButton: Button? = null
        private set
    internal var stopButton: Button? = null
        private set
    internal var minimizeButton: Button? = null
        private set
    internal var closeWindowButton: Button? = null
        private set
    internal var expandBubbleButton: Button? = null
        private set
    internal var minimizedLabelText: TextView? = null
        private set
    internal var lastNotification: Notification? = null
        private set
    internal var lastWindowError: String? = null
        private set
    internal var startForegroundCallCount: Int = 0
        private set

    private var isPointerAttached: Boolean = false
    private var isCardAttached: Boolean = false
    private var isForegroundActive: Boolean = false

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        coordinator = (application as SmartAssistantApplication).container.guidanceCoordinator
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 1. Always evaluate STOP action FIRST so stopping never triggers unnecessary startForeground().
        if (intent?.action == ACTION_STOP_GUIDANCE) {
            handleStopCommand()
            return START_NOT_STICKY
        }

        // 2. Satisfy Android 8+ foreground contract immediately for START commands.
        ensureStartedInForeground()

        if (!PermissionHelper.canDrawOverlays(this)) {
            Log.w(TAG, "Stopping GuidanceOverlayService: overlay permission missing")
            coordinator.markOverlayServiceStopped()
            cleanupAndStopSelf()
            return START_NOT_STICKY
        }

        val currentState = coordinator.guidanceState.value
        if (!currentState.isActive || currentState.currentStep == null || !currentState.hasAnyOverlayMode) {
            Log.w(TAG, "Stopping GuidanceOverlayService: no active guidance session")
            coordinator.markOverlayServiceStopped()
            cleanupAndStopSelf()
            return START_NOT_STICKY
        }

        if (!syncOverlayWindows(currentState)) {
            coordinator.markOverlayServiceStopped()
            cleanupAndStopSelf()
            return START_NOT_STICKY
        }

        coordinator.markOverlayServiceRunning(true)
        observeGuidanceState()
        renderState(currentState)
        return START_NOT_STICKY
    }

    private fun ensureStartedInForeground() {
        val notification = buildForegroundNotification()
        lastNotification = notification
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        startForegroundCallCount++
        isForegroundActive = true
    }

    private fun handleStopCommand() {
        observerJob?.cancel()
        observerJob = null
        coordinator.stopGuidance()
        cleanupAndStopSelf()
    }

    private fun cleanupAndStopSelf() {
        observerJob?.cancel()
        observerJob = null
        removeOverlayViews()
        stopForegroundCompat()
        coordinator.markOverlayServiceRunning(false)
        stopSelf()
    }

    private fun stopForegroundCompat() {
        if (!isForegroundActive) return
        isForegroundActive = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        pointerView?.invalidate()
        val params = cardLayoutParams ?: return
        val card = cardContainer ?: return
        if (!isCardAttached) return

        val state = coordinator.guidanceState.value
        val (usableWidth, usableHeight) = getUsableWindowDimensions()
        val density = resources.displayMetrics.density
        params.width = computeTargetCardWidth(state, usableWidth, density)
        clampCardParams(card, params, usableWidth, usableHeight)
        updateCardLayoutSafely(card, params)
    }

    private fun observeGuidanceState() {
        if (observerJob?.isActive == true) return
        observerJob = serviceScope.launch {
            coordinator.guidanceState.collect { state ->
                if (!state.isActive || state.currentStep == null || !state.hasAnyOverlayMode) {
                    removeOverlayViews()
                    stopForegroundCompat()
                    stopSelf()
                } else {
                    if (syncOverlayWindows(state)) {
                        renderState(state)
                    } else {
                        coordinator.markOverlayServiceStopped()
                        cleanupAndStopSelf()
                    }
                }
            }
        }
    }

    private fun syncOverlayWindows(state: GuidanceSessionState): Boolean {
        val overlayWindowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val shouldShowPointer = state.isVisualPointerEnabled
        if (shouldShowPointer && pointerView == null && !isPointerAttached) {
            val pointer = FloatingPointerCanvasView(this)
            val pointerParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayWindowType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val inputManager = getSystemService(InputManager::class.java)
                    val systemMax = inputManager?.maximumObscuringOpacityForTouch ?: 0.8f
                    alpha = if (systemMax > 0f) minOf(1.0f, systemMax) else 0.8f
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            try {
                windowManager.addView(pointer, pointerParams)
                pointerView = pointer
                isPointerAttached = true
            } catch (e: RuntimeException) {
                lastWindowError = "addView(pointer): ${e.message}"
                Log.e(TAG, "Failed to attach floating pointer overlay", e)
                pointer.releaseAnimators()
                return false
            }
        } else if (!shouldShowPointer && pointerView != null) {
            detachPointerView()
        }

        val shouldShowCard = !state.isFloatingCardDismissed &&
            (state.isWrittenGuideEnabled || state.isVisualPointerEnabled)

        if (shouldShowCard && cardContainer == null && !isCardAttached) {
            val card = buildArabicGuidanceCard()
            val (usableWidth, _) = getUsableWindowDimensions()
            val density = resources.displayMetrics.density
            val cardWidth = computeTargetCardWidth(state, usableWidth, density)
            // Keep cardContainer out of system bar areas (never FLAG_LAYOUT_IN_SCREEN or FLAG_NOT_TOUCHABLE).
            val params = WindowManager.LayoutParams(
                cardWidth,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayWindowType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                x = 0
                y = (20 * density).toInt()
            }
            try {
                windowManager.addView(card, params)
                cardContainer = card
                cardLayoutParams = params
                isCardAttached = true
            } catch (e: RuntimeException) {
                lastWindowError = "addView(card): ${e.message}"
                Log.e(TAG, "Failed to attach guidance card overlay", e)
                clearCardListeners()
                removeOverlayViews()
                return false
            }
        } else if (!shouldShowCard && cardContainer != null) {
            detachCardView()
        }

        return true
    }

    private fun computeTargetCardWidth(
        state: GuidanceSessionState,
        usableWidth: Int,
        density: Float
    ): Int {
        return if (state.isWrittenGuideEnabled && state.isWrittenGuideMinimized) {
            WindowManager.LayoutParams.WRAP_CONTENT
        } else {
            (usableWidth * 0.9f).toInt().coerceAtMost((420 * density).toInt())
        }
    }

    private fun getUsableWindowDimensions(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            val width = (metrics.bounds.width() - insets.left - insets.right).coerceAtLeast(1)
            val height = (metrics.bounds.height() - insets.top - insets.bottom).coerceAtLeast(1)
            return width to height
        }
        val dm = resources.displayMetrics
        val statusRes = resources.getIdentifier("status_bar_height", "dimen", "android")
        val navRes = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val statusH = if (statusRes > 0) resources.getDimensionPixelSize(statusRes) else 0
        val navH = if (navRes > 0) resources.getDimensionPixelSize(navRes) else 0
        val usableH = (dm.heightPixels - statusH - navH).coerceAtLeast(dm.heightPixels / 2)
        return dm.widthPixels.coerceAtLeast(1) to usableH
    }

    private fun clampCardParams(
        card: LinearLayout,
        params: WindowManager.LayoutParams,
        usableWidth: Int,
        usableHeight: Int
    ) {
        val density = resources.displayMetrics.density
        val minMarginY = (12 * density).toInt()
        val cardWidth = params.width.takeIf { it > 0 }
            ?: card.width.takeIf { it > 0 }
            ?: card.measuredWidth.takeIf { it > 0 }
            ?: (220 * density).toInt()
        val cardHeight = card.height.takeIf { it > 0 }
            ?: card.measuredHeight.takeIf { it > 0 }
            ?: (220 * density).toInt()

        val maxX = ((usableWidth - cardWidth) / 2).coerceAtLeast(0)
        val maxY = (usableHeight - cardHeight - (8 * density).toInt()).coerceAtLeast(minMarginY)
        params.x = params.x.coerceIn(-maxX, maxX)
        params.y = params.y.coerceIn(minMarginY, maxY)
    }

    private fun updateCardLayoutSafely(card: LinearLayout, params: WindowManager.LayoutParams) {
        if (!isCardAttached) return
        try {
            windowManager.updateViewLayout(card, params)
        } catch (e: IllegalArgumentException) {
            lastWindowError = "updateViewLayout: ${e.message}"
            Log.w(TAG, "Guidance card is no longer attached during updateViewLayout", e)
            isCardAttached = false
        } catch (e: RuntimeException) {
            lastWindowError = "updateViewLayout: ${e.message}"
            Log.e(TAG, "Unexpected error updating guidance card layout", e)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragBehavior(handle: View) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        handle.setOnTouchListener { _, event ->
            val params = cardLayoutParams ?: return@setOnTouchListener false
            val card = cardContainer ?: return@setOnTouchListener false
            if (!isCardAttached) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val deltaX = (event.rawX - initialTouchX).toInt()
                    val deltaY = (initialTouchY - event.rawY).toInt()
                    params.x = initialX + deltaX
                    params.y = initialY + deltaY
                    val (usableWidth, usableHeight) = getUsableWindowDimensions()
                    clampCardParams(card, params, usableWidth, usableHeight)
                    updateCardLayoutSafely(card, params)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
    }

    private fun buildArabicGuidanceCard(): LinearLayout {
        val density = resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()

        val cairoTypeface = runCatching { ResourcesCompat.getFont(this, R.font.cairo) }.getOrNull()
        val tajawalTypeface = runCatching { ResourcesCompat.getFont(this, R.font.tajawal) }.getOrNull()

        val cardBackground = GradientDrawable().apply {
            setColor(0xFAFFFFFF.toInt())
            cornerRadius = dp(20).toFloat()
            setStroke(dp(1), 0xFFCBD5E1.toInt())
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = cardBackground
            setPadding(dp(14), dp(12), dp(14), dp(12))
            elevation = dp(10).toFloat()
        }

        // Compact Minimized Floating Pill Container
        val minimizedPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            visibility = View.GONE
        }
        minimizedContentContainer = minimizedPill
        attachDragBehavior(minimizedPill)

        val minLabel = TextView(this).apply {
            textSize = 13f
            typeface = cairoTypeface
            textDirection = View.TEXT_DIRECTION_RTL
            setTextColor(0xFF0F172A.toInt())
            setPadding(dp(6), 0, dp(8), 0)
        }
        minimizedLabelText = minLabel

        val expandBtn = Button(this).apply {
            text = getString(R.string.floating_expand_button)
            isAllCaps = false
            textSize = 12f
            typeface = cairoTypeface
            setTextColor(Color.WHITE)
            minHeight = dp(48)
            minWidth = dp(48)
            background = GradientDrawable().apply {
                setColor(0xFF0F5C6E.toInt())
                cornerRadius = dp(12).toFloat()
            }
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener { coordinator.setWrittenGuideMinimized(false) }
        }
        expandBubbleButton = expandBtn

        minimizedPill.addView(minLabel)
        minimizedPill.addView(expandBtn)

        // Expanded Floating Smart Guide Container
        val expandedBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        expandedContentContainer = expandedBody

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        headerDragHandle = headerRow
        attachDragBehavior(headerRow)

        val counterBadge = TextView(this).apply {
            textSize = 12f
            typeface = cairoTypeface
            textDirection = View.TEXT_DIRECTION_RTL
            setTextColor(0xFF0F5C6E.toInt())
            background = GradientDrawable().apply {
                setColor(0xFFCDEFF7.toInt())
                cornerRadius = dp(12).toFloat()
            }
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        stepCounterText = counterBadge

        val modeBadge = TextView(this).apply {
            textSize = 11f
            typeface = tajawalTypeface
            textDirection = View.TEXT_DIRECTION_RTL
            setTextColor(0xFF0369A1.toInt())
            setPadding(dp(8), dp(2), dp(8), dp(2))
        }
        modeBadgeText = modeBadge

        fun createHeaderIconButton(label: String, bgColor: Int, textColor: Int): Button {
            return Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 12f
                typeface = cairoTypeface
                setTextColor(textColor)
                minWidth = dp(48)
                minHeight = dp(48)
                background = GradientDrawable().apply {
                    setColor(bgColor)
                    cornerRadius = dp(10).toFloat()
                }
                setPadding(dp(8), dp(4), dp(8), dp(4))
            }
        }

        val minBtn = createHeaderIconButton(
            getString(R.string.floating_minimize_button),
            0xFFE2E8F0.toInt(),
            0xFF334155.toInt()
        ).apply {
            contentDescription = getString(R.string.floating_minimize_desc)
            setOnClickListener { coordinator.setWrittenGuideMinimized(true) }
        }
        minimizeButton = minBtn

        val closeBtn = createHeaderIconButton(
            "✕",
            0xFFFEE2E2.toInt(),
            0xFF991B1B.toInt()
        ).apply {
            contentDescription = getString(R.string.floating_close_desc)
            setOnClickListener { coordinator.closeWrittenGuide() }
        }
        closeWindowButton = closeBtn

        headerRow.addView(
            counterBadge,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        headerRow.addView(
            modeBadge,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        headerRow.addView(
            minBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(4) }
        )
        headerRow.addView(
            closeBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val screenContextView = TextView(this).apply {
            textSize = 12f
            typeface = tajawalTypeface
            textDirection = View.TEXT_DIRECTION_RTL
            setTextColor(0xFF0F5C6E.toInt())
            background = GradientDrawable().apply {
                setColor(0xFFF0F9FF.toInt())
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(10), dp(6), dp(10), dp(6))
            visibility = View.GONE
        }
        screenContextText = screenContextView

        val titleView = TextView(this).apply {
            textSize = 15f
            typeface = cairoTypeface
            textDirection = View.TEXT_DIRECTION_RTL
            setTextColor(0xFF0F172A.toInt())
            setPadding(0, dp(8), 0, dp(4))
        }
        stepTitleText = titleView

        val instructionView = TextView(this).apply {
            textSize = 14f
            typeface = tajawalTypeface
            textDirection = View.TEXT_DIRECTION_RTL
            setTextColor(0xFF334155.toInt())
            setPadding(0, 0, 0, dp(8))
        }
        stepInstructionText = instructionView

        val extraView = TextView(this).apply {
            textSize = 13f
            typeface = tajawalTypeface
            textDirection = View.TEXT_DIRECTION_RTL
            setTextColor(0xFF92400E.toInt())
            background = GradientDrawable().apply {
                setColor(0xFFFFFBEB.toInt())
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(10), dp(8), dp(10), dp(8))
            visibility = View.GONE
        }
        extraFeedbackText = extraView

        fun createActionButton(label: String, bgColor: Int, textColor: Int): Button {
            return Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 12.5f
                typeface = cairoTypeface
                setTextColor(textColor)
                minHeight = dp(48)
                background = GradientDrawable().apply {
                    setColor(bgColor)
                    cornerRadius = dp(12).toFloat()
                }
                setPadding(dp(8), dp(6), dp(8), dp(6))
            }
        }

        val navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, dp(8), 0, dp(6))
        }

        val prevBtn = createActionButton(
            getString(R.string.guidance_previous),
            0xFFE2E8F0.toInt(),
            0xFF0F172A.toInt()
        ).apply {
            setOnClickListener { coordinator.previousStep() }
        }
        prevButton = prevBtn

        val nextBtn = createActionButton(
            getString(R.string.guidance_next),
            0xFF0F5C6E.toInt(),
            Color.WHITE
        ).apply {
            setOnClickListener { coordinator.nextStep() }
        }
        nextButton = nextBtn

        navRow.addView(
            prevBtn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        )
        navRow.addView(
            nextBtn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            }
        )

        val helpRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, dp(2), 0, dp(6))
        }

        val moreInfoBtn = createActionButton(
            getString(R.string.guidance_more_info),
            0xFFFFE7C2.toInt(),
            0xFF78350F.toInt()
        ).apply {
            setOnClickListener { coordinator.requestAdditionalExplanation() }
        }
        moreInfoButton = moreInfoBtn

        val notFoundBtn = createActionButton(
            getString(R.string.guidance_option_not_found),
            0xFFE0F2FE.toInt(),
            0xFF075985.toInt()
        ).apply {
            setOnClickListener { coordinator.reportOptionNotFound() }
        }
        optionNotFoundButton = notFoundBtn

        helpRow.addView(
            moreInfoBtn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        )
        helpRow.addView(
            notFoundBtn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            }
        )

        val stopBtn = createActionButton(
            getString(R.string.guidance_stop),
            0xFFFEE2E2.toInt(),
            0xFF991B1B.toInt()
        ).apply {
            setOnClickListener { handleStopCommand() }
        }
        stopButton = stopBtn

        expandedBody.addView(headerRow)
        expandedBody.addView(
            screenContextView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        )
        expandedBody.addView(titleView)
        expandedBody.addView(instructionView)
        expandedBody.addView(extraView)
        expandedBody.addView(navRow)
        expandedBody.addView(helpRow)
        expandedBody.addView(
            stopBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        root.addView(minimizedPill)
        root.addView(expandedBody)
        return root
    }

    private fun renderState(state: GuidanceSessionState) {
        val step = state.currentStep ?: return
        pointerView?.updateGuidanceVisuals(
            bounds = step.targetBounds,
            showHighlightRing = state.showHighlightRing,
            animateFloatingArrow = state.animateArrow,
            highlightColorInt = state.highlightColorInt
        )

        val stepCounterLabel = getString(
            R.string.step_number_format,
            state.currentStepIndex + 1,
            state.totalSteps
        )
        stepCounterText?.text = stepCounterLabel

        modeBadgeText?.text = when {
            state.isWrittenGuideEnabled && state.isVisualPointerEnabled ->
                getString(R.string.floating_mode_combined_badge)
            state.isWrittenGuideEnabled ->
                getString(R.string.floating_mode_written_badge)
            else ->
                getString(R.string.floating_mode_pointer_badge)
        }

        val isMinimized = state.isWrittenGuideEnabled && state.isWrittenGuideMinimized
        minimizeButton?.visibility = if (state.isWrittenGuideEnabled) View.VISIBLE else View.GONE
        expandedContentContainer?.visibility = if (isMinimized) View.GONE else View.VISIBLE
        minimizedContentContainer?.visibility = if (isMinimized) View.VISIBLE else View.GONE
        minimizedLabelText?.text = "${getString(R.string.written_guide_button)} • $stepCounterLabel"

        val contextSummary = when {
            state.isEvaluatingScreen -> getString(R.string.screen_evaluating_label)
            !state.matchedElementLabel.isNullOrBlank() ->
                getString(R.string.matched_element_format, state.matchedElementLabel)
            !state.screenEvaluationNote.isNullOrBlank() -> state.screenEvaluationNote
            else -> null
        }
        if (contextSummary.isNullOrBlank()) {
            screenContextText?.visibility = View.GONE
        } else {
            screenContextText?.text = contextSummary
            screenContextText?.visibility = View.VISIBLE
        }

        stepTitleText?.text = step.title
        stepInstructionText?.text = state.adaptiveInstructionOverride?.takeIf { it.isNotBlank() }
            ?: step.instruction

        val extra = when {
            state.isExplanationLoading -> getString(R.string.loading_ai_guidance)
            else -> state.extraExplanationFeedback
        }
        if (extra.isNullOrBlank()) {
            extraFeedbackText?.visibility = View.GONE
        } else {
            extraFeedbackText?.text = extra
            extraFeedbackText?.visibility = View.VISIBLE
        }

        prevButton?.isEnabled = state.canGoPrevious
        prevButton?.alpha = if (state.canGoPrevious) 1f else 0.45f
        nextButton?.isEnabled = state.canGoNext
        nextButton?.alpha = if (state.canGoNext) 1f else 0.45f
        moreInfoButton?.isEnabled = !state.isExplanationLoading
        optionNotFoundButton?.isEnabled = !state.isExplanationLoading

        val card = cardContainer ?: return
        val params = cardLayoutParams ?: return
        if (isCardAttached) {
            val (usableWidth, _) = getUsableWindowDimensions()
            val density = resources.displayMetrics.density
            params.width = computeTargetCardWidth(state, usableWidth, density)
            card.post {
                if (!isCardAttached) return@post
                val (postW, postH) = getUsableWindowDimensions()
                clampCardParams(card, params, postW, postH)
                updateCardLayoutSafely(card, params)
            }
        }
    }

    private fun clearCardListeners() {
        headerDragHandle?.setOnTouchListener(null)
        minimizedContentContainer?.setOnTouchListener(null)
        prevButton?.setOnClickListener(null)
        nextButton?.setOnClickListener(null)
        moreInfoButton?.setOnClickListener(null)
        optionNotFoundButton?.setOnClickListener(null)
        stopButton?.setOnClickListener(null)
        minimizeButton?.setOnClickListener(null)
        closeWindowButton?.setOnClickListener(null)
        expandBubbleButton?.setOnClickListener(null)
        headerDragHandle = null
        expandedContentContainer = null
        minimizedContentContainer = null
        modeBadgeText = null
        stepCounterText = null
        screenContextText = null
        stepTitleText = null
        stepInstructionText = null
        extraFeedbackText = null
        prevButton = null
        nextButton = null
        moreInfoButton = null
        optionNotFoundButton = null
        stopButton = null
        minimizeButton = null
        closeWindowButton = null
        expandBubbleButton = null
        minimizedLabelText = null
    }

    private fun detachPointerView() {
        pointerView?.let { pointer ->
            pointer.releaseAnimators()
            if (isPointerAttached) {
                try {
                    windowManager.removeViewImmediate(pointer)
                    isPointerAttached = false
                    pointerView = null
                } catch (e: IllegalArgumentException) {
                    lastWindowError = "removeView(pointer): ${e.message}"
                    Log.w(TAG, "Pointer overlay was already detached", e)
                    isPointerAttached = false
                    pointerView = null
                } catch (e: RuntimeException) {
                    lastWindowError = "removeView(pointer): ${e.message}"
                    Log.e(TAG, "Failed to remove pointer overlay", e)
                }
            } else {
                pointerView = null
            }
        }
    }

    private fun detachCardView() {
        cardContainer?.let { card ->
            clearCardListeners()
            if (isCardAttached) {
                try {
                    windowManager.removeViewImmediate(card)
                    isCardAttached = false
                    cardContainer = null
                    cardLayoutParams = null
                } catch (e: IllegalArgumentException) {
                    lastWindowError = "removeView(card): ${e.message}"
                    Log.w(TAG, "Guidance card was already detached", e)
                    isCardAttached = false
                    cardContainer = null
                    cardLayoutParams = null
                } catch (e: RuntimeException) {
                    lastWindowError = "removeView(card): ${e.message}"
                    Log.e(TAG, "Failed to remove guidance card overlay", e)
                }
            } else {
                cardContainer = null
                cardLayoutParams = null
            }
        }
    }

    private fun removeOverlayViews() {
        detachPointerView()
        detachCardView()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.guidance_overlay_notification_channel),
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildForegroundNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopServiceIntent = Intent(this, GuidanceOverlayService::class.java).apply {
            action = ACTION_STOP_GUIDANCE
        }
        val stopIntent = PendingIntent.getService(
            this,
            1,
            stopServiceIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_guidance_notification)
            .setContentTitle(getString(R.string.guidance_overlay_notification_title))
            .setContentText(getString(R.string.guidance_overlay_notification_text))
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.guidance_stop),
                stopIntent
            )
            .build()
    }

    override fun onDestroy() {
        observerJob?.cancel()
        observerJob = null
        serviceScope.cancel()
        removeOverlayViews()
        stopForegroundCompat()
        coordinator.markOverlayServiceRunning(false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "GuidanceOverlayService"
        const val ACTION_START_GUIDANCE = "com.example.action.START_GUIDANCE"
        const val ACTION_STOP_GUIDANCE = "com.example.action.STOP_GUIDANCE"
        private const val CHANNEL_ID = "guidance_overlay_channel"
        private const val NOTIFICATION_ID = 4012
    }
}
