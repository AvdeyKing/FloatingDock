package com.avdeyking.floatingdock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.min

/**
 * A small rounded card with the contents of a folder. It is a plain custom
 * View on purpose: no inflater, no list widget, just icons and labels drawn on
 * a Canvas.
 */
class FolderPopupView(context: Context) : View(context) {

    interface Listener {
        fun onAppClicked(entry: AppEntry)
        fun onDismiss()
    }

    var listener: Listener? = null

    var folderName = ""
        set(value) {
            field = value
            invalidate()
        }

    var entries: List<AppEntry> = emptyList()
        set(value) {
            field = value
            requestedIcons.clear()
            scrollY = 0f
            ensureIcons()
            requestLayout()
            invalidate()
        }

    var dockOpacity = 90
        set(value) {
            field = value.coerceIn(0, 100)
            updatePaints()
            invalidate()
        }

    private val pad = context.dp(16f)
    private val cellW = context.dp(74f)
    private val cellH = context.dp(88f)
    private val iconSize = context.dp(50f)
    private val titleHeight = context.dp(34f)
    private val columns = 3

    private var scrollY = 0f
    private var maxScroll = 0f
    private var contentHeight = 0

    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var dragging = false
    private var pressed = -1
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(1f).toFloat()
        color = Color.argb(38, 255, 255, 255)
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.icon_placeholder)
    }
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, 15f, resources.displayMetrics
        )
        isFakeBoldText = true
    }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(198, 202, 211)
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, 10.5f, resources.displayMetrics
        )
    }
    private val pressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(34, 255, 255, 255)
    }
    private val scrollPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(70, 255, 255, 255)
    }
    private val clipPath = Path()
    private val src = Rect()
    private val dst = RectF()
    private val requestedIcons = HashSet<String>()

    init {
        setWillNotDraw(false)
        updatePaints()
    }

    fun desiredWidth(): Int = pad * 2 + cellW * columns

    fun desiredHeight(maxHeight: Int): Int {
        val rows = maxOf(1, ceil(entries.size.toFloat() / columns).toInt())
        val full = pad * 2 + titleHeight + rows * cellH
        return min(full, maxHeight)
    }

    private fun updatePaints() {
        bgPaint.color = Color.argb(
            (dockOpacity / 100f * 246f).toInt().coerceIn(0, 255),
            28,
            30,
            36
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val rows = maxOf(1, ceil(entries.size.toFloat() / columns).toInt())
        contentHeight = pad * 2 + titleHeight + rows * cellH
        maxScroll = (contentHeight - h).toFloat().coerceAtLeast(0f)
        scrollY = scrollY.coerceIn(0f, maxScroll)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return

        val radius = context.dp(22f).toFloat()
        canvas.drawRoundRect(
            0f, 0f, width.toFloat(), height.toFloat(), radius, radius, bgPaint
        )
        canvas.drawRoundRect(
            rimPaint.strokeWidth / 2f,
            rimPaint.strokeWidth / 2f,
            width - rimPaint.strokeWidth / 2f,
            height - rimPaint.strokeWidth / 2f,
            radius,
            radius,
            rimPaint
        )

        canvas.save()
        clipPath.reset()
        clipPath.addRoundRect(
            0f, 0f, width.toFloat(), height.toFloat(), radius, radius, Path.Direction.CW
        )
        canvas.clipPath(clipPath)

        val title = TextUtils.ellipsize(
            folderName,
            titlePaint,
            (width - pad * 2).toFloat(),
            TextUtils.TruncateAt.END
        )
        canvas.drawText(title, 0, title.length, pad.toFloat(), pad + titleHeight * 0.66f, titlePaint)

        val gridTop = pad + titleHeight - scrollY
        for (i in entries.indices) {
            val col = i % columns
            val row = i / columns
            val cellX = pad + col * cellW
            val cellY = gridTop + row * cellH
            if (cellY + cellH < 0f || cellY > height) continue

            if (i == pressed) {
                canvas.drawRoundRect(
                    cellX + context.dp(3f).toFloat(),
                    cellY + context.dp(3f).toFloat(),
                    cellX + cellW - context.dp(3f).toFloat(),
                    cellY + cellH - context.dp(3f).toFloat(),
                    context.dp(16f).toFloat(),
                    context.dp(16f).toFloat(),
                    pressPaint
                )
            }

            val centreX = cellX + cellW / 2f
            val iconTop = cellY + context.dp(7f)
            drawIcon(canvas, entries[i].pkg, centreX, iconTop + iconSize / 2f)

            val label = TextUtils.ellipsize(
                entries[i].label,
                labelPaint,
                (cellW - context.dp(6f)).toFloat(),
                TextUtils.TruncateAt.END
            )
            val labelY = iconTop + iconSize + context.dp(15f)
            canvas.drawText(
                label, 0, label.length,
                centreX - labelPaint.measureText(label, 0, label.length) / 2f,
                labelY,
                labelPaint
            )
        }

        if (maxScroll > 0f) {
            val trackTop = pad + titleHeight
            val trackHeight = (height - trackTop - pad).toFloat()
            val thumbHeight = (trackHeight * height / contentHeight.toFloat())
                .coerceIn(context.dp(24f).toFloat(), trackHeight)
            val thumbTop = trackTop + (trackHeight - thumbHeight) * (scrollY / maxScroll)
            canvas.drawRoundRect(
                width - context.dp(4f).toFloat(),
                thumbTop,
                width - context.dp(2f).toFloat(),
                thumbTop + thumbHeight,
                context.dp(1f).toFloat(),
                context.dp(1f).toFloat(),
                scrollPaint
            )
        }

        canvas.restore()
    }

    private fun drawIcon(canvas: Canvas, packageName: String, x: Float, y: Float) {
        val half = iconSize / 2f
        val corner = half * 0.42f
        clipPath.reset()
        clipPath.addRoundRect(
            x - half, y - half, x + half, y + half, corner, corner, Path.Direction.CW
        )
        canvas.save()
        canvas.clipPath(clipPath)

        val bitmap = IconLoader.cached(packageName)
        if (bitmap != null) {
            src.set(0, 0, bitmap.width, bitmap.height)
            dst.set(x - half, y - half, x + half, y + half)
            iconPaint.alpha = 255
            canvas.drawBitmap(bitmap, src, dst, iconPaint)
        } else {
            placeholderPaint.alpha = 255
            canvas.drawRoundRect(
                x - half, y - half, x + half, y + half, corner, corner, placeholderPaint
            )
        }
        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                lastY = event.y
                dragging = false
                pressed = hitTest(event.x, event.y)
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dy = event.y - lastY
                lastY = event.y
                if (!dragging && hypot(event.x - downX, event.y - downY) > touchSlop) {
                    dragging = true
                    pressed = -1
                    invalidate()
                }
                if (dragging && maxScroll > 0f) {
                    scrollY = (scrollY - dy).coerceIn(0f, maxScroll)
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    dragging = false
                    pressed = -1
                    invalidate()
                } else {
                    val hit = pressed
                    pressed = -1
                    invalidate()
                    if (hit >= 0) {
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        listener?.onAppClicked(entries[hit])
                    } else {
                        listener?.onDismiss()
                    }
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                pressed = -1
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun hitTest(x: Float, y: Float): Int {
        val gridTop = pad + titleHeight - scrollY
        for (i in entries.indices) {
            val col = i % columns
            val row = i / columns
            val cellX = pad + col * cellW
            val cellY = gridTop + row * cellH
            if (x >= cellX && x <= cellX + cellW && y >= cellY && y <= cellY + cellH) {
                return i
            }
        }
        return -1
    }

    private fun ensureIcons() {
        entries.forEach { entry ->
            if (IconLoader.cached(entry.pkg) == null && requestedIcons.add(entry.pkg)) {
                IconLoader.load(context, entry.pkg) { invalidate() }
            }
        }
    }
}
