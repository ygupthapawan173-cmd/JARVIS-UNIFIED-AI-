package com.jarvis.assistant.ui.home

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.abs

/** Small home bot. It wanders on its own. Touches pass through to the screen under it. */
class WanderBotView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF141418.toInt() }
    private val eye = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private var blink = 1f
    private var lookX = 0f
    private var lookY = 0f
    private var animator: ValueAnimator? = null
    private var placed = false
    private var tx = 0f
    private var ty = 0f
    private var vx = 0.42f
    private var vy = 0.26f

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animator != null) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 4_200L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { tick() }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    private fun tick() {
        val parentView = parent as? View ?: return
        val maxX = (parentView.width - width).coerceAtLeast(1).toFloat()
        val maxY = (parentView.height - height).coerceAtLeast(1).toFloat()
        val step = resources.displayMetrics.density
        if (!placed) {
            tx = maxX * 0.78f
            ty = maxY * 0.16f
            placed = true
        }
        tx += vx * step
        ty += vy * step
        if (tx <= 0f || tx >= maxX) {
            vx = -vx
            tx = tx.coerceIn(0f, maxX)
        }
        if (ty <= 0f || ty >= maxY) {
            vy = -vy
            ty = ty.coerceIn(0f, maxY)
        }
        translationX = tx
        translationY = ty
        val speed = abs(vx) + abs(vy)
        lookX = (vx / speed).coerceIn(-1f, 1f)
        lookY = (vy / speed).coerceIn(-1f, 1f)
        val beat = (System.currentTimeMillis() % 4200L) / 4200f
        blink = if (beat < 0.04f) 0.12f else 1f
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) * 0.46f
        canvas.drawCircle(cx, cy, r, body)
        val eyeW = r * 0.16f
        val eyeH = r * 0.34f * blink
        val gap = r * 0.28f
        val ox = lookX * r * 0.18f
        val oy = lookY * r * 0.12f - r * 0.06f
        canvas.drawRoundRect(cx - gap - eyeW + ox, cy - eyeH + oy, cx - gap + eyeW + ox, cy + eyeH + oy, eyeW, eyeW, eye)
        canvas.drawRoundRect(cx + gap - eyeW + ox, cy - eyeH + oy, cx + gap + eyeW + ox, cy + eyeH + oy, eyeW, eyeW, eye)
    }
}
