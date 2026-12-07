package com.avdeyking.floatingdock

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.util.concurrent.Executors

/**
 * Renders app icons into small bitmaps once and keeps a tiny LRU cache.
 * Keeping bitmaps instead of Drawables and capping them at 3 MB keeps the
 * process light even with a large app list.
 */
object IconLoader {

    private const val ICON_PX = 144

    private val cache = object : LruCache<String, Bitmap>(3 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "icon-loader").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }

    private val main = Handler(Looper.getMainLooper())

    fun cached(packageName: String): Bitmap? = cache.get(packageName)

    fun load(context: Context, packageName: String, onReady: (Bitmap?) -> Unit) {
        cached(packageName)?.let {
            onReady(it)
            return
        }
        val appContext = context.applicationContext
        executor.execute {
            val bitmap = render(appContext, packageName)
            if (bitmap != null) cache.put(packageName, bitmap)
            main.post { onReady(bitmap) }
        }
    }

    private fun render(context: Context, packageName: String): Bitmap? {
        return try {
            val drawable = context.packageManager.getApplicationIcon(packageName)
            Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888).also { bitmap ->
                val canvas = Canvas(bitmap)
                drawable.setBounds(0, 0, ICON_PX, ICON_PX)
                drawable.draw(canvas)
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** Shrinks the cache; used when a screen that loaded many icons goes away. */
    fun trim() {
        cache.trimToSize(2 * 1024 * 1024)
    }
}
