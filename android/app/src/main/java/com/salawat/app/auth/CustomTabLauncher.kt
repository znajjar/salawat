package com.salawat.app.auth

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Bundle

/**
 * Opens OAuth2/OIDC authorize URLs (and optional account management pages) in Chrome Custom Tabs
 * using Android's standard Custom Tabs intent protocol (`android.support.customtabs.extra.SESSION`
 * + toolbar color extras) with zero extra library dependencies, falling back gracefully to a
 * standard browser `ACTION_VIEW` intent.
 */
object CustomTabLauncher {
    private const val EXTRA_CUSTOM_TABS_SESSION = "android.support.customtabs.extra.SESSION"
    private const val EXTRA_CUSTOM_TABS_TOOLBAR_COLOR = "android.support.customtabs.extra.TOOLBAR_COLOR"
    private const val EXTRA_CUSTOM_TABS_TITLE_VISIBILITY = "android.support.customtabs.extra.TITLE_VISIBILITY"
    private const val EXTRA_CUSTOM_TABS_COLOR_SCHEME = "androidx.browser.customtabs.extra.COLOR_SCHEME"
    private const val SHOW_PAGE_TITLE = 1
    private const val COLOR_SCHEME_SYSTEM = 0

    private const val TOOLBAR_COLOR = 0xFF0F6B56.toInt()

    /**
     * Unwraps any [ContextWrapper] chain (such as Compose's [androidx.compose.ui.platform.LocalContext])
     * to find the host [Activity], avoiding unnecessary `FLAG_ACTIVITY_NEW_TASK` split tasks.
     */
    internal fun findActivity(context: Context): Activity? {
        var current: Context? = context
        while (current != null) {
            if (current is Activity) return current
            if (current !is ContextWrapper) return null
            val next = current.baseContext
            if (next === current) return null
            current = next
        }
        return null
    }

    /**
     * Launches [url] in a Custom Tab (falling back to standard `ACTION_VIEW` browser intent).
     * Returns true if a browser activity was launched, false if no handler exists on the device.
     */
    fun launch(context: Context, url: String): Boolean {
        val uri = try {
            Uri.parse(url)
        } catch (_: Exception) {
            return false
        }

        val hostActivity = findActivity(context)
        val launchContext: Context = hostActivity ?: context
        val needsNewTaskFlag = hostActivity == null

        val customTabIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            val sessionExtras = Bundle().apply {
                // Standard Custom Tabs protocol: a null binder signals an unbound Custom Tab session.
                putBinder(EXTRA_CUSTOM_TABS_SESSION, null)
            }
            putExtras(sessionExtras)
            putExtra(EXTRA_CUSTOM_TABS_TOOLBAR_COLOR, TOOLBAR_COLOR)
            putExtra(EXTRA_CUSTOM_TABS_TITLE_VISIBILITY, SHOW_PAGE_TITLE)
            putExtra(EXTRA_CUSTOM_TABS_COLOR_SCHEME, COLOR_SCHEME_SYSTEM)
            if (needsNewTaskFlag) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        return try {
            launchContext.startActivity(customTabIntent)
            true
        } catch (_: ActivityNotFoundException) {
            launchFallbackBrowser(launchContext, needsNewTaskFlag, uri)
        } catch (_: Exception) {
            launchFallbackBrowser(launchContext, needsNewTaskFlag, uri)
        }
    }

    private fun launchFallbackBrowser(
        context: Context,
        needsNewTaskFlag: Boolean,
        uri: Uri
    ): Boolean {
        val fallback = Intent(Intent.ACTION_VIEW, uri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            if (needsNewTaskFlag) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return try {
            context.startActivity(fallback)
            true
        } catch (_: Exception) {
            false
        }
    }
}
