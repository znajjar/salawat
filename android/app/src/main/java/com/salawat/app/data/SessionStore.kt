package com.salawat.app.data

import android.content.Context
import com.salawat.app.BuildConfig
import com.salawat.app.auth.AuthConfig
import com.salawat.app.auth.AuthTokenStore
import com.salawat.app.auth.AuthTokens
import com.salawat.app.auth.PendingPkceAuth
import com.salawat.app.auth.decodeScopedCachedAuthConfig
import com.salawat.app.auth.normalizeServerUrl
import com.salawat.app.notifications.DEFAULT_ISHA_BEDTIME
import com.salawat.app.notifications.DEFAULT_ISHA_BEDTIME_ENABLED
import com.salawat.app.notifications.normalizeBedtimeHHMM

class SessionStore(context: Context) : AuthTokenStore {
    private val prefs = context.getSharedPreferences("salawat_prefs", Context.MODE_PRIVATE)

    val serverUrl: String = BuildConfig.DEFAULT_SERVER_URL.trimEnd('/')

    override var authToken: String?
        get() = prefs.getString(KEY_AUTH_TOKEN, null)
        set(value) {
            prefs.edit().putString(KEY_AUTH_TOKEN, value).apply()
        }

    override var refreshToken: String?
        get() = prefs.getString(KEY_REFRESH_TOKEN, null)
        set(value) {
            prefs.edit().apply {
                if (value.isNullOrBlank()) remove(KEY_REFRESH_TOKEN) else putString(KEY_REFRESH_TOKEN, value)
            }.apply()
        }

    override var tokenExpiresAtMillis: Long?
        get() {
            if (!prefs.contains(KEY_TOKEN_EXPIRES_AT)) return null
            val value = prefs.getLong(KEY_TOKEN_EXPIRES_AT, 0L)
            return if (value > 0L) value else null
        }
        set(value) {
            prefs.edit().apply {
                if (value == null || value <= 0L) remove(KEY_TOKEN_EXPIRES_AT) else putLong(KEY_TOKEN_EXPIRES_AT, value)
            }.apply()
        }

    override var authProviderMode: String?
        get() = prefs.getString(KEY_AUTH_PROVIDER_MODE, null)
        set(value) {
            prefs.edit().apply {
                if (value.isNullOrBlank()) remove(KEY_AUTH_PROVIDER_MODE) else putString(KEY_AUTH_PROVIDER_MODE, value)
            }.apply()
        }

    var cachedAuthConfigJson: String?
        get() = prefs.getString(KEY_CACHED_AUTH_CONFIG_JSON, null)
        set(value) {
            prefs.edit().apply {
                if (value.isNullOrBlank()) {
                    remove(KEY_CACHED_AUTH_CONFIG_JSON)
                    remove(KEY_CACHED_AUTH_CONFIG_SERVER_URL)
                } else {
                    putString(KEY_CACHED_AUTH_CONFIG_JSON, value)
                    val normalizedUrl = normalizeServerUrl(serverUrl)
                    if (normalizedUrl != null) {
                        putString(KEY_CACHED_AUTH_CONFIG_SERVER_URL, normalizedUrl)
                    } else {
                        remove(KEY_CACHED_AUTH_CONFIG_SERVER_URL)
                    }
                }
            }.apply()
        }

    var cachedAuthConfigServerUrl: String?
        get() = prefs.getString(KEY_CACHED_AUTH_CONFIG_SERVER_URL, null)
        set(value) {
            val normalized = normalizeServerUrl(value)
            prefs.edit().apply {
                if (normalized == null) {
                    remove(KEY_CACHED_AUTH_CONFIG_SERVER_URL)
                } else {
                    putString(KEY_CACHED_AUTH_CONFIG_SERVER_URL, normalized)
                }
            }.apply()
        }

    override fun getCachedAuthConfig(serverUrl: String): AuthConfig? {
        return decodeScopedCachedAuthConfig(
            cachedJson = cachedAuthConfigJson,
            cachedServerUrl = cachedAuthConfigServerUrl,
            expectedServerUrl = serverUrl
        )
    }

    override fun setCachedAuthConfig(serverUrl: String, config: AuthConfig?) {
        val normalizedUrl = normalizeServerUrl(serverUrl)
        prefs.edit().apply {
            if (config == null || normalizedUrl == null) {
                remove(KEY_CACHED_AUTH_CONFIG_JSON)
                remove(KEY_CACHED_AUTH_CONFIG_SERVER_URL)
            } else {
                putString(KEY_CACHED_AUTH_CONFIG_JSON, config.toJson().toString())
                putString(KEY_CACHED_AUTH_CONFIG_SERVER_URL, normalizedUrl)
            }
        }.apply()
    }

    override var cachedAuthConfig: AuthConfig?
        get() = getCachedAuthConfig(serverUrl)
        set(value) {
            setCachedAuthConfig(serverUrl, value)
        }

