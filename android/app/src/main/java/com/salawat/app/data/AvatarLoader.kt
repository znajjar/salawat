package com.salawat.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

object AvatarLoader {
    private const val DISK_CACHE_BYTES = 32L * 1024L * 1024L // 32 MB
    private const val MEMORY_CACHE_KB = 16 * 1024 // 16 MB
    private const val THUMBNAIL_PACE_MS = 35L

    @Volatile
    private var httpClient: OkHttpClient? = null

    private val bitmapCache = object : LruCache<String, Bitmap>(MEMORY_CACHE_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
    }

    private val thumbnailSemaphore = Semaphore(4)

    private fun client(context: Context): OkHttpClient {
        return httpClient ?: synchronized(this) {
            httpClient ?: OkHttpClient.Builder()
                .cache(Cache(File(context.applicationContext.cacheDir, "avatar_http_cache"), DISK_CACHE_BYTES))
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .build()
                .also { httpClient = it }
        }
    }

    fun getCachedBitmap(url: String): Bitmap? = bitmapCache.get(url)

    suspend fun loadBitmap(context: Context, url: String): Bitmap? {
        if (url.isBlank()) return null
        bitmapCache.get(url)?.let { return it }
        return fetchBitmap(context, url)
    }

    /**
     * Concurrency-limited paced loader for option preview thumbnails so scrolling a grid
     * stays snappy while avoiding burst 429 rate-limits from DiceBear CDN.
     */
    suspend fun loadThumbnail(context: Context, url: String): Bitmap? {
        if (url.isBlank()) return null
        bitmapCache.get(url)?.let { return it }

        return thumbnailSemaphore.withPermit {
            bitmapCache.get(url)?.let { return@withPermit it }
            val result = fetchBitmap(context, url)
            delay(THUMBNAIL_PACE_MS)
            result
        }
    }

    private suspend fun fetchBitmap(context: Context, url: String): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(url)
                .get()
                .build()
            client(context).newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val bytes = resp.body?.bytes() ?: return@withContext null
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@withContext null
                bitmapCache.put(url, bmp)
                bmp
            }
        } catch (_: Exception) {
            null
        }
    }
}
