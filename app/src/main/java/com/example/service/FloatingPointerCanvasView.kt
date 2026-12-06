package com.example.service

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import com.example.domain.model.TargetBounds
import kotlin.math.min

/**
 * Custom native Canvas view rendering the floating glowing highlight ring and animated
 * directional arrow above (or below, when near top status bar/notch) target screen elements.
 */
class FloatingPointerCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var targetBounds: TargetBounds? = null
    private var showRing: Boolean = true
    private var animateArrow: Boolean = true
    private var accentColor: Int = 0xFFD97706.toInt()
    internal var isGuidanceActive: Boolean = false
        private set

    private var pulsePhase: Float = 0f
    private var bounceOffsetPx: Float = 0f
    private val screenOrigin = IntArray(2)

    internal var lastComputedCenterX: Float = 0f
        private set
    internal var lastComputedCenterY: Float = 0f
        private set
    internal var lastArrowFlippedBelow: Boolean = false
        private set
    internal val areAnimatorsRunning: Boolean
        get() = pulseAnimator.isRunning || arrowAnimator.isRunning ||
            pulseAnimator.isStarted || arrowAnimator.isStarted

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val arrowFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val arrowStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
    }
    private val arrowPath = Path()

    private val pulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1200L
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener {
            if (!isGuidanceActive) return@addUpdateListener
            pulsePhase = it.animatedValue as Float
            invalidate()
        }
    }

    private val arrowAnimator = ValueAnimator.ofFloat(-10f, 10f).apply {
        duration = 750L
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener {
            if (!isGuidanceActive) return@addUpdateListener
            bounceOffsetPx = (it.animatedValue as Float) * resources.displayMetrics.density
            invalidate()
        }
    }

    fun updateGuidanceVisuals(
        bounds: TargetBounds?,
        showHighlightRing: Boolean,
        animateFloatingArrow: Boolean,
        highlightColorInt: Int
    ) {
        isGuidanceActive = true
        targetBounds = bounds
        showRing = showHighlightRing
        animateArrow = animateFloatingArrow
        accentColor = highlightColorInt

        if (showRing && !pulseAnimator.isStarted) {
            pulseAnimator.start()
        } else if (!showRing && (pulseAnimator.isStarted || pulseAnimator.isRunning)) {
            pulseAnimator.cancel()
            pulsePhase = 0f
        }

        if (animateArrow && !arrowAnimator.isStarted) {
            arrowAnimator.start()
        } else if (!animateArrow && (arrowAnimator.isStarted || arrowAnimator.isRunning)) {
            arrowAnimator.cancel()
            bounceOffsetPx = 0f
        }
        invalidate()
    }

    fun releaseAnimators() {
        isGuidanceActive = false
        targetBounds = null
        if (pulseAnimator.isStarted || pulseAnimator.isRunning) {
            pulseAnimator.cancel()
        }
        if (arrowAnimator.isStarted || arrowAnimator.isRunning) {
            arrowAnimator.cancel()
        }
        pulsePhase = 0f
        bounceOffsetPx = 0f
        invalidate()
    }

    override fun onDetachedFromWindow() {
        releaseAnimators()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!isGuidanceActive || width <= 0 || height <= 0) return

        val density = resources.displayMetrics.density
        val bounds = targetBounds

        // Translate absolute screen coordinates (from AccessibilityNodeInfo.getBoundsInScreen)
        // into this overlay view's local canvas coordinate space, accounting for any OEM status/cutout offset.
        getLocationOnScreen(screenOrigin)
        val originX = screenOrigin[0].toFloat()
        val originY = screenOrigin[1].toFloat()

        val rawCenterX = if (bounds != null) {
            ((bounds.left + bounds.right) / 2f) - originX
        } else {
            width / 2f
        }
        val rawCenterY = if (bounds != null) {
            ((bounds.top + bounds.bottom) / 2f) - originY
        } else {
            height * 0.34f
        }

        val baseRadius = if (bounds != null) {
            val rawHalf = min(
                (bounds.right - bounds.left).coerceAtLeast(0),
                (bounds.bottom - bounds.top).coerceAtLeast(0)
            ) / 2f
            rawHalf.coerceIn(26f * density, 72f * density) + 10f * density
        } else {
            42f * density
        }

        val edgeMargin = 20f * density
        val centerX = rawCenterX.coerceIn(edgeMargin, (width - edgeMargin).coerceAtLeast(edgeMargin))
        val centerY = rawCenterY.coerceIn(edgeMargin, (height - edgeMargin).coerceAtLeast(edgeMargin))
        lastComputedCenterX = centerX
        lastComputedCenterY = centerY

        if (showRing) {
            val expandedRadius = baseRadius + pulsePhase * 10f * density
            glowPaint.color = accentColor
            glowPaint.alpha = ((1f - pulsePhase * 0.5f) * 95).toInt()
            glowPaint.strokeWidth = 10f * density
            canvas.drawCircle(centerX, centerY, expandedRadius, glowPaint)

            ringPaint.color = accentColor
            ringPaint.alpha = 235
            ringPaint.strokeWidth = 3.5f * density
            canvas.drawCircle(centerX, centerY, baseRadius, ringPaint)
        }

        val arrowHeight = 38f * density
        val arrowHalfWidth = 17f * density
        val arrowGap = 14f * density
        val arrowX = centerX.coerceIn(
            arrowHalfWidth + 8f * density,
            (width - arrowHalfWidth - 8f * density).coerceAtLeast(arrowHalfWidth + 8f * density)
        )

        // Flip arrow below the highlight ring pointing upward if target is near the top status bar/notch
        val requiredTopSpace = baseRadius + arrowGap + arrowHeight + 12f * density
        val flipBelow = centerY < requiredTopSpace
        lastArrowFlippedBelow = flipBelow

        arrowPath.reset()
        if (!flipBelow) {
            // Arrow above ring pointing DOWN toward target
            val maxTipY = (height - 8f * density).coerceAtLeast(arrowHeight + 4f * density)
            val arrowTipY = (centerY - baseRadius - arrowGap + bounceOffsetPx)
                .coerceIn(arrowHeight + 4f * density, maxTipY)
            arrowPath.moveTo(arrowX, arrowTipY)
            arrowPath.lineTo(arrowX - arrowHalfWidth, arrowTipY - arrowHeight * 0.55f)
            arrowPath.lineTo(arrowX - arrowHalfWidth * 0.38f, arrowTipY - arrowHeight * 0.55f)
            arrowPath.lineTo(arrowX - arrowHalfWidth * 0.38f, arrowTipY - arrowHeight)
            arrowPath.lineTo(arrowX + arrowHalfWidth * 0.38f, arrowTipY - arrowHeight)
            arrowPath.lineTo(arrowX + arrowHalfWidth * 0.38f, arrowTipY - arrowHeight * 0.55f)
            arrowPath.lineTo(arrowX + arrowHalfWidth, arrowTipY - arrowHeight * 0.55f)
        } else {
            // Arrow below ring pointing UP toward target
            val maxTipY = (height - arrowHeight - 4f * density).coerceAtLeast(4f * density)
            val arrowTipY = (centerY + baseRadius + arrowGap - bounceOffsetPx)
                .coerceIn(4f * density, maxTipY)
            arrowPath.moveTo(arrowX, arrowTipY)
            arrowPath.lineTo(arrowX - arrowHalfWidth, arrowTipY + arrowHeight * 0.55f)
            arrowPath.lineTo(arrowX - arrowHalfWidth * 0.38f, arrowTipY + arrowHeight * 0.55f)
            arrowPath.lineTo(arrowX - arrowHalfWidth * 0.38f, arrowTipY + arrowHeight)
            arrowPath.lineTo(arrowX + arrowHalfWidth * 0.38f, arrowTipY + arrowHeight)
            arrowPath.lineTo(arrowX + arrowHalfWidth * 0.38f, arrowTipY + arrowHeight * 0.55f)
            arrowPath.lineTo(arrowX + arrowHalfWidth, arrowTipY + arrowHeight * 0.55f)
        }
        arrowPath.close()

        arrowFillPaint.color = accentColor
        arrowStrokePaint.strokeWidth = 2.2f * density
        canvas.drawPath(arrowPath, arrowFillPaint)
        canvas.drawPath(arrowPath, arrowStrokePaint)
    }
}