    var pendingPkceAuth: PendingPkceAuth?
        get() {
            val state = prefs.getString(KEY_PENDING_PKCE_STATE, null)?.takeIf { it.isNotBlank() } ?: return null
            val verifier = prefs.getString(KEY_PENDING_PKCE_VERIFIER, null)?.takeIf { it.isNotBlank() } ?: return null
            val redirectUri = prefs.getString(KEY_PENDING_PKCE_REDIRECT_URI, null)?.takeIf { it.isNotBlank() } ?: return null
            val createdAt = prefs.getLong(KEY_PENDING_PKCE_CREATED_AT, 0L)
            if (createdAt <= 0L) return null
            return PendingPkceAuth(
                state = state,
                codeVerifier = verifier,
                redirectUri = redirectUri,
                createdAtMillis = createdAt
            )
        }
        set(value) {
            val editor = prefs.edit()
            if (value == null) {
                editor
                    .remove(KEY_PENDING_PKCE_STATE)
                    .remove(KEY_PENDING_PKCE_VERIFIER)
                    .remove(KEY_PENDING_PKCE_REDIRECT_URI)
                    .remove(KEY_PENDING_PKCE_CREATED_AT)
                    .apply()
            } else {
                // Commit synchronously before launching Custom Tabs so process death never loses PKCE state.
                editor
                    .putString(KEY_PENDING_PKCE_STATE, value.state)
                    .putString(KEY_PENDING_PKCE_VERIFIER, value.codeVerifier)
                    .putString(KEY_PENDING_PKCE_REDIRECT_URI, value.redirectUri)
                    .putLong(KEY_PENDING_PKCE_CREATED_AT, value.createdAtMillis)
                    .commit()
            }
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

    var timeFormatMode: TimeFormatMode
        get() = TimeFormatMode.fromStorage(prefs.getString(KEY_TIME_FORMAT_MODE, null))
        set(value) {
            prefs.edit().putString(KEY_TIME_FORMAT_MODE, value.storageKey).apply()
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

    var ishaBedtimeEnabled: Boolean
        get() = prefs.getBoolean(KEY_ISHA_BEDTIME_ENABLED, DEFAULT_ISHA_BEDTIME_ENABLED)
        set(value) {
            prefs.edit().putBoolean(KEY_ISHA_BEDTIME_ENABLED, value).apply()
        }

    var ishaBedtime: String
        get() = normalizeBedtimeHHMM(prefs.getString(KEY_ISHA_BEDTIME, DEFAULT_ISHA_BEDTIME))
        set(value) {
            prefs.edit().putString(KEY_ISHA_BEDTIME, normalizeBedtimeHHMM(value)).apply()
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

    var activeProgressAlarmCodes: Set<String>
        get() = prefs.getStringSet(KEY_ACTIVE_PROGRESS_ALARM_CODES, emptySet())?.toSet() ?: emptySet()
        set(value) {
            prefs.edit().putStringSet(KEY_ACTIVE_PROGRESS_ALARM_CODES, value.toSet()).apply()
        }

    var spectatorAlertsEnabledAny: Boolean
        get() = prefs.getBoolean(KEY_SPECTATOR_ALERTS_ENABLED_ANY, false)
        set(value) {
            prefs.edit().putBoolean(KEY_SPECTATOR_ALERTS_ENABLED_ANY, value).apply()
        }

    var cachedUpcomingSpectatorAlertsJson: String?
        get() = prefs.getString(KEY_CACHED_UPCOMING_SPECTATOR_ALERTS, null)
        set(value) {
            prefs.edit().putString(KEY_CACHED_UPCOMING_SPECTATOR_ALERTS, value).apply()
        }

    var scheduledSpectatorAlarmCodes: Set<String>
        get() = prefs.getStringSet(KEY_SCHEDULED_SPECTATOR_ALARM_CODES, emptySet())?.toSet() ?: emptySet()
        set(value) {
            prefs.edit().putStringSet(KEY_SCHEDULED_SPECTATOR_ALARM_CODES, value.toSet()).apply()
        }

    var activeSpectatorProgressAlarmCodes: Set<String>
        get() = prefs.getStringSet(KEY_ACTIVE_SPECTATOR_PROGRESS_ALARM_CODES, emptySet())?.toSet() ?: emptySet()
        set(value) {
            prefs.edit().putStringSet(KEY_ACTIVE_SPECTATOR_PROGRESS_ALARM_CODES, value.toSet()).apply()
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

    var isPureSpectator: Boolean
        get() = prefs.getBoolean(KEY_IS_PURE_SPECTATOR, false)
        set(value) {
            prefs.edit().putBoolean(KEY_IS_PURE_SPECTATOR, value).apply()
        }

    var hasOptedIntoTracking: Boolean
        get() = prefs.getBoolean(KEY_HAS_OPTED_INTO_TRACKING, false)
        set(value) {
            prefs.edit().putBoolean(KEY_HAS_OPTED_INTO_TRACKING, value).apply()
        }

    override fun saveTokens(tokens: AuthTokens) {
        prefs.edit().apply {
            putString(KEY_AUTH_TOKEN, tokens.accessToken)
            if (tokens.refreshToken.isNullOrBlank()) {
                remove(KEY_REFRESH_TOKEN)
            } else {
                putString(KEY_REFRESH_TOKEN, tokens.refreshToken)
            }
            if (tokens.expiresAtMillis == null || tokens.expiresAtMillis <= 0L) {
                remove(KEY_TOKEN_EXPIRES_AT)
            } else {
                putLong(KEY_TOKEN_EXPIRES_AT, tokens.expiresAtMillis)
            }
            putString(KEY_AUTH_PROVIDER_MODE, tokens.providerMode)
        }.apply()
    }

    override fun clearAuth() {
        prefs.edit()
            .remove(KEY_AUTH_TOKEN)
            .remove(KEY_REFRESH_TOKEN)
            .remove(KEY_TOKEN_EXPIRES_AT)
            .remove(KEY_AUTH_PROVIDER_MODE)
            .remove(KEY_PENDING_PKCE_STATE)
            .remove(KEY_PENDING_PKCE_VERIFIER)
            .remove(KEY_PENDING_PKCE_REDIRECT_URI)
            .remove(KEY_PENDING_PKCE_CREATED_AT)
            .remove(KEY_ACTIVE_GROUP_ID)
            .remove(KEY_CACHED_UPCOMING_SCHEDULE)
            .remove(KEY_SCHEDULED_ALARM_CODES)
            .remove(KEY_ACTIVE_PROGRESS_ALARM_CODES)
            .remove(KEY_SPECTATOR_ALERTS_ENABLED_ANY)
            .remove(KEY_CACHED_UPCOMING_SPECTATOR_ALERTS)
            .remove(KEY_SCHEDULED_SPECTATOR_ALARM_CODES)
            .remove(KEY_ACTIVE_SPECTATOR_PROGRESS_ALARM_CODES)
            .remove(KEY_IS_PURE_SPECTATOR)
            .remove(KEY_HAS_OPTED_INTO_TRACKING)
            .apply()
    }

    companion object {
        private const val KEY_AUTH_TOKEN = "auth_token"
        private const val KEY_REFRESH_TOKEN = "refresh_token"
        private const val KEY_TOKEN_EXPIRES_AT = "token_expires_at"
        private const val KEY_AUTH_PROVIDER_MODE = "auth_provider_mode"
        private const val KEY_CACHED_AUTH_CONFIG_JSON = "cached_auth_config_json"
        private const val KEY_CACHED_AUTH_CONFIG_SERVER_URL = "cached_auth_config_server_url"
        private const val KEY_PENDING_PKCE_STATE = "pending_pkce_state"
        private const val KEY_PENDING_PKCE_VERIFIER = "pending_pkce_verifier"
        private const val KEY_PENDING_PKCE_REDIRECT_URI = "pending_pkce_redirect_uri"
        private const val KEY_PENDING_PKCE_CREATED_AT = "pending_pkce_created_at"
        private const val KEY_ACTIVE_GROUP_ID = "active_group_id"
        private const val KEY_PENDING_INVITE = "pending_invite"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_TIME_FORMAT_MODE = "time_format_mode"
        private const val KEY_REMINDERS_ENABLED = "reminders_enabled"
        private const val KEY_REMINDER_MINUTES = "reminder_minutes_before_end"
        private const val KEY_ISHA_BEDTIME_ENABLED = "isha_bedtime_enabled"
        private const val KEY_ISHA_BEDTIME = "isha_bedtime"
        private const val KEY_CACHED_UPCOMING_SCHEDULE = "cached_upcoming_schedule_json"
        private const val KEY_SCHEDULED_ALARM_CODES = "scheduled_alarm_codes"
        private const val KEY_ACTIVE_PROGRESS_ALARM_CODES = "active_progress_alarm_codes"
        private const val KEY_SPECTATOR_ALERTS_ENABLED_ANY = "spectator_alerts_enabled_any"
        private const val KEY_CACHED_UPCOMING_SPECTATOR_ALERTS = "cached_upcoming_spectator_alerts_json"
        private const val KEY_SCHEDULED_SPECTATOR_ALARM_CODES = "scheduled_spectator_alarm_codes"
        private const val KEY_ACTIVE_SPECTATOR_PROGRESS_ALARM_CODES = "active_spectator_progress_alarm_codes"
        private const val KEY_LAST_UPDATE_CHECK_AT = "last_update_check_at_ms"
        private const val KEY_SKIPPED_UPDATE_VERSION = "skipped_update_version"
        private const val KEY_IS_PURE_SPECTATOR = "is_pure_spectator"
        private const val KEY_HAS_OPTED_INTO_TRACKING = "has_opted_into_tracking"
    }
}
