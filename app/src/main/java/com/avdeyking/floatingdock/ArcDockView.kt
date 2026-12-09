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
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The dock: a quarter-ellipse that sweeps around the bottom corner of the
 * screen, from the middle of the bottom edge up to the middle of the side.
 * That follows the natural arc of a thumb. Icons are laid out at equal
 * distances along the curve and the list is an endless carousel: flick up or
 * down and it wraps around forever, then snaps to an icon.
 */
class ArcDockView(context: Context) : View(context) {

    interface Listener {
        fun onItemClicked(item: DockItem)
        fun onDismiss()
    }

    var listener: Listener? = null

    var items: List<DockItem> = emptyList()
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

    /** 30..100: how much of the corner sweep is visible. */
    var lengthPercent = 100
        set(value) {
            field = value.coerceIn(10, 100)
            recompute()
            invalidate()
        }

    /** 0..100: where the visible segment sits along the corner sweep. */
    var positionPercent = 50
        set(value) {
            field = value.coerceIn(0, 100)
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

    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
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

    private var edge = 0f
    private var cx = 0f
    private var cy = 0f
    private var rx = 1f
    private var ry = 1f

    private val sampleX = FloatArray(SAMPLES + 1)
    private val sampleY = FloatArray(SAMPLES + 1)
    private val cumulative = FloatArray(SAMPLES + 1)
    private var totalLength = 0f
    private var visibleLength = 0f
    private var startS = 0f
    private var endS = 0f
    private var centreS = 0f
    private var dirX = 0f
    private var dirY = -1f
    private var centreTangent = 0f

    private val pointA = FloatArray(2)
    private val pointB = FloatArray(2)
    private val tangentA = FloatArray(2)
    private val tangentB = FloatArray(2)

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
    private val folderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val homePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.accent)
    }
    private val homeGlyph = context.getDrawable(R.drawable.ic_home)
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
    }

    private fun recompute() {
        if (width <= 0 || height <= 0) return

        edge = strip / 2f + pad
        cx = if (sideLeft) edge else width - edge
        cy = height - edge
        rx = (width - 2f * edge).coerceAtLeast(1f)
        ry = (height - 2f * edge).coerceAtLeast(1f)

        for (i in 0..SAMPLES) {
            val theta = i * (PI.toFloat() / 2f) / SAMPLES
            sampleX[i] = cx + (if (sideLeft) rx * cos(theta) else -rx * cos(theta))
            sampleY[i] = cy - ry * sin(theta)
            if (i == 0) {
                cumulative[i] = 0f
            } else {
                cumulative[i] = cumulative[i - 1] +
                    hypot(sampleX[i] - sampleX[i - 1], sampleY[i] - sampleY[i - 1])
            }
        }
        totalLength = cumulative[SAMPLES]
        if (totalLength <= 0f) return

        val minLength = min(spacing * 1.2f, totalLength)
        visibleLength = (totalLength * lengthPercent / 100f).coerceIn(minLength, totalLength)
        val free = (totalLength - visibleLength).coerceAtLeast(0f)
        startS = free * positionPercent / 100f
        endS = startS + visibleLength
        centreS = (startS + endS) / 2f

        pointAt(startS, pointA)
        pointAt(endS, pointB)
        val dx = pointB[0] - pointA[0]
        val dy = pointB[1] - pointA[1]
        val len = hypot(dx, dy).coerceAtLeast(1f)
        dirX = dx / len
        dirY = dy / len
        centreTangent = tangentAt(centreS)

        buildBackgroundPath()
        updateBackgroundPaint()
    }

    private fun pointAt(s: Float, out: FloatArray) {
        val target = s.coerceIn(0f, totalLength)
        var lo = 0
        var hi = SAMPLES
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (cumulative[mid] <= target) lo = mid else hi = mid
        }
        val segment = cumulative[hi] - cumulative[lo]
        val f = if (segment > 0f) (target - cumulative[lo]) / segment else 0f
        out[0] = sampleX[lo] + (sampleX[hi] - sampleX[lo]) * f
        out[1] = sampleY[lo] + (sampleY[hi] - sampleY[lo]) * f
    }

    private fun tangentAt(s: Float): Float {
        val d = (totalLength * 0.002f).coerceAtLeast(1f)
        pointAt(s - d, tangentA)
        pointAt(s + d, tangentB)
        return atan2(tangentB[1] - tangentA[1], tangentB[0] - tangentA[0])
    }

    private fun buildBackgroundPath() {
        bgPath.reset()
        pointAt(startS, pointA)
        bgPath.moveTo(pointA[0], pointA[1])
        val span = (endS - startS).coerceAtLeast(1f)
        val steps = max(8, (span / context.dp(6f)).toInt()).coerceAtMost(140)
        for (i in 1..steps) {
            pointAt(startS + span * i / steps, pointA)
            bgPath.lineTo(pointA[0], pointA[1])
        }
    }

    private fun updateBackgroundPaint() {
        if (width <= 0 || height <= 0 || totalLength <= 0f) return
        val alpha = (dockOpacity / 100f * 255f).toInt().coerceIn(0, 255)
        val startColor = Color.argb(alpha, 28, 29, 34)
        val endColor = Color.argb((alpha * 0.9f).toInt(), 20, 21, 26)
        bgPaint.strokeWidth = strip
        pointAt(startS, pointA)
        pointAt(endS, pointB)
        bgPaint.shader = LinearGradient(
            pointA[0],
            pointA[1],
            pointB[0],
            pointB[1],
            startColor,
            endColor,
            Shader.TileMode.CLAMP
        )
        rimPaint.strokeWidth = strip + context.dp(1.4f)
        rimPaint.color = Color.argb((30 * alpha / 255f).toInt(), 255, 255, 255)
    }

    // ------------------------------------------------------------------- draw

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (items.isEmpty() || width == 0 || height == 0 || totalLength <= 0f) return

        canvas.drawPath(bgPath, rimPaint)
        canvas.drawPath(bgPath, bgPaint)

        forEachVisible { index, item, x, y, rotation, scale, alpha ->
            var drawScale = scale
            if (index == pressedIndex) drawScale *= pressedScale
            when (item) {
                is DockItem.App ->
                    drawApp(canvas, item.entry, x, y, rotation, drawScale, alpha)
                is DockItem.Folder ->
                    drawFolder(canvas, item, x, y, rotation, drawScale, alpha)
                is DockItem.Home ->
                    drawHome(canvas, x, y, rotation, drawScale, alpha)
            }
        }
    }

    private fun drawApp(
        canvas: Canvas,
        entry: AppEntry,
        x: Float,
        y: Float,
        rotation: Float,
        scale: Float,
        alpha: Float
    ) {
        val half = icon / 2f * scale
        val corner = half * 0.42f

        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(rotation)

        clipPath.reset()
        clipPath.addRoundRect(-half, -half, half, half, corner, corner, Path.Direction.CW)
        canvas.clipPath(clipPath)

        val alphaInt = (alpha * 255f).toInt().coerceIn(0, 255)
        val bitmap = IconLoader.cached(entry.pkg)
        if (bitmap != null) {
            src.set(0, 0, bitmap.width, bitmap.height)
            dst.set(-half, -half, half, half)
            iconPaint.alpha = alphaInt
            canvas.drawBitmap(bitmap, src, dst, iconPaint)
        } else {
            placeholderPaint.alpha = alphaInt
            canvas.drawRoundRect(-half, -half, half, half, corner, corner, placeholderPaint)
        }
        canvas.restore()
    }

    private fun drawFolder(
        canvas: Canvas,
        folder: DockItem.Folder,
        x: Float,
        y: Float,
        rotation: Float,
        scale: Float,
        alpha: Float
    ) {
        val half = icon / 2f * scale
        val corner = half * 0.42f

        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(rotation)

        folderPaint.alpha = (alpha * 255f * 0.30f).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(-half, -half, half, half, corner, corner, folderPaint)

        val members = folder.apps
        val count = min(4, members.size)
        val step = half * 0.5f
        val mini = half * 0.80f
        when (count) {
            1 -> drawMini(canvas, members[0].pkg, 0f, 0f, half * 0.95f, alpha)
            2 -> {
                drawMini(canvas, members[0].pkg, -step, 0f, mini, alpha)
                drawMini(canvas, members[1].pkg, step, 0f, mini, alpha)
            }
            3 -> {
                drawMini(canvas, members[0].pkg, -step, -step, mini, alpha)
                drawMini(canvas, members[1].pkg, step, -step, mini, alpha)
                drawMini(canvas, members[2].pkg, 0f, step, mini, alpha)
            }
            else -> {
                drawMini(canvas, members[0].pkg, -step, -step, mini, alpha)
                drawMini(canvas, members[1].pkg, step, -step, mini, alpha)
                drawMini(canvas, members[2].pkg, -step, step, mini, alpha)
                drawMini(canvas, members[3].pkg, step, step, mini, alpha)
            }
        }
        canvas.restore()
    }

    private fun drawHome(
        canvas: Canvas,
        x: Float,
        y: Float,
        rotation: Float,
        scale: Float,
        alpha: Float
    ) {
        val half = icon / 2f * scale
        val corner = half * 0.42f

        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(rotation)

        homePaint.alpha = (alpha * 255f * 0.34f).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(-half, -half, half, half, corner, corner, homePaint)

        val glyph = homeGlyph
        if (glyph != null) {
            val size = (half * 0.70f).toInt()
            glyph.setBounds(-size, -size, size, size)
            glyph.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
            glyph.draw(canvas)
        }
        canvas.restore()
    }

    private fun drawMini(
        canvas: Canvas,
        packageName: String,
        x: Float,
        y: Float,
        size: Float,
        alpha: Float
    ) {
        val half = size / 2f
        val corner = half * 0.42f
        clipPath.reset()
        clipPath.addRoundRect(
            x - half, y - half, x + half, y + half, corner, corner, Path.Direction.CW
        )
        canvas.save()
        canvas.clipPath(clipPath)

        val alphaInt = (alpha * 255f).toInt().coerceIn(0, 255)
        val bitmap = IconLoader.cached(packageName)
        if (bitmap != null) {
            src.set(0, 0, bitmap.width, bitmap.height)
            dst.set(x - half, y - half, x + half, y + half)
            iconPaint.alpha = alphaInt
            canvas.drawBitmap(bitmap, src, dst, iconPaint)
        } else {
            placeholderPaint.alpha = alphaInt
            canvas.drawRoundRect(
                x - half, y - half, x + half, y + half, corner, corner, placeholderPaint
            )
        }
        canvas.restore()
    }

    /**
     * Walks the items that are currently on the arc. [index] is an unbounded
     * virtual index, so the same apps cycle around the carousel forever.
     */
    private fun forEachVisible(
        block: (Int, DockItem, Float, Float, Float, Float, Float) -> Unit
    ) {
        val size = items.size
        if (size == 0 || visibleLength <= 0f || spacing <= 0f) return

        val base = floor(scrollPos).toInt()
        val reach = ceil(visibleLength / spacing).toInt() + 2
        val fade = spacing * 0.95f

        for (k in -reach..reach) {
            val index = base + k
            val s = centreS + (scrollPos - index) * spacing
            val over = max(startS - s, s - endS)
            val alpha = (1f - over / fade).coerceIn(0f, 1f)
            if (alpha <= 0.02f) continue

            val edge = 1f - alpha
            val scale = 1f - 0.14f * edge * edge
            pointAt(s, pointA)
            val rotation =
                (tangentAt(s) - centreTangent) * (180f / PI.toFloat()) * ROTATION_FACTOR
            block(index, items[mod(index, size)], pointA[0], pointA[1], rotation, scale, alpha)
        }
    }

    // ------------------------------------------------------------------ touch

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (items.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelMotion()
                downX = event.x
                downY = event.y
                lastX = event.x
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
                val dx = event.x - lastX
                val dy = event.y - lastY
                lastX = event.x
                lastY = event.y
                if (!dragging && hypot(event.x - downX, event.y - downY) > touchSlop) {
                    dragging = true
                    pressedIndex = null
                    pressedScale = 1f
                }
                if (dragging && items.size > 1) {
                    scrollPos += (dx * dirX + dy * dirY) / spacing
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                velocity?.addMovement(event)
                if (dragging) {
                    velocity?.computeCurrentVelocity(1000)
                    val vx = velocity?.xVelocity ?: 0f
                    val vy = velocity?.yVelocity ?: 0f
                    val along = vx * dirX + vy * dirY
                    if (items.size > 1 && abs(along) > context.dp(140f)) {
                        fling(along)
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
                        listener?.onItemClicked(items[mod(hit, items.size)])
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
                if (items.size > 1) snapToNearest()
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
                val distance = hypot(dx, dy)
                if (distance < bestDistance) {
                    bestDistance = distance
                    best = index
                }
            }
        }
        return best
    }

    // -------------------------------------------------------------- carousel

    private fun fling(velocityAlong: Float) {
        snapAnimator?.cancel()
        scroller.forceFinished(true)
        flingLastY = 0
        scroller.fling(
            0, 0,
            0, velocityAlong.roundToInt(),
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
        if (items.size < 2) {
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
        val size = items.size
        if (size < 2) return 0f
        val wrapped = value % size
        return if (wrapped < 0f) wrapped + size else wrapped
    }

    private fun mod(value: Int, size: Int): Int {
        val wrapped = value % size
        return if (wrapped < 0) wrapped + size else wrapped
    }

    private fun ensureIcons() {
        items.forEach { item ->
            when (item) {
                is DockItem.App -> requestIcon(item.entry.pkg)
                is DockItem.Folder -> item.apps.take(4).forEach { requestIcon(it.pkg) }
                is DockItem.Home -> Unit
            }
        }
    }

    private fun requestIcon(packageName: String) {
        if (IconLoader.cached(packageName) == null && requestedIcons.add(packageName)) {
            IconLoader.load(context, packageName) { invalidate() }
        }
    }

    override fun onDetachedFromWindow() {
        cancelMotion()
        velocity?.recycle()
        velocity = null
        super.onDetachedFromWindow()
    }

    private companion object {
        const val SAMPLES = 160

        /** How much of the tangent angle the icons follow (0 = upright). */
        const val ROTATION_FACTOR = 0.45f
    }
}
