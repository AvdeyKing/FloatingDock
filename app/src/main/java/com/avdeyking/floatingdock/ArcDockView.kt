package com.avdeyking.floatingdock

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.OverScroller
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The dock itself: icons laid out on a circular arc that bulges towards the
 * middle of the screen, so every icon sits at roughly the same thumb distance.
 * Scrolling is an endless carousel — drag up or down and the list wraps around
 * with a fling and a snap to the nearest icon.
 */
class ArcDockView(context: Context) : View(context) {

    interface Listener {
        fun onAppClicked(entry: AppEntry)
        fun onDismiss()
    }

    var listener: Listener? = null

    var entries: List<AppEntry> = emptyList()
        set(value) {
            field = value
            requestedIcons.clear()
            scrollPos = 0f
            cancelMotion()
            ensureIcons()
            invalidate()
        }

    var sideLeft = true
        set(value) {
            field = value
            recompute()
            invalidate()
        }

    /** 0 = straight, 1 = the maximum bulge. */
    var curve = 0.6f
        set(value) {
            field = value.coerceIn(0f, 1f)
            recompute()
            invalidate()
        }

    var dockOpacity = 90
        set(value) {
            field = value.coerceIn(0, 100)
            updateBackgroundPaint()
            invalidate()
        }

    // ------------------------------------------------------------------ state

    private var scrollPos = 0f
    private var pressedIndex: Int? = null
    private var pressedScale = 1f

    private var downY = 0f
    private var lastY = 0f
    private var dragging = false

    private var velocity: VelocityTracker? = null
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val scroller = OverScroller(context)
    private var flingLastY = 0
    private var flinging = false
    private var snapAnimator: ValueAnimator? = null

    // --------------------------------------------------------------- geometry

    private var strip = 0f
    private var pad = 0f
    private var icon = 0f
    private var spacing = 0f
    private var radius = 1_000_000f
    private var theta0 = 0f
    private var dTheta = 0f
    private var apexX = 0f
    private var centerY = 0f
    private var straight = true

    private val bgPath = Path()
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipPath = Path()
    private val src = Rect()
    private val dst = RectF()
    private val requestedIcons = HashSet<String>()

    init {
        setWillNotDraw(false)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        strip = context.dp(64f).toFloat()
        pad = context.dp(6f).toFloat()
        icon = context.dp(46f).toFloat()
        spacing = icon + context.dp(9f)
        placeholderPaint.color = context.getColor(R.color.icon_placeholder)
        recompute()
        updateBackgroundPaint()
    }

    private fun recompute() {
        if (width <= 0 || height <= 0) return
        val chord = (height - strip - pad * 2f).coerceAtLeast(1f)
        val maxSagitta = context.dp(44f).toFloat()
        val available = (width - strip - pad * 2f).coerceAtLeast(0f)
        val sagitta = min(curve * maxSagitta, available)

        straight = sagitta < context.dp(1f)
        radius = if (straight) {
            1_000_000f
        } else {
            (chord * chord / 4f + sagitta * sagitta) / (2f * sagitta)
        }
        theta0 = asin(min(1f, (chord / 2f) / radius))
        dTheta = spacing / radius
        apexX = if (sideLeft) width - pad - strip / 2f else pad + strip / 2f
        centerY = height / 2f

        bgPath.reset()
        val halfChord = chord / 2f
        if (straight) {
            bgPath.moveTo(apexX, centerY - halfChord)
            bgPath.lineTo(apexX, centerY + halfChord)
        } else {
            val cx = if (sideLeft) apexX - radius else apexX + radius
            val rect = RectF(cx - radius, centerY - radius, cx + radius, centerY + radius)
            val sweep = (theta0 * 180f / PI.toFloat()) * 2f
            val start = if (sideLeft) -sweep / 2f else 180f - sweep / 2f
            bgPath.arcTo(rect, start, sweep, false)
        }
    }

