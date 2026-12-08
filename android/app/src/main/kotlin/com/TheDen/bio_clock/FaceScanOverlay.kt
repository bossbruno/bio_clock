package com.TheDen.bio_clock

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.sqrt

/** A positioning guide, not a live face-detection or liveness indicator. */
internal class FaceScanOverlay(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val oval = RectF()
    private val mask = Path()
    private val density = resources.displayMetrics.density
    private var progress = 0.5f
    private var processing = false
    private var animator: ValueAnimator? = null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = false
        isFocusable = false
    }

    fun setProcessing(value: Boolean) {
        processing = value
        updateAnimation()
        invalidate()
    }

    private fun updateAnimation() {
        val motionEnabled = Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()
        if (processing && isAttachedToWindow && windowVisibility == VISIBLE && motionEnabled) {
            if (animator == null) {
                animator = ValueAnimator.ofFloat(0.05f, 0.95f).apply {
                    duration = 1400
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    interpolator = LinearInterpolator()
                    addUpdateListener {
                        progress = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        } else {
            animator?.cancel()
            animator = null
            progress = 0.5f
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateAnimation()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updateAnimation()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val guideWidth = minOf(w * 0.72f, h * 0.58f, 320f * density)
        val guideHeight = guideWidth * 1.35f
        oval.set((w - guideWidth) / 2, (h - guideHeight) / 2,
            (w + guideWidth) / 2, (h + guideHeight) / 2)
        mask.reset()
        mask.fillType = Path.FillType.EVEN_ODD
        mask.addRect(0f, 0f, w.toFloat(), h.toFloat(), Path.Direction.CW)
        mask.addOval(oval, Path.Direction.CW)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(110, 0, 0, 0)
        canvas.drawPath(mask, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f * density
        paint.color = if (processing) Color.rgb(84, 235, 207) else Color.WHITE
        canvas.drawOval(oval, paint)
        if (processing) {
            val y = oval.top + oval.height() * progress
            val normalizedY = (y - oval.centerY()) / (oval.height() / 2)
            val halfWidth = oval.width() / 2 * sqrt(maxOf(0f, 1f - normalizedY * normalizedY))
            paint.strokeWidth = 10f * density
            paint.color = Color.argb(55, 84, 235, 207)
            canvas.drawLine(oval.centerX() - halfWidth, y, oval.centerX() + halfWidth, y, paint)
            paint.strokeWidth = 2f * density
            paint.color = Color.rgb(84, 235, 207)
            canvas.drawLine(oval.centerX() - halfWidth, y, oval.centerX() + halfWidth, y, paint)
        }
    }
}
