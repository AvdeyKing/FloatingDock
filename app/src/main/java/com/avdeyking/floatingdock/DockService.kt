package com.avdeyking.floatingdock

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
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
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.Toast

/**
 * Hosts the floating ball and the dock window. One foreground service, two
 * lightweight overlay windows, zero polling and no wake locks.
 */
class DockService : Service(), BubbleView.Listener, ArcDockView.Listener {

    private lateinit var wm: WindowManager
    private lateinit var prefs: Prefs

    private var bubble: BubbleView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null

    private var dock: View? = null
    private var scrim: View? = null
    private var folderPopup: FolderPopupView? = null
    private var folderScrim: View? = null
    private var dockOpen = false
    private var dockOnLeft = true
    private var imeVisible = false

    private var dragStartX = 0
    private var dragStartY = 0
    private var snapAnimator: ValueAnimator? = null

    private val uiHandler = Handler(Looper.getMainLooper())
    private var imeWatch: Runnable? = null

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
        imeWatch?.let { uiHandler.removeCallbacks(it) }
        imeWatch = null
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

        if (imeVisible) {
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }

        try {
            wm.addView(view, params)
            bubble = view
            bubbleParams = params
        } catch (_: Exception) {
            prefs.enabled = false
            stopSelf()
            return
        }

        if (imeVisible) view.alpha = 0f

        startImeWatch()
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
        if (prefs.snapToEdge) {
            val params = bubbleParams ?: return
            params.x = if (params.x + params.width / 2f < screenW / 2f) {
                insetLeft
            } else {
                maxBubbleX(params.width)
            }
            updateBubbleLayout()
            saveBubblePosition()
        }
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

