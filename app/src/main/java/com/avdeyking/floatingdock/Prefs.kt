package com.avdeyking.floatingdock

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray

/**
 * Tiny SharedPreferences wrapper. Everything the app remembers lives here.
 */
class Prefs(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = sp.getBoolean(KEY_ENABLED, false)
        set(value) = sp.edit().putBoolean(KEY_ENABLED, value).apply()

    /** "auto", "left" or "right". */
    var dockSide: String
        get() = sp.getString(KEY_SIDE, SIDE_AUTO) ?: SIDE_AUTO
        set(value) = sp.edit().putString(KEY_SIDE, value).apply()

    /** Bubble diameter in dp, 20..72. */
    var bubbleSizeDp: Int
        get() = sp.getInt(KEY_BUBBLE_SIZE, 52).coerceIn(MIN_BUBBLE, MAX_BUBBLE)
        set(value) = sp.edit().putInt(KEY_BUBBLE_SIZE, value.coerceIn(MIN_BUBBLE, MAX_BUBBLE)).apply()

    /** 10..100 (%). */
    var bubbleOpacity: Int
        get() = sp.getInt(KEY_BUBBLE_OPACITY, 94).coerceIn(MIN_OPACITY, 100)
        set(value) = sp.edit().putInt(KEY_BUBBLE_OPACITY, value.coerceIn(MIN_OPACITY, 100)).apply()

    /** 10..100 (%). */
    var dockOpacity: Int
        get() = sp.getInt(KEY_DOCK_OPACITY, 90).coerceIn(MIN_OPACITY, 100)
        set(value) = sp.edit().putInt(KEY_DOCK_OPACITY, value.coerceIn(MIN_OPACITY, 100)).apply()

    /** Arc bulge of the dock, 0 (straight) .. 100 (strong curve). */
    var dockCurve: Int
        get() = sp.getInt(KEY_DOCK_CURVE, 60).coerceIn(0, 100)
        set(value) = sp.edit().putInt(KEY_DOCK_CURVE, value.coerceIn(0, 100)).apply()

    /** Dock arc length as a percentage of the usable screen height, 30..70. */
    var dockLength: Int
        get() = sp.getInt(KEY_DOCK_LENGTH, 54).coerceIn(MIN_DOCK_LENGTH, MAX_DOCK_LENGTH)
        set(value) = sp.edit()
            .putInt(KEY_DOCK_LENGTH, value.coerceIn(MIN_DOCK_LENGTH, MAX_DOCK_LENGTH))
            .apply()

    /** Vertical centre of the dock as a percentage of the usable height, 20..85. */
    var dockVertical: Int
        get() = sp.getInt(KEY_DOCK_VERTICAL, 64).coerceIn(MIN_DOCK_VERTICAL, MAX_DOCK_VERTICAL)
        set(value) = sp.edit()
            .putInt(KEY_DOCK_VERTICAL, value.coerceIn(MIN_DOCK_VERTICAL, MAX_DOCK_VERTICAL))
            .apply()

    var snapToEdge: Boolean
        get() = sp.getBoolean(KEY_SNAP, true)
        set(value) = sp.edit().putBoolean(KEY_SNAP, value).apply()

    var startOnBoot: Boolean
        get() = sp.getBoolean(KEY_BOOT, true)
        set(value) = sp.edit().putBoolean(KEY_BOOT, value).apply()

    /** Bubble centre x as a fraction of screen width. */
    var bubbleX: Float
        get() = sp.getFloat(KEY_BUBBLE_X, 1f)
        set(value) = sp.edit().putFloat(KEY_BUBBLE_X, value.coerceIn(0f, 1f)).apply()

    /** Bubble centre y as a fraction of screen height. */
    var bubbleY: Float
        get() = sp.getFloat(KEY_BUBBLE_Y, 0.72f)
        set(value) = sp.edit().putFloat(KEY_BUBBLE_Y, value.coerceIn(0f, 1f)).apply()

    val apps: List<String>
        get() {
            val raw = sp.getString(KEY_APPS, null) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                val out = ArrayList<String>(arr.length())
                for (i in 0 until arr.length()) {
                    val pkg = arr.optString(i, "")
                    if (pkg.isNotEmpty() && pkg !in out) out.add(pkg)
                }
                out
            } catch (_: Exception) {
                emptyList()
            }
        }

    fun setApps(packages: List<String>) {
        sp.edit().putString(KEY_APPS, JSONArray(packages).toString()).apply()
    }

    fun isSelected(packageName: String): Boolean = packageName in apps

    fun addApp(packageName: String) {
        val current = apps
        if (packageName !in current) setApps(current + packageName)
    }

    fun removeApp(packageName: String) {
        val current = apps
        if (packageName in current) setApps(current - packageName)
    }

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        sp.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        sp.unregisterOnSharedPreferenceChangeListener(listener)
    }

    companion object {
        private const val NAME = "floating_dock"

        const val KEY_APPS = "apps"
        const val KEY_ENABLED = "enabled"
        const val KEY_SIDE = "dock_side"
        const val KEY_BUBBLE_SIZE = "bubble_size"
        const val KEY_BUBBLE_OPACITY = "bubble_opacity"
        const val KEY_DOCK_OPACITY = "dock_opacity"
        const val KEY_DOCK_CURVE = "dock_curve"
        const val KEY_DOCK_LENGTH = "dock_length"
        const val KEY_DOCK_VERTICAL = "dock_vertical"
        const val KEY_SNAP = "snap_to_edge"
        const val KEY_BOOT = "start_on_boot"
        const val KEY_BUBBLE_X = "bubble_x"
        const val KEY_BUBBLE_Y = "bubble_y"

        const val SIDE_AUTO = "auto"
        const val SIDE_LEFT = "left"
        const val SIDE_RIGHT = "right"

        const val MIN_BUBBLE = 20
        const val MAX_BUBBLE = 72
        const val MIN_OPACITY = 10

        const val MIN_DOCK_LENGTH = 30
        const val MAX_DOCK_LENGTH = 70
        const val MIN_DOCK_VERTICAL = 20
        const val MAX_DOCK_VERTICAL = 85
    }
}
