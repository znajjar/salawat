package com.salawat.app.data

import android.content.Context
import com.salawat.app.BuildConfig

class SessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("salawat_prefs", Context.MODE_PRIVATE)

    val serverUrl: String = BuildConfig.DEFAULT_SERVER_URL.trimEnd('/')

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

    var remindersEnabled: Boolean
        get() = prefs.getBoolean(KEY_REMINDERS_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_REMINDERS_ENABLED, value).apply()
        }

    var reminderMinutesBeforeEnd: Int
        get() = prefs.getInt(KEY_REMINDER_MINUTES, 15).coerceIn(1, 120)
        set(value) {
            prefs.edit().putInt(KEY_REMINDER_MINUTES, value.coerceIn(1, 120)).apply()
        }

    var cachedUpcomingScheduleJson: String?
        get() = prefs.getString(KEY_CACHED_UPCOMING_SCHEDULE, null)
        set(value) {
            prefs.edit().putString(KEY_CACHED_UPCOMING_SCHEDULE, value).apply()
        }

    var scheduledAlarmCodes: Set<String>
        get() = prefs.getStringSet(KEY_SCHEDULED_ALARM_CODES, emptySet())?.toSet() ?: emptySet()
        set(value) {
            prefs.edit().putStringSet(KEY_SCHEDULED_ALARM_CODES, value.toSet()).apply()
        }

    var lastUpdateCheckAtMillis: Long
        get() = prefs.getLong(KEY_LAST_UPDATE_CHECK_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_LAST_UPDATE_CHECK_AT, value).apply()
        }

    var skippedUpdateVersion: String?
        get() = prefs.getString(KEY_SKIPPED_UPDATE_VERSION, null)
        set(value) {
            prefs.edit().putString(KEY_SKIPPED_UPDATE_VERSION, value).apply()
        }

    fun clearAuth() {
        prefs.edit()
            .remove(KEY_AUTH_TOKEN)
            .remove(KEY_ACTIVE_GROUP_ID)
            .remove(KEY_CACHED_UPCOMING_SCHEDULE)
            .remove(KEY_SCHEDULED_ALARM_CODES)
            .apply()
    }

    companion object {
        private const val KEY_AUTH_TOKEN = "auth_token"
        private const val KEY_ACTIVE_GROUP_ID = "active_group_id"
        private const val KEY_PENDING_INVITE = "pending_invite"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_REMINDERS_ENABLED = "reminders_enabled"
        private const val KEY_REMINDER_MINUTES = "reminder_minutes_before_end"
        private const val KEY_CACHED_UPCOMING_SCHEDULE = "cached_upcoming_schedule_json"
        private const val KEY_SCHEDULED_ALARM_CODES = "scheduled_alarm_codes"
        private const val KEY_LAST_UPDATE_CHECK_AT = "last_update_check_at_ms"
        private const val KEY_SKIPPED_UPDATE_VERSION = "skipped_update_version"
    }
}
