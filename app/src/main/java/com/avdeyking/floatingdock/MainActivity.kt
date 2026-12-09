package com.avdeyking.floatingdock

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var prefs: Prefs

    private lateinit var switchEnabled: Switch
    private lateinit var statusSummary: TextView
    private lateinit var actionOverlay: TextView
    private lateinit var actionBattery: TextView
    private lateinit var actionNotif: TextView
    private lateinit var rowOverlay: View
    private lateinit var rowBattery: View
    private lateinit var rowNotif: View
    private lateinit var appsCount: TextView
    private lateinit var previewRow: LinearLayout
    private lateinit var previewEmpty: TextView
    private lateinit var sideAuto: TextView
    private lateinit var sideLeft: TextView
    private lateinit var sideRight: TextView
    private lateinit var seekBubbleSize: SeekBar
    private lateinit var seekBubbleOpacity: SeekBar
    private lateinit var seekDockOpacity: SeekBar
    private lateinit var seekDockRadius: SeekBar
    private lateinit var seekDockLength: SeekBar
    private lateinit var seekDockPosition: SeekBar
    private lateinit var valueBubbleSize: TextView
    private lateinit var valueBubbleOpacity: TextView
    private lateinit var valueDockOpacity: TextView
    private lateinit var valueDockRadius: TextView
    private lateinit var valueDockLength: TextView
    private lateinit var valueDockPosition: TextView
    private lateinit var switchSnap: Switch
    private lateinit var switchBoot: Switch
    private lateinit var switchHome: Switch
    private lateinit var switchUsage: Switch

    private var updating = false
    private var pendingEnable = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        bindViews()
        setupListeners()
        updateUi()
    }

    override fun onResume() {
        super.onResume()

        if (pendingEnable && Settings.canDrawOverlays(this)) {
            pendingEnable = false
            enableDock()
        } else if (prefs.enabled && Settings.canDrawOverlays(this) && !DockService.running) {
            // Covers "force stop" and process restarts while the dock is enabled.
            startDockService()
        }
        updateUi()
    }

    private fun bindViews() {
        switchEnabled = findViewById(R.id.switchEnabled)
        statusSummary = findViewById(R.id.statusSummary)
        actionOverlay = findViewById(R.id.actionOverlay)
        actionBattery = findViewById(R.id.actionBattery)
        actionNotif = findViewById(R.id.actionNotif)
        rowOverlay = findViewById(R.id.rowOverlay)
        rowBattery = findViewById(R.id.rowBattery)
        rowNotif = findViewById(R.id.rowNotif)
        appsCount = findViewById(R.id.appsCount)
        previewRow = findViewById(R.id.previewRow)
        previewEmpty = findViewById(R.id.previewEmpty)
        sideAuto = findViewById(R.id.sideAuto)
        sideLeft = findViewById(R.id.sideLeft)
        sideRight = findViewById(R.id.sideRight)
        seekBubbleSize = findViewById(R.id.seekBubbleSize)
        seekBubbleOpacity = findViewById(R.id.seekBubbleOpacity)
        seekDockOpacity = findViewById(R.id.seekDockOpacity)
        seekDockRadius = findViewById(R.id.seekDockRadius)
        seekDockLength = findViewById(R.id.seekDockLength)
        seekDockPosition = findViewById(R.id.seekDockPosition)
        valueBubbleSize = findViewById(R.id.valueBubbleSize)
        valueBubbleOpacity = findViewById(R.id.valueBubbleOpacity)
        valueDockOpacity = findViewById(R.id.valueDockOpacity)
        valueDockRadius = findViewById(R.id.valueDockRadius)
        valueDockLength = findViewById(R.id.valueDockLength)
        valueDockPosition = findViewById(R.id.valueDockPosition)
        switchSnap = findViewById(R.id.switchSnap)
        switchBoot = findViewById(R.id.switchBoot)
        switchHome = findViewById(R.id.switchHome)
        switchUsage = findViewById(R.id.switchUsage)
    }

    private fun setupListeners() {
        switchEnabled.setOnCheckedChangeListener { _, checked ->
            if (updating) return@setOnCheckedChangeListener
            if (checked) enableDock() else disableDock()
        }

        rowOverlay.setOnClickListener { openOverlaySettings() }
        rowBattery.setOnClickListener { requestBatteryExemption() }
        rowNotif.setOnClickListener { requestNotificationAccess() }
        actionOverlay.setOnClickListener { openOverlaySettings() }
        actionBattery.setOnClickListener { requestBatteryExemption() }
        actionNotif.setOnClickListener { requestNotificationAccess() }

        findViewById<TextView>(R.id.btnEdit).setOnClickListener { openPicker() }
        findViewById<TextView>(R.id.btnFolders).setOnClickListener {
            openPicker(AppPickerActivity.MODE_FOLDERS)
        }
        previewEmpty.setOnClickListener { openPicker() }
        previewRow.setOnClickListener { openPicker() }

        findViewById<TextView>(R.id.btnAppInfo).setOnClickListener {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName")
            )
            try {
                startActivity(intent)
            } catch (_: Exception) {
                toast(getString(R.string.toast_cant_open))
            }
        }

        sideAuto.setOnClickListener { selectSide(Prefs.SIDE_AUTO) }
        sideLeft.setOnClickListener { selectSide(Prefs.SIDE_LEFT) }
        sideRight.setOnClickListener { selectSide(Prefs.SIDE_RIGHT) }

        seekBubbleSize.setOnSeekBarChangeListener(
            simpleSeekListener { progress ->
                val value = Prefs.MIN_BUBBLE + progress
                valueBubbleSize.text = getString(R.string.dp_value, value)
                prefs.bubbleSizeDp = value
            }
        )
        seekBubbleOpacity.setOnSeekBarChangeListener(
            simpleSeekListener { progress ->
                val value = Prefs.MIN_OPACITY + progress
                valueBubbleOpacity.text = getString(R.string.pct_value, value)
                prefs.bubbleOpacity = value
            }
        )
        seekDockOpacity.setOnSeekBarChangeListener(
            simpleSeekListener { progress ->
                val value = Prefs.MIN_OPACITY + progress
                valueDockOpacity.text = getString(R.string.pct_value, value)
                prefs.dockOpacity = value
            }
        )
        seekDockRadius.setOnSeekBarChangeListener(
            simpleSeekListener { progress ->
                val value = Prefs.MIN_DOCK_RADIUS + progress
                valueDockRadius.text = getString(R.string.pct_value, value)
                prefs.dockRadius = value
            }
        )
        seekDockLength.setOnSeekBarChangeListener(
            simpleSeekListener { progress ->
                val value = Prefs.MIN_DOCK_LENGTH + progress
                valueDockLength.text = getString(R.string.pct_value, value)
                prefs.dockLength = value
            }
        )
        seekDockPosition.setOnSeekBarChangeListener(
            simpleSeekListener { progress ->
                val value = Prefs.MIN_DOCK_POSITION + progress
                valueDockPosition.text = getString(R.string.pct_value, value)
                prefs.dockPosition = value
            }
        )

        switchSnap.setOnCheckedChangeListener { _, checked ->
            if (!updating) prefs.snapToEdge = checked
        }
        switchBoot.setOnCheckedChangeListener { _, checked ->
            if (!updating) prefs.startOnBoot = checked
        }
        switchHome.setOnCheckedChangeListener { _, checked ->
            if (!updating) prefs.homeButton = checked
        }
        switchUsage.setOnCheckedChangeListener { _, checked ->
            if (!updating) prefs.sortByUsage = checked
        }
    }

    private fun simpleSeekListener(onStop: (Int) -> Unit): SeekBar.OnSeekBarChangeListener {
        return object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                when (seekBar.id) {
                    R.id.seekBubbleSize ->
                        valueBubbleSize.text =
                            getString(R.string.dp_value, Prefs.MIN_BUBBLE + progress)
                    R.id.seekBubbleOpacity ->
                        valueBubbleOpacity.text =
                            getString(R.string.pct_value, Prefs.MIN_OPACITY + progress)
                    R.id.seekDockOpacity ->
                        valueDockOpacity.text =
                            getString(R.string.pct_value, Prefs.MIN_OPACITY + progress)
                    R.id.seekDockRadius ->
                        valueDockRadius.text =
                            getString(R.string.pct_value, Prefs.MIN_DOCK_RADIUS + progress)
                    R.id.seekDockLength ->
                        valueDockLength.text = getString(
                            R.string.pct_value, Prefs.MIN_DOCK_LENGTH + progress
                        )
                    R.id.seekDockPosition ->
                        valueDockPosition.text = getString(
                            R.string.pct_value, Prefs.MIN_DOCK_POSITION + progress
                        )
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar) {
                onStop(seekBar.progress)
            }
        }
    }

    private fun updateUi() {
        updating = true
        try {
            val overlayGranted = Settings.canDrawOverlays(this)
            if (prefs.enabled && !overlayGranted) {
                prefs.enabled = false
                stopService(Intent(this, DockService::class.java))
            }

            val running = prefs.enabled && overlayGranted
            switchEnabled.isChecked = running
            statusSummary.text = getString(
                if (running) R.string.status_on else R.string.status_off
            )

            actionOverlay.text =
                getString(if (overlayGranted) R.string.allowed else R.string.allow)
            actionOverlay.setTextColor(
                getColor(if (overlayGranted) R.color.success else R.color.accent)
            )
            actionOverlay.setBackgroundResource(
                if (overlayGranted) R.drawable.bg_chip else R.drawable.bg_chip_accent
            )

            val batteryFree = isBatteryUnrestricted()
            actionBattery.text =
                getString(if (batteryFree) R.string.unrestricted else R.string.allow)
            actionBattery.setTextColor(
                getColor(if (batteryFree) R.color.success else R.color.accent)
            )
            actionBattery.setBackgroundResource(
                if (batteryFree) R.drawable.bg_chip else R.drawable.bg_chip_accent
            )

            val notificationsOn = notificationsEnabled()
            rowNotif.visibility = if (notificationsOn) View.GONE else View.VISIBLE
            actionNotif.text = getString(R.string.allow)

            updateSideUi()

            seekBubbleSize.progress = prefs.bubbleSizeDp - Prefs.MIN_BUBBLE
            seekBubbleOpacity.progress = prefs.bubbleOpacity - Prefs.MIN_OPACITY
            seekDockOpacity.progress = prefs.dockOpacity - Prefs.MIN_OPACITY
            seekDockRadius.progress = prefs.dockRadius - Prefs.MIN_DOCK_RADIUS
            seekDockLength.progress = prefs.dockLength - Prefs.MIN_DOCK_LENGTH
            seekDockPosition.progress = prefs.dockPosition - Prefs.MIN_DOCK_POSITION
            valueBubbleSize.text = getString(R.string.dp_value, prefs.bubbleSizeDp)
            valueBubbleOpacity.text = getString(R.string.pct_value, prefs.bubbleOpacity)
            valueDockOpacity.text = getString(R.string.pct_value, prefs.dockOpacity)
            valueDockRadius.text = getString(R.string.pct_value, prefs.dockRadius)
            valueDockLength.text = getString(R.string.pct_value, prefs.dockLength)
            valueDockPosition.text = getString(R.string.pct_value, prefs.dockPosition)

            switchSnap.isChecked = prefs.snapToEdge
            switchBoot.isChecked = prefs.startOnBoot
            switchHome.isChecked = prefs.homeButton
            switchUsage.isChecked = prefs.sortByUsage

            updateAppsUi()
        } finally {
            updating = false
        }
    }

    private fun updateAppsUi() {
        val apps = prefs.apps
        appsCount.text = resources.getQuantityString(R.plurals.apps_count, apps.size, apps.size)

        previewRow.removeAllViews()
        if (apps.isEmpty()) {
            previewEmpty.visibility = View.VISIBLE
            previewRow.visibility = View.GONE
            return
        }

        val entries = AppRepository.resolve(this, apps.take(6))
        if (entries.isEmpty()) {
            previewEmpty.visibility = View.VISIBLE
            previewRow.visibility = View.GONE
            return
        }

        previewEmpty.visibility = View.GONE
        previewRow.visibility = View.VISIBLE

        val size = dp(40f)
        entries.forEach { entry ->
            val icon = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    marginEnd = dp(10f)
                }
                setBackgroundResource(R.drawable.bg_dock_icon)
                roundIcon(12f)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = entry.label
                tag = entry.pkg
            }
            previewRow.addView(icon)
            IconLoader.load(this, entry.pkg) { bitmap ->
                if (bitmap != null && icon.tag == entry.pkg) icon.setImageBitmap(bitmap)
            }
        }

        if (apps.size > 6) {
            val more = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40f), dp(40f))
                gravity = android.view.Gravity.CENTER
                text = getString(R.string.more_apps, apps.size - 6)
                setTextColor(getColor(R.color.accent))
                textSize = 12f
                setBackgroundResource(R.drawable.bg_chip)
            }
            previewRow.addView(more)
        }
    }

    private fun updateSideUi() {
        val side = prefs.dockSide
        styleSide(sideAuto, side == Prefs.SIDE_AUTO)
        styleSide(sideLeft, side == Prefs.SIDE_LEFT)
        styleSide(sideRight, side == Prefs.SIDE_RIGHT)
    }

    private fun styleSide(view: TextView, selected: Boolean) {
        view.setBackgroundResource(if (selected) R.drawable.bg_segment_selected else 0)
        view.setTextColor(getColor(if (selected) R.color.accent else R.color.text_secondary))
    }

    private fun selectSide(side: String) {
        prefs.dockSide = side
        updateSideUi()
    }

    private fun enableDock() {
        if (!Settings.canDrawOverlays(this)) {
            pendingEnable = true
            toast(getString(R.string.toast_need_overlay))
            openOverlaySettings()
            updateUi()
            return
        }

        requestNotificationPermission()
        prefs.enabled = true
        startDockService()
        updateUi()
    }

    private fun disableDock() {
        prefs.enabled = false
        stopService(Intent(this, DockService::class.java))
        updateUi()
    }

    private fun startDockService() {
        try {
            startForegroundService(Intent(this, DockService::class.java))
        } catch (_: Exception) {
            prefs.enabled = false
            toast(getString(R.string.toast_cant_open))
        }
    }

    private fun openPicker(mode: Int = AppPickerActivity.MODE_ALL) {
        startActivity(
            Intent(this, AppPickerActivity::class.java)
                .putExtra(AppPickerActivity.EXTRA_MODE, mode)
        )
    }

    private fun openOverlaySettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        try {
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            } catch (_: Exception) {
                toast(getString(R.string.toast_need_overlay))
            }
        }
    }

    private fun requestBatteryExemption() {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName")
        )
        try {
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                // Some ROMs hide this screen; nothing else to do.
            }
        }
    }

    private fun requestNotificationAccess() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                REQUEST_NOTIFICATIONS
            )
            return
        }
        try {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
        } catch (_: Exception) {
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (_: Exception) {
                // Ignore.
            }
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                REQUEST_NOTIFICATIONS
            )
        }
    }

    private fun notificationsEnabled(): Boolean {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        return manager.areNotificationsEnabled()
    }

    private fun isBatteryUnrestricted(): Boolean {
        val power = getSystemService(POWER_SERVICE) as PowerManager
        return power.isIgnoringBatteryOptimizations(packageName)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_NOTIFICATIONS) updateUi()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val REQUEST_NOTIFICATIONS = 100
    }
}
