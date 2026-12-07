package com.avdeyking.floatingdock

import android.content.Context
import android.content.Intent
import java.text.Collator

data class AppEntry(val pkg: String, val label: String)

/**
 * Uses the launcher intent query (see <queries> in the manifest) instead of
 * QUERY_ALL_PACKAGES, so the app stays privacy friendly.
 */
object AppRepository {

    fun loadLaunchable(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = try {
            pm.queryIntentActivities(intent, 0)
        } catch (_: Exception) {
            emptyList()
        }

        val seen = HashSet<String>()
        val result = ArrayList<AppEntry>(resolved.size)
        for (info in resolved) {
            val activity = info.activityInfo ?: continue
            val pkg = activity.packageName ?: continue
            if (pkg == context.packageName || !seen.add(pkg)) continue
            if (pm.getLaunchIntentForPackage(pkg) == null) continue

            val appInfo = try {
                pm.getApplicationInfo(pkg, 0)
            } catch (_: Exception) {
                continue
            }
            val label = try {
                appInfo.loadLabel(pm).toString().trim()
            } catch (_: Exception) {
                ""
            }
            result.add(AppEntry(pkg, label.ifEmpty { pkg }))
        }

        val collator = Collator.getInstance()
        result.sortWith(Comparator { a, b -> collator.compare(a.label, b.label) })
        return result
    }

    /** Resolves stored package names, preserving the user's order. */
    fun resolve(context: Context, packages: List<String>): List<AppEntry> {
        val pm = context.packageManager
        val result = ArrayList<AppEntry>(packages.size)
        for (pkg in packages) {
            val appInfo = try {
                pm.getApplicationInfo(pkg, 0)
            } catch (_: Exception) {
                continue
            }
            if (pm.getLaunchIntentForPackage(pkg) == null) continue
            val label = try {
                appInfo.loadLabel(pm).toString().trim()
            } catch (_: Exception) {
                ""
            }
            result.add(AppEntry(pkg, label.ifEmpty { pkg }))
        }
        return result
    }
}