        val apps = AppRepository.resolve(this, prefs.apps).let { resolved ->
            if (prefs.sortByUsage) {
                resolved.sortedWith(compareByDescending { prefs.usageScore(it.pkg) })
            } else {
                resolved
            }
        }
        val items = ArrayList<DockItem>(apps.size + prefs.folders.size + 1)
        apps.forEach { items.add(DockItem.App(it)) }
        prefs.folders.forEach { folder ->
            val entries = AppRepository.resolve(this, folder.apps)
            if (entries.isNotEmpty()) {
                items.add(DockItem.Folder(folder.id, folder.name, entries))
            }
        }
        if (prefs.homeButton) items.add(DockItem.Home)
        if (items.isEmpty()) {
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

        val strip = dp(64f)
        val viewPad = dp(6f)
        val edge = strip / 2f + viewPad
        val usableW = (screenW - insetLeft - insetRight).coerceAtLeast(dp(200f))
        val usableH = (screenH - insetTop - insetBottom).coerceAtLeast(dp(200f))
        val radiusScale = prefs.dockRadius / 100f
        val radiusX = ((usableW / 2f - edge) * radiusScale).coerceAtLeast(dp(48f).toFloat())
        val radiusY = ((usableH / 2f - edge) * radiusScale).coerceAtLeast(dp(48f).toFloat())
        val width = (radiusX + strip + viewPad * 2).toInt()
        val height = (radiusY + strip + viewPad * 2).toInt()
        val x = if (sideLeft) insetLeft else screenW - insetRight - width
        val y = screenH - insetBottom - height

        val panelView = ArcDockView(this).apply {
            listener = this@DockService
            this.items = items
            this.sideLeft = sideLeft
            lengthPercent = prefs.dockLength
            positionPercent = prefs.dockPosition
            dockOpacity = prefs.dockOpacity
            alpha = 0f
            translationX = if (sideLeft) -dp(18f).toFloat() else dp(18f).toFloat()
        }

        val params = WindowManager.LayoutParams(
            width,
            height,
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
        bubble?.animate()?.alpha(0f)?.setDuration(120)?.start()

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

    override fun onItemClicked(item: DockItem) {
        when (item) {
            is DockItem.App -> openApp(item.entry)
            is DockItem.Folder -> openFolder(item)
            is DockItem.Home -> goHome()
        }
    }

    override fun onDismiss() {
        closeDock()
    }

    private fun openFolder(folder: DockItem.Folder) {
        if (folderPopup != null) return

        val maxHeight = (screenH * 0.62f).toInt().coerceAtLeast(dp(240f))
        val popup = FolderPopupView(this).apply {
            listener = object : FolderPopupView.Listener {
                override fun onAppClicked(entry: AppEntry) {
                    closeFolder(false)
                    openApp(entry)
                }

                override fun onDismiss() {
                    closeFolder()
                }
            }
            folderName = folder.name
            entries = folder.apps
            dockOpacity = prefs.dockOpacity
            alpha = 0f
            scaleX = 0.92f
            scaleY = 0.92f
        }

        val width = popup.desiredWidth()
        val height = popup.desiredHeight(maxHeight)
        val x = ((screenW - width) / 2).coerceAtLeast(0)
        val y = ((screenH - height) / 2).coerceAtLeast(0)

        val popupParams = WindowManager.LayoutParams(
            width,
            height,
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
            setBackgroundColor(0x33000000)
            alpha = 0f
            isClickable = true
            setOnClickListener { closeFolder() }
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
            wm.addView(popup, popupParams)
        } catch (_: Exception) {
            removeWindow(scrimView)
            removeWindow(popup)
            return
        }

        folderScrim = scrimView
        folderPopup = popup

        popup.post {
            if (folderPopup !== popup) return@post
            popup.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(160)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
            scrimView.animate().alpha(1f).setDuration(140).start()
        }
    }

    private fun closeFolder(animate: Boolean = true) {
        val popup = folderPopup
        val scrimView = folderScrim
        folderPopup = null
        folderScrim = null
        if (popup == null) return

        if (!animate) {
            removeWindow(popup)
            removeWindow(scrimView)
            return
        }

        popup.animate()
            .alpha(0f)
            .scaleX(0.94f)
            .scaleY(0.94f)
            .setDuration(120)
            .withEndAction {
                removeWindow(popup)
                removeWindow(scrimView)
            }
            .start()
        scrimView?.animate()?.alpha(0f)?.setDuration(120)?.start()
    }

    private fun closeDock(animate: Boolean = true) {
        closeFolder(false)

        val panel = dock
        val scrimView = scrim
        dock = null
        scrim = null
        dockOpen = false
        if (panel == null) return

        // Stop whatever the opening animation is still doing, so the fade-out
        // below starts from the current state instead of fighting it.
        panel.animate().cancel()
        scrimView?.animate()?.cancel()

        if (!animate) {
            removeWindow(panel)
            removeWindow(scrimView)
            showBubbleNow()
            return
        }

        val offset = if (dockOnLeft) -dp(26f).toFloat() else dp(26f).toFloat()
        // Continue from wherever the opening animation left the panel: a tap
        // outside while the dock is still sliding in must not snap it to full
        // opacity before fading it out.
        val startAlpha = panel.alpha
        val startScrimAlpha = scrimView?.alpha ?: 0f
        val startTranslation = panel.translationX
        var revealed = false
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = DOCK_FADE_MS
            interpolator = AccelerateInterpolator()
            addUpdateListener { animator ->
                val progress = animator.animatedValue as Float
                val alpha = startAlpha * (1f - progress)
                panel.alpha = alpha
                panel.translationX =
                    startTranslation + (offset - startTranslation) * progress
                scrimView?.alpha = startScrimAlpha * (1f - progress)
                // Bring the ball back only near the end of the fade. Starting
                // any earlier made the ball show through the dock card as a
                // ghost; starting any later left the screen empty for a moment
                // and read as a blink.
                if (!revealed && progress >= 0.7f) {
                    revealed = true
                    revealBubble()
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    panel.alpha = 0f
                    panel.translationX = offset
                    scrimView?.alpha = 0f
                    if (!revealed) {
                        revealed = true
                        revealBubble()
                    }
                    // Let the fully transparent frame reach the compositor
                    // before the windows go away; removing them from inside
                    // the animation flashed the dock for a frame on some
                    // devices.
                    uiHandler.postDelayed({
                        removeWindow(panel)
                        removeWindow(scrimView)
                    }, FRAME_MS)
                }
            })
            start()
        }
    }

