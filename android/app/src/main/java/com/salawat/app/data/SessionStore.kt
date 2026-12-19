package com.salawat.app.data

import android.content.Context
import com.salawat.app.BuildConfig

class SessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("salawat_prefs", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = prefs.getString(KEY_SERVER_URL, BuildConfig.DEFAULT_SERVER_URL)
            ?.trim()
            ?.trimEnd('/')
            ?.ifEmpty { BuildConfig.DEFAULT_SERVER_URL }
            ?: BuildConfig.DEFAULT_SERVER_URL
        set(value) {
            prefs.edit().putString(KEY_SERVER_URL, value.trim().trimEnd('/')).apply()
        }

    var authToken: String?
        get() = prefs.getString(KEY_AUTH_TOKEN, null)
        set(value) {
            prefs.edit().putString(KEY_AUTH_TOKEN, value).apply()
        }

    var activeGroupId: String?
        get() = prefs.getString(KEY_ACTIVE_GROUP_ID, null)
        set(value) {
            prefs.edit().putString(KEY_ACTIVE_GROUP_ID, value).apply()
        }

    var pendingInviteCode: String?
        get() = prefs.getString(KEY_PENDING_INVITE, null)
        set(value) {
            prefs.edit().putString(KEY_PENDING_INVITE, value).apply()
        }

    var themeMode: ThemeMode
        get() = ThemeMode.fromStorage(prefs.getString(KEY_THEME_MODE, null))
        set(value) {
            prefs.edit().putString(KEY_THEME_MODE, value.storageKey).apply()
        }

    fun clearAuth() {
        prefs.edit()
            .remove(KEY_AUTH_TOKEN)
            .remove(KEY_ACTIVE_GROUP_ID)
            .apply()
    }

    companion object {
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_AUTH_TOKEN = "auth_token"
        private const val KEY_ACTIVE_GROUP_ID = "active_group_id"
        private const val KEY_PENDING_INVITE = "pending_invite"
        private const val KEY_THEME_MODE = "theme_mode"
    }
}
