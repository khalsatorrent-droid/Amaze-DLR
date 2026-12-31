package com.khalsatorrent.amazedlr.browser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.graphics.scale
import java.io.File
import java.util.concurrent.Executors

/** The small pictures of websites, one for each site. What is seen in private tabs never gets here. */
class IconStore(private val folder: File) {
    private val ready = LruCache<String, Bitmap>(150)
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "amaze-icons").apply { isDaemon = true } }

    /** Changes when there is a new one, so that lists look again. */
    var changes by mutableIntStateOf(0)
        private set

    /** Without looking at the disk. */
    fun ready(url: String): Bitmap? = ready.get(siteOf(url))

    /** Not for the main thread. */
    fun read(url: String): Bitmap? {
        val site = siteOf(url).ifEmpty { return null }
        return ready.get(site) ?: BitmapFactory.decodeFile(fileOf(site).path)?.also { ready.put(site, it) }
    }

    /** Main thread. */
    fun put(url: String, icon: Bitmap) {
        val site = siteOf(url).ifEmpty { return }
        // Sites offer several sizes one after the other.
        if ((ready.get(site)?.width ?: 0) > icon.width) return
        val small = if (icon.width > MAX_SIZE) icon.scale(MAX_SIZE, MAX_SIZE) else icon
        ready.put(site, small)
        changes++
        writer.execute {
            runCatching {
                folder.mkdirs()
                fileOf(site).outputStream().use { small.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }

    /** Forgets every site that is not in [urls]: the names of the files tell where somebody has been. */
    fun keepOnly(urls: List<String>) {
        val sites = urls.map(::siteOf).toSet()
        ready.snapshot().keys.filterNot { it in sites }.forEach(ready::remove)
        changes++
        writer.execute { folder.listFiles()?.filterNot { it.name.removeSuffix(".png") in sites }?.forEach(File::delete) }
    }

    private fun fileOf(site: String) = File(folder, "$site.png")

    private fun siteOf(url: String) = WebAddress.hostOf(url).removePrefix("www.").replace(Regex("[^a-z0-9.-]"), "_").take(120)

    private companion object {
        const val MAX_SIZE = 128
    }
}
