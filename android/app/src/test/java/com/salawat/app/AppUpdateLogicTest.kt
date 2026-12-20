package com.salawat.app

import com.salawat.app.update.AppUpdateLogic
import com.salawat.app.update.SemanticVersion
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateLogicTest {

    @Test
    fun comparesSemanticVersionsCorrectly() {
        assertTrue(AppUpdateLogic.isNewerVersion("0.5.0", "0.6.0"))
        assertTrue(AppUpdateLogic.isNewerVersion("0.9.0", "v0.10.0"))
        assertTrue(AppUpdateLogic.isNewerVersion("0.9.9", "1.0.0"))
        assertTrue(AppUpdateLogic.isNewerVersion("0.6.0-beta.1", "0.6.0"))
        assertFalse(AppUpdateLogic.isNewerVersion("0.5.0", "v0.5.0"))
        assertFalse(AppUpdateLogic.isNewerVersion("0.6.0", "0.5.9"))
        assertFalse(AppUpdateLogic.isNewerVersion("0.6.0", "0.6.0-rc.1"))
        assertNull(SemanticVersion.parse("not-a-version"))
    }

    @Test
    fun parsesGitHubReleaseAndPrefersSalawatApkWithSha256() {
        val digestHex = "6b9646e1bbdfaf38ea86630a295b85d49ce6853768f444f7463a27fba01251eb"
        val json = JSONObject()
            .put("tag_name", "v0.6.0")
            .put("name", "Salawat v0.6.0")
            .put("body", "### What's New\n- In-app updater")
            .put("draft", false)
            .put("prerelease", false)
            .put("html_url", "https://github.com/znajjar/salawat/releases/tag/v0.6.0")
            .put("published_at", "2026-12-20T01:00:00Z")
            .put(
                "assets",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("name", "checksums.txt")
                            .put("browser_download_url", "https://github.com/znajjar/salawat/releases/download/v0.6.0/checksums.txt")
                            .put("size", 256)
                    )
                    .put(
                        JSONObject()
                            .put("name", "other.apk")
                            .put("browser_download_url", "https://github.com/znajjar/salawat/releases/download/v0.6.0/other.apk")
                            .put("size", 1000)
                    )
                    .put(
                        JSONObject()
                            .put("name", "salawat-v0.6.0.apk")
                            .put("browser_download_url", "https://github.com/znajjar/salawat/releases/download/v0.6.0/salawat-v0.6.0.apk")
                            .put("size", 15622095)
                            .put("digest", "sha256:${digestHex.uppercase()}")
                    )
            )

        val release = AppUpdateLogic.parseGitHubRelease(json)
        assertNotNull(release)
        assertEquals("v0.6.0", release!!.tagName)
        assertEquals("0.6.0", release.versionName)
        assertEquals("salawat-v0.6.0.apk", release.apkName)
        assertEquals(15622095L, release.apkSizeBytes)
        assertEquals(digestHex, release.sha256)
        assertTrue(release.releaseNotes.contains("In-app updater"))
    }

    @Test
    fun rejectsDraftPrereleaseAndNonHttpsApkReleases() {
        val baseAsset = JSONArray().put(
            JSONObject()
                .put("name", "salawat-v0.6.0.apk")
                .put("browser_download_url", "https://github.com/znajjar/salawat/releases/download/v0.6.0/salawat-v0.6.0.apk")
                .put("size", 1024)
        )

        val draft = JSONObject()
            .put("tag_name", "v0.6.0")
            .put("draft", true)
            .put("prerelease", false)
            .put("assets", baseAsset)
        assertNull(AppUpdateLogic.parseGitHubRelease(draft))

        val prerelease = JSONObject()
            .put("tag_name", "v0.6.0-rc.1")
            .put("draft", false)
            .put("prerelease", true)
            .put("assets", baseAsset)
        assertNull(AppUpdateLogic.parseGitHubRelease(prerelease))

        val insecure = JSONObject()
            .put("tag_name", "v0.6.0")
            .put("draft", false)
            .put("prerelease", false)
            .put(
                "assets",
                JSONArray().put(
                    JSONObject()
                        .put("name", "salawat-v0.6.0.apk")
                        .put("browser_download_url", "http://example.com/salawat.apk")
                        .put("size", 1024)
                )
            )
        assertNull(AppUpdateLogic.parseGitHubRelease(insecure))
    }

    @Test
    fun autoCheckThrottleAndSkipVersionWork() {
        val now = 1_766_200_000_000L
        assertTrue(AppUpdateLogic.shouldAutoCheck(0L, now))
        assertFalse(AppUpdateLogic.shouldAutoCheck(now - 60_000L, now))
        assertTrue(AppUpdateLogic.shouldAutoCheck(now - AppUpdateLogic.DEFAULT_AUTO_CHECK_INTERVAL_MS, now))

        assertTrue(AppUpdateLogic.isVersionSkipped("0.6.0", "v0.6.0"))
        assertFalse(AppUpdateLogic.isVersionSkipped("0.6.0", "0.7.0"))
        assertFalse(AppUpdateLogic.isVersionSkipped(null, "0.6.0"))
    }

    @Test
    fun sanitizesApkNamesAndFormatsByteSizes() {
        assertEquals(
            "salawat-v0.6.0.apk",
            AppUpdateLogic.sanitizeApkFileName("../../salawat-v0.6.0.apk", "0.6.0")
        )
        assertEquals(
            "salawat-v0.6.0.apk",
            AppUpdateLogic.sanitizeApkFileName("bad_file.txt", "v0.6.0")
        )
        assertEquals("14.9 MB", AppUpdateLogic.formatByteSize(15_622_095L))
        assertEquals("512 KB", AppUpdateLogic.formatByteSize(512 * 1024L))
        assertNull(AppUpdateLogic.parseSha256Digest("md5:1234"))
    }
}