    private fun updateBackgroundPaint() {
        if (width <= 0) return
        val alpha = (dockOpacity / 100f * 255f).toInt().coerceIn(0, 255)
        val top = Color.argb(alpha, 28, 29, 34)
        val bottom = Color.argb((alpha * 0.9f).toInt(), 20, 21, 26)
        val chord = (height - strip - pad * 2f).coerceAtLeast(1f)
        bgPaint.strokeWidth = strip
        bgPaint.shader = LinearGradient(
            0f,
            centerY - chord / 2f - strip / 2f,
            0f,
            centerY + chord / 2f + strip / 2f,
            top,
            bottom,
            Shader.TileMode.CLAMP
        )
        rimPaint.strokeWidth = strip + context.dp(1.4f)
        rimPaint.color = Color.argb((30 * alpha / 255f).toInt(), 255, 255, 255)
    }

    // ------------------------------------------------------------------- draw

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (entries.isEmpty() || width == 0 || height == 0) return

        canvas.drawPath(bgPath, rimPaint)
        canvas.drawPath(bgPath, bgPaint)

        forEachVisible { index, entry, cx, cy, rot, scale, alpha ->
            var drawScale = scale
            if (index == pressedIndex) drawScale *= pressedScale
            drawIcon(canvas, entry, cx, cy, rot, drawScale, alpha)
        }
    }

    private fun drawIcon(
        canvas: Canvas,
        entry: AppEntry,
        cx: Float,
        cy: Float,
        rotation: Float,
        scale: Float,
        alpha: Float
    ) {
        val bitmap = IconLoader.cached(entry.pkg)
        val half = icon / 2f * scale
        val radiusPx = half * 0.42f

        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(rotation)

        clipPath.reset()
        clipPath.addRoundRect(
            -half, -half, half, half, radiusPx, radiusPx, Path.Direction.CW
        )
        canvas.clipPath(clipPath)

        val alphaInt = (alpha * 255f).toInt().coerceIn(0, 255)
        if (bitmap != null) {
            src.set(0, 0, bitmap.width, bitmap.height)
            dst.set(-half, -half, half, half)
            iconPaint.alpha = alphaInt
            canvas.drawBitmap(bitmap, src, dst, iconPaint)
        } else {
            placeholderPaint.alpha = alphaInt
            canvas.drawRoundRect(-half, -half, half, half, radiusPx, radiusPx, placeholderPaint)
        }
        canvas.restore()
    }

    /**
     * Walks the icons that are currently on the arc. [index] is an unbounded
     * virtual index, so the same app cycles around the carousel forever.
     */
    private fun forEachVisible(
        block: (Int, AppEntry, Float, Float, Float, Float, Float) -> Unit
    ) {
        val size = entries.size
        if (size == 0 || dTheta <= 0f) return
        val slots = theta0 / dTheta
        if (slots <= 0f) return

        val base = floor(scrollPos).toInt()
        val reach = ceil(slots).toInt() + 1
        val dir = if (sideLeft) -1f else 1f

        for (k in -reach..reach) {
            val index = base + k
            val d = index - scrollPos
            val edge = abs(d) / slots
            if (edge > 1.02f) continue

            val t = d * dTheta
            val alpha = ((1f - edge) / 0.34f).coerceIn(0f, 1f)
            if (alpha <= 0.01f) continue

            val scale = 1f - 0.16f * edge * edge
            val px = apexX + dir * radius * (1f - cos(t))
            val py = centerY + radius * sin(t)
            val rotation = (if (sideLeft) t else -t) * (180f / PI.toFloat())
            block(index, entries[mod(index, size)], px, py, rotation, scale, alpha)
        }
    }

    // ------------------------------------------------------------------ touch

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (entries.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelMotion()
                downY = event.y
                lastY = event.y
                dragging = false
                pressedIndex = hitTest(event.x, event.y)
                pressedScale = 0.9f
                velocity?.recycle()
                velocity = VelocityTracker.obtain().also { it.addMovement(event) }
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(event)
                val dy = event.y - lastY
                lastY = event.y
                if (!dragging && abs(event.y - downY) > touchSlop) {
                    dragging = true
                    pressedIndex = null
                    pressedScale = 1f
                }
                if (dragging && entries.size > 1) {
                    scrollPos -= dy / spacing
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                velocity?.addMovement(event)
                if (dragging) {
                    velocity?.computeCurrentVelocity(1000)
                    val vy = velocity?.yVelocity ?: 0f
                    if (entries.size > 1 && abs(vy) > context.dp(140f)) {
                        fling(vy)
                    } else {
                        snapToNearest()
                    }
                } else {
                    val hit = pressedIndex
                    pressedIndex = null
                    pressedScale = 1f
                    invalidate()
                    if (hit != null) {
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        listener?.onAppClicked(entries[mod(hit, entries.size)])
                    } else {
                        listener?.onDismiss()
                    }
                }
                velocity?.recycle()
                velocity = null
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                pressedIndex = null
                pressedScale = 1f
                dragging = false
                velocity?.recycle()
                velocity = null
                if (entries.size > 1) snapToNearest()
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun hitTest(x: Float, y: Float): Int? {
        var best: Int? = null
        var bestDistance = icon * 0.66f
        forEachVisible { index, _, cx, cy, _, _, alpha ->
            if (alpha > 0.25f) {
                val dx = x - cx
                val dy = y - cy
                val distance = sqrt(dx * dx + dy * dy)
                if (distance < bestDistance) {
                    bestDistance = distance
                    best = index
                }
            }
        }
        return best
    }

    // -------------------------------------------------------------- carousel

    private fun fling(velocityY: Float) {
        snapAnimator?.cancel()
        scroller.forceFinished(true)
        flingLastY = 0
        scroller.fling(
            0, 0,
            0, (-velocityY).roundToInt(),
            0, 0,
            -4_000_000, 4_000_000,
            0, 0
        )
        flinging = true
        postOnAnimation(flingRunnable)
    }

    private val flingRunnable = object : Runnable {
        override fun run() {
            if (!flinging) return
            if (scroller.computeScrollOffset()) {
                val current = scroller.currY
                scrollPos += (current - flingLastY) / spacing
                flingLastY = current
                invalidate()
                if (scroller.isFinished) {
                    flinging = false
                    snapToNearest()
                } else {
                    postOnAnimation(this)
                }
            } else {
                flinging = false
                snapToNearest()
            }
        }
    }

    private fun snapToNearest() {
        if (entries.size < 2) {
            scrollPos = 0f
            invalidate()
            return
        }
        val target = scrollPos.roundToInt().toFloat()
        if (abs(target - scrollPos) < 0.005f) {
            scrollPos = target
            invalidate()
            return
        }
        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofFloat(scrollPos, target).apply {
            duration = 230
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { animation ->
                scrollPos = animation.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    scrollPos = normalize(scrollPos)
                    invalidate()
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
            })
            start()
        }
    }

    private fun cancelMotion() {
        snapAnimator?.cancel()
        snapAnimator = null
        flinging = false
        scroller.forceFinished(true)
    }

    private fun normalize(value: Float): Float {
        val size = entries.size
        if (size < 2) return 0f
        val wrapped = value % size
        return if (wrapped < 0f) wrapped + size else wrapped
    }

    private fun mod(value: Int, size: Int): Int {
        val wrapped = value % size
        return if (wrapped < 0) wrapped + size else wrapped
    }

    private fun ensureIcons() {
        entries.forEach { entry ->
            if (IconLoader.cached(entry.pkg) == null && requestedIcons.add(entry.pkg)) {
                IconLoader.load(context, entry.pkg) { invalidate() }
            }
        }
    }

    override fun onDetachedFromWindow() {
        cancelMotion()
        velocity?.recycle()
        velocity = null
        super.onDetachedFromWindow()
    }
}
