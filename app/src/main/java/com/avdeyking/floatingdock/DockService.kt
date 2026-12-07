package com.avdeyking.floatingdock

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import kotlin.math.min

/**
 * Hosts the floating ball and the dock window. One foreground service, two
 * lightweight overlay windows, zero polling and no wake locks.
 */
class DockService : Service(), BubbleView.Listener {

    private lateinit var wm: WindowManager
    private lateinit var prefs: Prefs

    private var bubble: BubbleView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null

    private var dock: View? = null
    private var scrim: View? = null
    private var dockOpen = false
    private var dockOnLeft = true

    private var dragStartX = 0
    private var dragStartY = 0
    private var snapAnimator: ValueAnimator? = null

    private var screenW = 0
    private var screenH = 0
    private var insetLeft = 0
    private var insetTop = 0
    private var insetRight = 0
    private var insetBottom = 0

    private val prefListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key -> handlePrefChange(key) }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createChannel()
        startInForeground()
        running = true
        prefs.registerListener(prefListener)

        if (!Settings.canDrawOverlays(this)) {
            prefs.enabled = false
            stopSelf()
            return
        }

        updateMetrics()
        showBubble()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            prefs.enabled = false
            stopSelf()
            return START_NOT_STICKY
        }
        if (!Settings.canDrawOverlays(this)) {
            prefs.enabled = false
            stopSelf()
            return START_NOT_STICKY
        }
        updateMetrics()
        if (bubble == null) showBubble()
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        snapAnimator?.cancel()
        snapAnimator = null
        closeDock(false)
        removeBubble()
        prefs.unregisterListener(prefListener)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (bubbleParams == null) return
        closeDock(false)
        saveBubblePosition() // still using the old screen metrics
        updateMetrics()
        removeBubble()
        showBubble()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ---------------------------------------------------------------- geometry

    private fun updateMetrics() {
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = wm.currentWindowMetrics
            val bounds = metrics.bounds
            screenW = bounds.width()
            screenH = bounds.height()
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            insetLeft = insets.left
            insetTop = insets.top
            insetRight = insets.right
            insetBottom = insets.bottom
        } else {
            val dm = resources.displayMetrics
            screenW = dm.widthPixels
            screenH = dm.heightPixels
            val statusId = resources.getIdentifier("status_bar_height", "dimen", "android")
            insetTop = if (statusId > 0) resources.getDimensionPixelSize(statusId) else dp(24f)
            val navId = resources.getIdentifier("navigation_bar_height", "dimen", "android")
            insetBottom = if (navId > 0) resources.getDimensionPixelSize(navId) else dp(48f)
        }
    }

    private fun maxBubbleX(width: Int): Int =
        (screenW - insetRight - width).coerceAtLeast(insetLeft)

    private fun maxBubbleY(height: Int): Int =
        (screenH - insetBottom - height).coerceAtLeast(insetTop)

    // ------------------------------------------------------------------ bubble

    private fun showBubble(xOverride: Int? = null, yOverride: Int? = null) {
        if (bubble != null) return
        val size = dp(prefs.bubbleSizeDp.toFloat())
        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            x = xOverride ?: (prefs.bubbleX * screenW - size / 2f).toInt()
            y = yOverride ?: (prefs.bubbleY * screenH - size / 2f).toInt()
            x = x.coerceIn(insetLeft, maxBubbleX(size))
            y = y.coerceIn(insetTop, maxBubbleY(size))
        }

        val view = BubbleView(this, prefs.bubbleOpacity).apply {
            listener = this@DockService
        }

        try {
            wm.addView(view, params)
            bubble = view
            bubbleParams = params
        } catch (_: Exception) {
            prefs.enabled = false
            stopSelf()
        }
    }

    private fun recreateBubble() {
        val params = bubbleParams ?: return
        val centreX = params.x + params.width / 2f
        val centreY = params.y + params.height / 2f
        val newSize = dp(prefs.bubbleSizeDp.toFloat())
        removeBubble()
        showBubble(
            (centreX - newSize / 2f).toInt(),
            (centreY - newSize / 2f).toInt()
        )
    }

    private fun removeBubble() {
        removeWindow(bubble)
        bubble = null
        bubbleParams = null
    }

    private fun updateBubbleLayout() {
        val view = bubble ?: return
        val params = bubbleParams ?: return
        try {
            wm.updateViewLayout(view, params)
        } catch (_: Exception) {
            // Window may have been removed by the system.
        }
    }

    private fun saveBubblePosition() {
        val params = bubbleParams ?: return
        if (screenW <= 0 || screenH <= 0) return
        prefs.bubbleX = (params.x + params.width / 2f) / screenW
        prefs.bubbleY = (params.y + params.height / 2f) / screenH
    }

    private fun snapBubble() {
        val params = bubbleParams ?: return
        val rightX = maxBubbleX(params.width)
        val target = if (params.x + params.width / 2f < screenW / 2f) insetLeft else rightX

        if (params.x == target) {
            saveBubblePosition()
            bubble?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            return
        }

        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofInt(params.x, target).apply {
            duration = 190
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { animation ->
                params.x = animation.animatedValue as Int
                updateBubbleLayout()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    saveBubblePosition()
                    bubble?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    snapAnimator = null
                }
            })
            start()
        }
    }

    // The four callbacks below come from BubbleView.

    override fun onTap() {
        if (dockOpen) closeDock() else openDock()
    }

    override fun onLongPress() {
        closeDock(false)
        openMain()
    }

    override fun onDragStart() {
        snapAnimator?.cancel()
        snapAnimator = null
        val params = bubbleParams ?: return
        dragStartX = params.x
        dragStartY = params.y
        if (dockOpen) closeDock(false)
    }

    override fun onDrag(totalDx: Float, totalDy: Float) {
        val params = bubbleParams ?: return
        params.x = (dragStartX + totalDx.toInt())
            .coerceIn(insetLeft, maxBubbleX(params.width))
        params.y = (dragStartY + totalDy.toInt())
            .coerceIn(insetTop, maxBubbleY(params.height))
        updateBubbleLayout()
    }

    override fun onDragEnd() {
        if (prefs.snapToEdge) {
            snapBubble()
        } else {
            saveBubblePosition()
            bubble?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    // -------------------------------------------------------------------- dock

    private fun openDock() {
        if (dockOpen || bubble == null) return

        val keys = prefs.apps
        if (keys.isEmpty()) {
            toast(getString(R.string.toast_add_apps))
            openMain()
            return
        }

        val entries = AppRepository.resolve(this, keys)
        if (entries.isEmpty()) {
            toast(getString(R.string.toast_add_apps))
            openMain()
            return
        }

        updateMetrics()

        val sideLeft = when (prefs.dockSide) {
            Prefs.SIDE_LEFT -> true
            Prefs.SIDE_RIGHT -> false
            else -> {
                val params = bubbleParams
                params == null || params.x + params.width / 2f < screenW / 2f
            }
        }
        dockOnLeft = sideLeft

        val margin = dp(10f)
        val panelWidth = dp(72f)
        val iconSize = dp(48f)
        val gap = dp(8f)
        val padding = dp(12f)
        val contentHeight = padding * 2 + entries.size * iconSize +
            (entries.size - 1).coerceAtLeast(0) * gap
        val maxHeight = min(
            (screenH * 0.62f).toInt(),
            screenH - insetTop - insetBottom - dp(24f)
        )
        val panelHeight = contentHeight.coerceIn(dp(64f), maxHeight.coerceAtLeast(dp(64f)))

        val panel = buildDock(entries, iconSize, gap)
        val panelView = FrameLayout(this).apply {
            setPadding(padding, padding, padding, padding)
            background = dockBackground()
            alpha = 0f
            translationX = if (sideLeft) -dp(26f).toFloat() else dp(26f).toFloat()
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        scroll.addView(panel, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        panelView.addView(
            scroll,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val x = if (sideLeft) {
            insetLeft + margin
        } else {
            (screenW - insetRight - panelWidth - margin).coerceAtLeast(insetLeft)
        }
        val minY = insetTop + dp(8f)
        val y = ((screenH - panelHeight) / 2)
            .coerceIn(minY, (screenH - insetBottom - panelHeight - dp(8f)).coerceAtLeast(minY))

        val params = WindowManager.LayoutParams(
            panelWidth,
            panelHeight,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
        }

        val scrimView = View(this).apply {
            setBackgroundColor(getColor(R.color.scrim))
            alpha = 0f
            isClickable = true
            setOnClickListener { closeDock() }
        }
        val scrimParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        try {
            wm.addView(scrimView, scrimParams)
            wm.addView(panelView, params)
        } catch (_: Exception) {
            removeWindow(scrimView)
            removeWindow(panelView)
            return
        }

        scrim = scrimView
        dock = panelView
        dockOpen = true
        bubble?.alpha = 0f

        panelView.post {
            if (dock !== panelView) return@post
            panelView.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(220)
                .setInterpolator(DecelerateInterpolator(1.5f))
                .start()
            scrimView.animate()
                .alpha(1f)
                .setDuration(180)
                .start()
        }
    }

    private fun buildDock(entries: List<AppEntry>, iconSize: Int, gap: Int): LinearLayout {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        entries.forEachIndexed { index, entry ->
            val icon = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(iconSize, iconSize).apply {
                    bottomMargin = if (index == entries.lastIndex) 0 else gap
                }
                setBackgroundResource(R.drawable.bg_dock_icon)
                roundIcon(15f)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = getString(R.string.open_app, entry.label)
                isClickable = true
                isFocusable = true
                setOnClickListener { openApp(entry) }
                setOnTouchListener(pressScale)
                tag = entry.pkg
            }
            icon.setImageBitmap(IconLoader.cached(entry.pkg))
            IconLoader.load(this, entry.pkg) { bitmap ->
                if (bitmap != null && icon.tag == entry.pkg) {
                    icon.setImageBitmap(bitmap)
                }
            }
            column.addView(icon)
        }
        return column
    }

    @SuppressLint("ClickableViewAccessibility")
    private val pressScale = View.OnTouchListener { view, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN ->
                view.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90).start()

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                view.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
        }
        false
    }

    private fun dockBackground(): GradientDrawable {
        val alpha = (prefs.dockOpacity / 100f * 255f).toInt().coerceIn(0, 255)
        val top = Color.argb(alpha, 27, 28, 33)
        val bottom = Color.argb((alpha * 0.92f).toInt(), 20, 21, 26)
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(top, bottom)
        ).apply {
            cornerRadius = dp(26f).toFloat()
            setStroke(
                dp(1f),
                Color.argb((42 * alpha / 255f).toInt().coerceAtLeast(0), 255, 255, 255)
            )
        }
    }

    private fun closeDock(animate: Boolean = true) {
        val panel = dock
        val scrimView = scrim
        dock = null
        scrim = null
        dockOpen = false
        bubble?.alpha = 1f
        if (panel == null) return

        if (!animate) {
            removeWindow(panel)
            removeWindow(scrimView)
            return
        }

        val offset = if (dockOnLeft) -dp(32f).toFloat() else dp(32f).toFloat()
        panel.animate()
            .alpha(0f)
            .translationX(offset)
            .setDuration(160)
            .setInterpolator(AccelerateInterpolator())
            .withEndAction {
                removeWindow(panel)
                removeWindow(scrimView)
            }
            .start()
        scrimView?.animate()
            ?.alpha(0f)
            ?.setDuration(160)
            ?.start()
    }

    private fun openApp(entry: AppEntry) {
        closeDock(false)
        val intent = packageManager.getLaunchIntentForPackage(entry.pkg)
        if (intent == null) {
            toast(getString(R.string.toast_app_missing))
            return
        }
        intent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        )
        try {
            startActivity(intent)
        } catch (_: Exception) {
            toast(getString(R.string.toast_cant_open))
        }
    }

    private fun openMain() {
        try {
            startActivity(
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
            // Nothing sensible to do.
        }
    }

    private fun handlePrefChange(key: String?) {
        when (key) {
            Prefs.KEY_APPS -> if (dockOpen) closeDock(false)
            Prefs.KEY_BUBBLE_SIZE, Prefs.KEY_BUBBLE_OPACITY -> recreateBubble()
            Prefs.KEY_SIDE, Prefs.KEY_DOCK_OPACITY -> if (dockOpen) closeDock(false)
        }
    }

    private fun removeWindow(view: View?) {
        if (view == null) return
        try {
            wm.removeView(view)
        } catch (_: Exception) {
            // Already detached.
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    // ------------------------------------------------------------ notification

    private fun createChannel() {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel),
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = getString(R.string.notif_channel_desc)
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_SECRET
        }
        manager.createNotificationChannel(channel)
    }

    private fun startInForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, DockService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setShowWhen(false)
            .setSound(null)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .addAction(R.drawable.ic_close, getString(R.string.stop), stopIntent)
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.avdeyking.floatingdock.action.STOP"
        private const val CHANNEL_ID = "floating_dock"
        private const val NOTIFICATION_ID = 42

        /** Only meaningful inside the current process; used by MainActivity. */
        @Volatile
        var running: Boolean = false
            private set
    }
}
