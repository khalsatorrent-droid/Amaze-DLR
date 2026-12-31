package com.khalsatorrent.amazedlr.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.PixelCopy
import android.view.View
import android.view.Window
import com.khalsatorrent.amazedlr.core.DownloadRequest
import com.khalsatorrent.amazedlr.network.NetworkMonitor
import com.khalsatorrent.amazedlr.sites.SiteWeb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Pictures of open pages, and small versions of the pictures on a page. Both are only kept in memory. */
class PagePictures(context: Context) {
    private val network = NetworkMonitor(context)
    private val few = Semaphore(4)
    private val small = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** Copies the top of [page] as it is on the screen now. Says nothing when that is not possible. */
    fun ofPage(window: Window, page: View, done: (Bitmap) -> Unit) {
        if (!page.isAttachedToWindow || page.width < 100 || page.height < 100) return
        val at = IntArray(2).also(page::getLocationInWindow)
        val height = minOf(page.height, page.width)
        val picture = Bitmap.createBitmap(WIDTH, WIDTH * height / page.width, Bitmap.Config.ARGB_8888)
        runCatching {
            PixelCopy.request(window, Rect(at[0], at[1], at[0] + page.width, at[1] + height), picture, { result ->
                if (result == PixelCopy.SUCCESS) done(picture)
            }, Handler(Looper.getMainLooper()))
        }
    }

    /** A picture of the page behind [request], about [size] pixels wide. Null over mobile data, where it would be paid for twice. */
    suspend fun ofFile(request: DownloadRequest, size: Int): Bitmap? = small.get(request.url) ?: few.withPermit {
        withContext(Dispatchers.IO) {
            if (!network.isUnmetered()) return@withContext null
            runCatching {
                val data = SiteWeb.bytes(request.url, 6_000_000L, request.headers)
                val about = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(data, 0, data.size, about)
                var step = 1
                while (minOf(about.outWidth, about.outHeight) / (step * 2) >= size) step *= 2
                BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = step })
            }.getOrNull()?.also { small.put(request.url, it) }
        }
    }

    private companion object {
        const val WIDTH = 300
    }
}