    /** The bubble stays hidden until the dock has almost faded away. */
    private fun revealBubble() {
        val view = bubble ?: return
        view.animate().cancel()
        if (imeVisible) {
            view.alpha = 0f
            return
        }
        view.animate()
            .alpha(1f)
            .setDuration(150)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    private fun showBubbleNow() {
        val view = bubble ?: return
        view.animate().cancel()
        view.alpha = if (imeVisible) 0f else 1f
    }

    /**
     * Hides the ball while a keyboard is on screen and makes its window
     * untouchable, so a tap where it used to be goes to the keyboard instead.
     */
    private fun applyImeVisibility(visible: Boolean) {
        if (visible == imeVisible) return
        imeVisible = visible

        val view = bubble ?: return
        val params = bubbleParams ?: return
        params.flags = if (visible) {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }

        view.animate().cancel()
        if (visible) {
            view.alpha = 0f
        } else if (!dockOpen) {
            view.alpha = 1f
        }

        try {
            wm.updateViewLayout(view, params)
        } catch (_: Exception) {
            // The window may have been removed by the system.
        }
    }

    /**
     * Overlay windows do not receive IME inset changes on every Android build,
     * so keep a very cheap, low-frequency check of the display insets. It runs
     * slower while the screen is off.
     */
    private fun startImeWatch() {
        if (Build.VERSION.SDK_INT < 30 || imeWatch != null) return
        val task = object : Runnable {
            override fun run() {
                if (bubble == null) {
                    imeWatch = null
                    return
                }
                val visible = try {
                    wm.currentWindowMetrics.windowInsets.isVisible(WindowInsets.Type.ime())
                } catch (_: Exception) {
                    false
                }
                applyImeVisibility(visible)
                val power = getSystemService(POWER_SERVICE) as PowerManager
                val delay = if (power.isInteractive) IME_POLL_MS else IME_POLL_IDLE_MS
                uiHandler.postDelayed(this, delay)
            }
        }
        imeWatch = task
        uiHandler.postDelayed(task, IME_POLL_MS)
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
            prefs.recordLaunch(entry.pkg)
            startActivity(intent)
        } catch (_: Exception) {
            toast(getString(R.string.toast_cant_open))
        }
    }

    private fun goHome() {
        closeDock(false)
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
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
            Prefs.KEY_APPS, Prefs.KEY_FOLDERS, Prefs.KEY_HOME_BUTTON,
            Prefs.KEY_SORT_USAGE -> if (dockOpen) closeDock(false)
            Prefs.KEY_BUBBLE_SIZE, Prefs.KEY_BUBBLE_OPACITY -> recreateBubble()
            Prefs.KEY_SIDE, Prefs.KEY_DOCK_OPACITY, Prefs.KEY_DOCK_RADIUS,
            Prefs.KEY_DOCK_LENGTH, Prefs.KEY_DOCK_POSITION ->
                if (dockOpen) closeDock(false)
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

        /** While the screen is on, how often the display insets are checked. */
        private const val IME_POLL_MS = 300L

        /** While the screen is off no keyboard can appear; check rarely. */
        private const val IME_POLL_IDLE_MS = 2000L

        /** How long the dock takes to fade away when it is dismissed. */
        private const val DOCK_FADE_MS = 170L

        /** One display frame plus a little slack; ~60 Hz. */
        private const val FRAME_MS = 20L

        /** Only meaningful inside the current process; used by MainActivity. */
        @Volatile
        var running: Boolean = false
            private set
    }
}
