package com.avdeyking.floatingdock

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import kotlin.math.hypot
import kotlin.math.min

/**
 * The floating ball. Deliberately a single custom View: no layout tree,
 * no resources to inflate, and it only redraws when its size changes.
 */
@SuppressLint("ViewConstructor")
class BubbleView(context: Context, opacityPercent: Int) : View(context) {

    interface Listener {
        fun onTap()
        fun onLongPress()
        fun onDragStart()
        fun onDrag(totalDx: Float, totalDy: Float)
        fun onDragEnd()
    }

    var listener: Listener? = null

    private val fillAlpha = opacityPercent.coerceIn(0, 100) / 100f
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val ballPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var downRawX = 0f
    private var downRawY = 0f
    private var dragging = false
    private var longPressed = false

    private val longPressRunnable = Runnable {
        if (!dragging) {
            longPressed = true
            settle()
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            listener?.onLongPress()
        }
    }

    init {
        isClickable = true
        contentDescription = context.getString(R.string.app_name)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val cx = w / 2f
        val cy = h / 2f
        val radius = min(w, h) / 2f - context.dp(1f)

        haloPaint.shader = RadialGradient(
            cx, cy, radius * 1.02f,
            intArrayOf(Color.argb((58 * fillAlpha).toInt(), 0, 0, 0), Color.TRANSPARENT),
            floatArrayOf(0.7f, 1f),
            Shader.TileMode.CLAMP
        )

        ballPaint.shader = RadialGradient(
            cx - radius * 0.28f,
            cy - radius * 0.34f,
            radius * 1.55f,
            intArrayOf(Color.WHITE, Color.rgb(231, 234, 242)),
            null,
            Shader.TileMode.CLAMP
        )
        ballPaint.alpha = (255 * fillAlpha).toInt().coerceIn(0, 255)

        borderPaint.strokeWidth = context.dp(0.9f).toFloat()
        borderPaint.color = Color.argb((90 * fillAlpha).toInt(), 255, 255, 255)

        dotPaint.color = Color.argb((255 * fillAlpha).toInt(), 74, 79, 91)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = min(width, height) / 2f - context.dp(1f)

        canvas.drawCircle(cx, cy, radius * 1.02f, haloPaint)
        canvas.drawCircle(cx, cy, radius, ballPaint)
        canvas.drawCircle(cx, cy, radius - borderPaint.strokeWidth / 2f, borderPaint)

        val offset = radius * 0.205f
        val dotRadius = radius * 0.062f
        canvas.drawCircle(cx - offset, cy - offset, dotRadius, dotPaint)
        canvas.drawCircle(cx + offset, cy - offset, dotRadius, dotPaint)
        canvas.drawCircle(cx - offset, cy + offset, dotRadius, dotPaint)
        canvas.drawCircle(cx + offset, cy + offset, dotRadius, dotPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                dragging = false
                longPressed = false
                animate().scaleX(0.92f).scaleY(0.92f)
                    .setDuration(80)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
                postDelayed(longPressRunnable, 420)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (longPressed) return true
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!dragging && hypot(dx, dy) > touchSlop) {
                    dragging = true
                    removeCallbacks(longPressRunnable)
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    listener?.onDragStart()
                }
                if (dragging) listener?.onDrag(dx, dy)
                return true
            }

            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPressRunnable)
                settle()
                if (dragging) {
                    listener?.onDragEnd()
                } else if (!longPressed) {
                    performClick()
                }
                dragging = false
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                settle()
                if (dragging) listener?.onDragEnd()
                dragging = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        listener?.onTap()
        return true
    }

    private fun settle() {
        animate().scaleX(1f).scaleY(1f)
            .setDuration(110)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }
}
