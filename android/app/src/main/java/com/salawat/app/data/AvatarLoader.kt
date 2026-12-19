package com.salawat.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object AvatarLoader {
    private const val DISK_CACHE_BYTES = 16L * 1024L * 1024L // 16 MB
    private const val MEMORY_CACHE_KB = 12 * 1024 // 12 MB

    @Volatile
    private var httpClient: OkHttpClient? = null

    private val bitmapCache = object : LruCache<String, Bitmap>(MEMORY_CACHE_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
    }

    private val schemaCache = ConcurrentHashMap<String, List<DiceBearTraitOption>>()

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

        return withContext(Dispatchers.IO) {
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

    suspend fun loadStyleTraits(context: Context, styleId: String): List<DiceBearTraitOption> {
        schemaCache[styleId]?.let { return it }

        return withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url(DiceBear.schemaUrl(styleId))
                    .get()
                    .build()
                client(context).newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext emptyList()
                    val raw = resp.body?.string() ?: return@withContext emptyList()
                    val parsed = DiceBearSchemaParser.parse(raw)
                    if (parsed.isNotEmpty()) {
                        schemaCache[styleId] = parsed
                    }
                    parsed
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
}
