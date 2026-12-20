package com.salawat.app.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.salawat.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

object AppUpdater {
    const val LATEST_RELEASE_API_URL = "https://api.github.com/repos/znajjar/salawat/releases/latest"
    const val RELEASES_PAGE_URL = "https://github.com/znajjar/salawat/releases"
    private const val UPDATES_DIR = "updates"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun fetchLatestRelease(apiUrl: String = LATEST_RELEASE_API_URL): AppUpdateRelease? =
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url(apiUrl)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "Salawat-Android/${BuildConfig.VERSION_NAME}")
                .get()
                .build()

            client.newCall(req).execute().use { resp ->
                if (resp.code == 404) {
                    return@withContext null
                }
                if (resp.code == 403) {
                    throw IOException("GitHub rate limit reached. Try again later or open Releases.")
                }
                if (!resp.isSuccessful) {
                    throw IOException("Update check failed (HTTP ${resp.code})")
                }
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return@withContext null
                AppUpdateLogic.parseGitHubRelease(JSONObject(body))
            }
        }

    suspend fun downloadApk(
        context: Context,
        release: AppUpdateRelease,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, UPDATES_DIR).apply { mkdirs() }
        val targetName = AppUpdateLogic.sanitizeApkFileName(release.apkName, release.versionName)
        val targetFile = File(dir, targetName)

        // Reuse an already-downloaded verified APK if present
        if (targetFile.exists() && isValidExistingApk(targetFile, release)) {
            val size = targetFile.length()
            onProgress(size, size)
            return@withContext targetFile
        }

        // Clean any older cached update files before downloading
        dir.listFiles()?.forEach { existing ->
            if (existing.absolutePath != targetFile.absolutePath) {
                existing.delete()
            }
        }
        targetFile.delete()

        val partFile = File(dir, "$targetName.part")
        partFile.delete()

        val req = Request.Builder()
            .url(release.apkDownloadUrl)
            .header("User-Agent", "Salawat-Android/${BuildConfig.VERSION_NAME}")
            .get()
            .build()

        try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("Failed to download update (HTTP ${resp.code})")
                }
                val body = resp.body ?: throw IOException("Empty download response")
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: release.apkSizeBytes
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                var lastReported = 0L

                onProgress(0L, totalBytes)
                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            downloaded += read
                            if (downloaded - lastReported >= 64 * 1024 || (totalBytes > 0 && downloaded >= totalBytes)) {
                                lastReported = downloaded
                                onProgress(downloaded, totalBytes)
                            }
                        }
                        output.flush()
                    }
                }

                if (downloaded <= 0L) {
                    throw IOException("Downloaded APK was empty")
                }

                val expectedSha = release.sha256
                if (!expectedSha.isNullOrBlank()) {
                    val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                        throw IOException("Update verification failed (SHA-256 mismatch)")
                    }
                }

                if (!partFile.renameTo(targetFile)) {
                    partFile.copyTo(targetFile, overwrite = true)
                    partFile.delete()
                }
                onProgress(downloaded, if (totalBytes > 0L) totalBytes else downloaded)
                targetFile
            }
        } catch (e: Exception) {
            partFile.delete()
            throw e
        }
    }

    fun canRequestPackageInstalls(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun createInstallPermissionIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

    fun launchApkInstaller(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(intent)
    }

    fun cleanupCachedUpdates(context: Context) {
        val dir = File(context.cacheDir, UPDATES_DIR)
        if (!dir.exists()) return
        dir.listFiles()?.forEach { it.delete() }
    }

    private fun isValidExistingApk(file: File, release: AppUpdateRelease): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
        val expectedSha = release.sha256
        if (!expectedSha.isNullOrBlank()) {
            return sha256Of(file).equals(expectedSha, ignoreCase = true)
        }
        return release.apkSizeBytes > 0L && file.length() == release.apkSizeBytes
    }

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read == -1) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
