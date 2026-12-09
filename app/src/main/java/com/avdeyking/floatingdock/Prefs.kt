package com.avdeyking.floatingdock

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** A named group of apps shown as one folder in the dock. */
data class FolderDef(val id: String, val name: String, val apps: List<String>)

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

    /** How far the corner sweep reaches, 40..100 (%). */
    var dockRadius: Int
        get() = sp.getInt(KEY_DOCK_RADIUS, 100).coerceIn(MIN_DOCK_RADIUS, MAX_DOCK_RADIUS)
        set(value) = sp.edit()
            .putInt(KEY_DOCK_RADIUS, value.coerceIn(MIN_DOCK_RADIUS, MAX_DOCK_RADIUS))
            .apply()

    /** Visible part of the corner arc, 30..100 (%). */
    var dockLength: Int
        get() = sp.getInt(KEY_DOCK_LENGTH, 100).coerceIn(MIN_DOCK_LENGTH, MAX_DOCK_LENGTH)
        set(value) = sp.edit()
            .putInt(KEY_DOCK_LENGTH, value.coerceIn(MIN_DOCK_LENGTH, MAX_DOCK_LENGTH))
            .apply()

    /** Position of the visible arc segment along the corner sweep, 0..100. */
    var dockPosition: Int
        get() = sp.getInt(KEY_DOCK_POSITION, 50).coerceIn(MIN_DOCK_POSITION, MAX_DOCK_POSITION)
        set(value) = sp.edit()
            .putInt(KEY_DOCK_POSITION, value.coerceIn(MIN_DOCK_POSITION, MAX_DOCK_POSITION))
            .apply()

    var snapToEdge: Boolean
        get() = sp.getBoolean(KEY_SNAP, true)
        set(value) = sp.edit().putBoolean(KEY_SNAP, value).apply()

    var startOnBoot: Boolean
        get() = sp.getBoolean(KEY_BOOT, true)
        set(value) = sp.edit().putBoolean(KEY_BOOT, value).apply()

    /** Show a "home" tile at the end of the dock. */
    var homeButton: Boolean
        get() = sp.getBoolean(KEY_HOME_BUTTON, false)
        set(value) = sp.edit().putBoolean(KEY_HOME_BUTTON, value).apply()

    /** Put the most launched apps first. */
    var sortByUsage: Boolean
        get() = sp.getBoolean(KEY_SORT_USAGE, false)
        set(value) = sp.edit().putBoolean(KEY_SORT_USAGE, value).apply()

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

    val folders: List<FolderDef>
        get() {
            val raw = sp.getString(KEY_FOLDERS, null) ?: return emptyList()
            return try {
                val arr = JSONArray(raw)
                val out = ArrayList<FolderDef>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id", "")
                    val name = obj.optString("name", "").trim()
                    val appsArr = obj.optJSONArray("apps") ?: JSONArray()
                    val apps = ArrayList<String>(appsArr.length())
                    for (j in 0 until appsArr.length()) {
                        val pkg = appsArr.optString(j, "")
                        if (pkg.isNotEmpty() && pkg !in apps) apps.add(pkg)
                    }
                    if (id.isEmpty() || apps.isEmpty()) continue
                    out.add(FolderDef(id, name.ifEmpty { "Folder" }, apps))
                }
                out
            } catch (_: Exception) {
                emptyList()
            }
        }

    fun setFolders(folders: List<FolderDef>) {
        val arr = JSONArray()
        folders.forEach { folder ->
            val obj = JSONObject()
            obj.put("id", folder.id)
            obj.put("name", folder.name)
            obj.put("apps", JSONArray(folder.apps))
            arr.put(obj)
        }
        sp.edit().putString(KEY_FOLDERS, arr.toString()).apply()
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

    /** How many times [packageName] was launched from the dock. */
    fun usageScore(packageName: String): Int = usage().optInt(packageName, 0)

    /** Bumps the launch counter for [packageName]. */
    fun recordLaunch(packageName: String) {
        val counts = usage()
        counts.put(packageName, counts.optInt(packageName, 0) + 1)
        // Forget apps that have been removed, so the stored map stays tiny.
        val selected = apps.toHashSet()
        val keys = counts.keys()
        val stale = ArrayList<String>()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key !in selected) stale.add(key)
        }
        stale.forEach { counts.remove(it) }
        sp.edit().putString(KEY_USAGE, counts.toString()).apply()
    }

    private fun usage(): JSONObject {
        val raw = sp.getString(KEY_USAGE, null) ?: return JSONObject()
        return try {
            JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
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
        const val KEY_FOLDERS = "folders"
        const val KEY_ENABLED = "enabled"
        const val KEY_SIDE = "dock_side"
        const val KEY_BUBBLE_SIZE = "bubble_size"
        const val KEY_BUBBLE_OPACITY = "bubble_opacity"
        const val KEY_DOCK_OPACITY = "dock_opacity"
        const val KEY_DOCK_RADIUS = "dock_radius"
        const val KEY_DOCK_LENGTH = "dock_length"
        const val KEY_DOCK_POSITION = "dock_position"
        const val KEY_SNAP = "snap_to_edge"
        const val KEY_BOOT = "start_on_boot"
        const val KEY_HOME_BUTTON = "home_button"
        const val KEY_SORT_USAGE = "sort_by_usage"
        const val KEY_USAGE = "usage"
        const val KEY_BUBBLE_X = "bubble_x"
        const val KEY_BUBBLE_Y = "bubble_y"

        const val SIDE_AUTO = "auto"
        const val SIDE_LEFT = "left"
        const val SIDE_RIGHT = "right"

        const val MIN_BUBBLE = 20
        const val MAX_BUBBLE = 72
        const val MIN_OPACITY = 10

        const val MIN_DOCK_RADIUS = 40
        const val MAX_DOCK_RADIUS = 100
        const val MIN_DOCK_LENGTH = 30
        const val MAX_DOCK_LENGTH = 100
        const val MIN_DOCK_POSITION = 0
        const val MAX_DOCK_POSITION = 100
    }
}
