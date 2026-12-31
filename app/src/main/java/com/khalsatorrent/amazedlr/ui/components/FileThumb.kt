package com.khalsatorrent.amazedlr.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.khalsatorrent.amazedlr.core.DownloadItem
import com.khalsatorrent.amazedlr.core.DownloadStatus
import com.khalsatorrent.amazedlr.core.FileKind
import com.khalsatorrent.amazedlr.ui.theme.LocalAmazePalette
import com.khalsatorrent.amazedlr.ui.theme.Radius
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** A small picture of a finished file where Android can make one, otherwise the sign for its kind. */
@Composable
fun FileThumb(item: DownloadItem, kind: FileKind, size: Dp = 44.dp) {
    val context = LocalContext.current.applicationContext
    val place = item.localPath ?: item.storageUri
    val wanted = item.status == DownloadStatus.COMPLETED && place != null && kind in Thumbs.kinds
    val picture by produceState(if (wanted) Thumbs.ready(place) else null, place, wanted) {
        value = if (wanted) Thumbs.of(context, item, kind) else null
    }
    val shown = picture ?: return FileKindBadge(kind, size = size)
    val shape = RoundedCornerShape(Radius.md)
    Box(Modifier.size(size).clip(shape).border(1.dp, LocalAmazePalette.current.border, shape), contentAlignment = Alignment.Center) {
        Image(remember(shown) { shown.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        if (kind == FileKind.VIDEO) Box(Modifier.size(size * 0.44f).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(size * 0.34f))
        }
    }
}

private object Thumbs {
    val kinds = setOf(FileKind.IMAGE, FileKind.VIDEO, FileKind.AUDIO)
    private val made = LruCache<String, Bitmap>(80)
    private val few = Semaphore(2)

    fun ready(place: String?): Bitmap? = place?.let(made::get)

    suspend fun of(context: Context, item: DownloadItem, kind: FileKind): Bitmap? {
        val place = item.localPath ?: item.storageUri ?: return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return ready(place) ?: few.withPermit {
            // Fails for files that are gone or that Android cannot read, which then keep their sign.
            withContext(Dispatchers.IO) { runCatching { make(context, item, kind) }.getOrNull() }?.also { made.put(place, it) }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun make(context: Context, item: DownloadItem, kind: FileKind): Bitmap {
        val size = Size(192, 192)
        val file = item.localPath?.let(::File) ?: return context.contentResolver.loadThumbnail(Uri.parse(item.storageUri), size, null)
        return when (kind) {
            FileKind.VIDEO -> ThumbnailUtils.createVideoThumbnail(file, size, null)
            FileKind.AUDIO -> ThumbnailUtils.createAudioThumbnail(file, size, null)
            else -> ThumbnailUtils.createImageThumbnail(file, size, null)
        }
    }
}
