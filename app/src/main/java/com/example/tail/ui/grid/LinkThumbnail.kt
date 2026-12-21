package com.example.tail.ui.grid

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Process-wide cache for link thumbnails (YouTube video stills). The project
 * has no image-loading library, so this is the usual LruCache + background
 * download pair; images are small (320×180) so the heap cap can be modest.
 */
internal object LinkThumbnailCache {

    private const val TAG = "LinkThumbnail"
    private const val TIMEOUT_MS = 8_000

    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 1024 / 32).toInt()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun get(url: String): Bitmap? = cache.get(url)

    /** Downloads and decodes [url]. Blocking — call from [Dispatchers.IO]. */
    fun load(url: String): Bitmap? {
        return try {
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = TIMEOUT_MS
                conn.readTimeout = TIMEOUT_MS
                if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                    Log.w(TAG, "Thumbnail HTTP ${conn.responseCode} for $url")
                    return null
                }
                conn.inputStream.use { BitmapFactory.decodeStream(it) }?.also { cache.put(url, it) }
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Thumbnail load failed: ${e.message}")
            null
        }
    }
}

/**
 * A 16:9 video thumbnail with a play badge. [modifier] sets the size
 * (e.g. `Modifier.size(112.dp, 63.dp)`); a dark placeholder with a play glyph
 * is shown until the image arrives or when it cannot be loaded.
 */
@Composable
internal fun LinkThumbnail(thumbnailUrl: String?, modifier: Modifier = Modifier) {
    var bitmap by remember(thumbnailUrl) {
        mutableStateOf(thumbnailUrl?.let { LinkThumbnailCache.get(it) })
    }
    LaunchedEffect(thumbnailUrl) {
        val url = thumbnailUrl ?: return@LaunchedEffect
        if (LinkThumbnailCache.get(url) == null) {
            val loaded = withContext(Dispatchers.IO) { LinkThumbnailCache.load(url) }
            if (loaded != null) bitmap = loaded
        }
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF2A2A2A)),
        contentAlignment = Alignment.Center
    ) {
        val loaded = bitmap
        if (loaded != null) {
            Image(
                bitmap = loaded.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .background(Color(0xB3000000), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text("▶", color = Color.White, fontSize = 9.sp)
            }
        } else {
            Text("▶", color = Color(0xFF555555), fontSize = 12.sp)
        }
    }
}
