package io.github.ghazalyabiodun.ultimatefreeze.ui

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap

/**
 * Tiny bounded cache for icons of currently visible list rows. Icons are only requested by
 * composed rows inside the LazyColumn (never preloaded for all installed packages), and the
 * cache is cleared when the UI leaves the foreground, on trim-memory and when the ViewModel is
 * cleared.
 */
object AppIconCache {
    private const val MAX_ENTRIES = 40

    private val cache = object : LruCache<String, ImageBitmap>(MAX_ENTRIES) {}

    @Synchronized
    fun getOrLoad(context: Context, packageName: String): ImageBitmap? {
        cache.get(packageName)?.let { return it }
        val bitmap = runCatching {
            context.applicationContext.packageManager
                .getApplicationIcon(packageName)
                .toBitmap(96, 96, Bitmap.Config.ARGB_8888)
                .asImageBitmap()
        }.getOrNull() ?: return null
        cache.put(packageName, bitmap)
        return bitmap
    }

    @Synchronized
    fun clear() {
        cache.evictAll()
    }
}
