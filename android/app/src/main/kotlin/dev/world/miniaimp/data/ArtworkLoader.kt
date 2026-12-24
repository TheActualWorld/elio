package dev.world.miniaimp.data

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/** Lightweight LRU-cached remote image loader for online track & stage artwork. */
object ArtworkLoader {
    private val cache = LruCache<String, ImageBitmap>(48)

    fun getCached(url: String): ImageBitmap? = if (url.isBlank()) null else cache.get(url)

    suspend fun load(url: String): ImageBitmap? {
        if (url.isBlank()) return null
        cache.get(url)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6_000
                    readTimeout = 6_000
                    setRequestProperty("User-Agent", "ElioMusicPlayer/1.0")
                }
                try {
                    if (conn.responseCode !in 200..299) return@runCatching null
                    val bytes = conn.inputStream.use { it.readBytes() }
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching null
                    val img = bmp.asImageBitmap()
                    cache.put(url, img)
                    img
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
        }
    }
}
