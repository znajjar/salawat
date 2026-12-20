package com.salawat.app.update

import org.json.JSONObject
import java.util.Locale

data class SemanticVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: String? = null
) : Comparable<SemanticVersion> {

    override fun compareTo(other: SemanticVersion): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)
        return when {
            preRelease == null && other.preRelease == null -> 0
            preRelease == null -> 1
            other.preRelease == null -> -1
            else -> preRelease.compareTo(other.preRelease, ignoreCase = true)
        }
    }

    companion object {
        private val SEMVER_REGEX = Regex(
            """^\s*[vV]?(\d+)\.(\d+)(?:\.(\d+))?(?:-([0-9A-Za-z.-]+))?(?:\+[0-9A-Za-z.-]+)?\s*$"""
        )

        fun parse(raw: String?): SemanticVersion? {
            if (raw.isNullOrBlank()) return null
            val match = SEMVER_REGEX.matchEntire(raw) ?: return null
            val major = match.groupValues[1].toIntOrNull() ?: return null
            val minor = match.groupValues[2].toIntOrNull() ?: return null
            val patch = match.groupValues[3].toIntOrNull() ?: 0
            val pre = match.groupValues[4].takeIf { it.isNotBlank() }
            return SemanticVersion(major, minor, patch, pre)
        }
    }
}

data class AppUpdateRelease(
    val tagName: String,
    val versionName: String,
    val title: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val sha256: String?,
    val publishedAt: String?
)

object AppUpdateLogic {
    const val DEFAULT_AUTO_CHECK_INTERVAL_MS: Long = 12L * 60L * 60L * 1000L

    fun normalizeVersionName(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V")

    fun isNewerVersion(currentVersionName: String, candidateVersionName: String): Boolean {
        val current = SemanticVersion.parse(currentVersionName) ?: return false
        val candidate = SemanticVersion.parse(candidateVersionName) ?: return false
        return candidate > current
    }

    fun shouldAutoCheck(
        lastCheckedAtMillis: Long,
        nowMillis: Long,
        minIntervalMillis: Long = DEFAULT_AUTO_CHECK_INTERVAL_MS
    ): Boolean {
        if (lastCheckedAtMillis <= 0L) return true
        return (nowMillis - lastCheckedAtMillis) >= minIntervalMillis
    }

    fun isVersionSkipped(skippedVersionName: String?, candidateVersionName: String): Boolean {
        if (skippedVersionName.isNullOrBlank()) return false
        val skipped = SemanticVersion.parse(skippedVersionName)
        val candidate = SemanticVersion.parse(candidateVersionName)
        if (skipped != null && candidate != null) {
            return skipped == candidate
        }
        return normalizeVersionName(skippedVersionName)
            .equals(normalizeVersionName(candidateVersionName), ignoreCase = true)
    }

    fun parseSha256Digest(rawDigest: String?): String? {
        if (rawDigest.isNullOrBlank()) return null
        val trimmed = rawDigest.trim()
        val hex = if (trimmed.startsWith("sha256:", ignoreCase = true)) {
            trimmed.substringAfter(':').trim()
        } else {
            return null
        }
        if (hex.length != 64 || !hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            return null
        }
        return hex.lowercase(Locale.US)
    }

    fun sanitizeApkFileName(rawName: String, fallbackVersion: String): String {
        val base = rawName.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("""[^A-Za-z0-9._-]"""), "_")
            .trim('_')
        val safe = if (base.endsWith(".apk", ignoreCase = true) && base.length > 4) {
            base
        } else {
            "salawat-v${normalizeVersionName(fallbackVersion).replace(Regex("""[^A-Za-z0-9._-]"""), "_")}.apk"
        }
        return safe
    }

    fun formatByteSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        return when {
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    fun parseGitHubRelease(json: JSONObject): AppUpdateRelease? {
        if (json.optBoolean("draft", false) || json.optBoolean("prerelease", false)) {
            return null
        }
        val tagName = json.optString("tag_name", "").trim()
        if (tagName.isBlank()) return null
        val versionName = normalizeVersionName(tagName)
        if (SemanticVersion.parse(versionName) == null) return null

        val assets = json.optJSONArray("assets") ?: return null
        var fallbackAsset: JSONObject? = null
        var preferredAsset: JSONObject? = null
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name", "").trim()
            val url = asset.optString("browser_download_url", "").trim()
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            if (!url.startsWith("https://", ignoreCase = true)) continue
            if (preferredAsset == null && name.startsWith("salawat", ignoreCase = true)) {
                preferredAsset = asset
            }
            if (fallbackAsset == null) {
                fallbackAsset = asset
            }
        }
        val apkAsset = preferredAsset ?: fallbackAsset ?: return null

        val apkName = apkAsset.optString("name", "").trim()
        val downloadUrl = apkAsset.optString("browser_download_url", "").trim()
        val sizeBytes = apkAsset.optLong("size", 0L).coerceAtLeast(0L)
        val sha256 = parseSha256Digest(apkAsset.optString("digest", ""))
        val title = json.optString("name", "").trim().ifBlank { "Salawat $tagName" }
        val body = json.optString("body", "").trim()
        val htmlUrl = json.optString("html_url", "").trim()
            .takeIf { it.startsWith("https://", ignoreCase = true) }
            ?: "https://github.com/znajjar/salawat/releases/tag/$tagName"
        val publishedAt = json.optString("published_at", "").trim().ifBlank { null }

        return AppUpdateRelease(
            tagName = tagName,
            versionName = versionName,
            title = title,
            releaseNotes = body,
            htmlUrl = htmlUrl,
            apkName = apkName,
            apkDownloadUrl = downloadUrl,
            apkSizeBytes = sizeBytes,
            sha256 = sha256,
            publishedAt = publishedAt
        )
    }
}
