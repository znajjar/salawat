import type { ThemeMode, TimeFormatMode } from '../types/api';

export type StoredAuthProvider = 'builtin' | 'oidc' | 'dev';
export type AuthSsoBoundState = '1' | '0' | null;

const KEYS = {
  AUTH_TOKEN: 'salawat_auth_token',
  AUTH_REFRESH_TOKEN: 'salawat_auth_refresh_token',
  AUTH_EXPIRES_AT: 'salawat_auth_expires_at',
  AUTH_PROVIDER: 'salawat_auth_provider',
  AUTH_SSO_BOUND: 'salawat_auth_sso_bound',
  ACTIVE_GROUP_ID: 'salawat_active_group_id',
  PENDING_INVITE: 'salawat_pending_invite',
  THEME_MODE: 'salawat_theme_mode',
  TIME_FORMAT_MODE: 'salawat_time_format_mode',
  INSTALL_DISMISSED: 'salawat_install_banner_dismissed',
  DEVICE_REMINDERS_ENABLED: 'salawat_device_reminders_enabled',
  REMINDER_MINUTES: 'salawat_reminder_minutes_before_end',
  ISHA_BEDTIME_ENABLED: 'salawat_isha_bedtime_enabled',
  ISHA_BEDTIME: 'salawat_isha_bedtime',
  FOREGROUND_NOTIFIED_KEYS: 'salawat_foreground_notified_keys',
  TRACKING_OPT_IN: 'salawat_tracking_opt_in',
  CACHE_PREFIX: 'salawat_cache_v2:',
  LEGACY_CACHE_PREFIX: 'salawat_cache_v1:',
} as const;

const SESSION_KEYS = {
  SUPPRESS_AUTO_SSO: 'salawat_suppress_auto_sso',
} as const;

function safeGet(key: string): string | null {
  try {
    if (typeof localStorage === 'undefined') return null;
    return localStorage.getItem(key);
  } catch {
    return null;
  }
}

function safeSet(key: string, value: string | null): void {
  try {
    if (typeof localStorage === 'undefined') return;
    if (value === null) {
      localStorage.removeItem(key);
    } else {
      localStorage.setItem(key, value);
    }
  } catch {
    // Quota or private-mode storage error; non-fatal
  }
}

function safeSessionGet(key: string): string | null {
  try {
    if (typeof sessionStorage === 'undefined') return null;
    return sessionStorage.getItem(key);
  } catch {
    return null;
  }
}

function safeSessionSet(key: string, value: string | null): void {
  try {
    if (typeof sessionStorage === 'undefined') return;
    if (value === null) {
      sessionStorage.removeItem(key);
    } else {
      sessionStorage.setItem(key, value);
    }
  } catch {
    // Non-fatal
  }
}

/**
 * Returns true if `token` has the 3-segment dot-separated shape of a compact JWS/JWT.
 * Used to distinguish short-lived external JWTs from legacy 64-char opaque session tokens.
 */
export function isJwtToken(token: string | null | undefined): boolean {
  if (!token) return false;
  const trimmed = token.trim();
  if (!trimmed || /\s/.test(trimmed)) return false;
  const parts = trimmed.split('.');
  return parts.length === 3 && parts.every((part) => part.length > 0);
}

export function getAuthToken(): string | null {
  return safeGet(KEYS.AUTH_TOKEN);
}

export function setAuthToken(token: string | null): void {
  safeSet(KEYS.AUTH_TOKEN, token);
}

export function getAuthRefreshToken(): string | null {
  return safeGet(KEYS.AUTH_REFRESH_TOKEN);
}

export function setAuthRefreshToken(refreshToken: string | null): void {
  safeSet(KEYS.AUTH_REFRESH_TOKEN, refreshToken);
}

export function getAuthExpiresAt(): number | null {
  const raw = safeGet(KEYS.AUTH_EXPIRES_AT);
  if (!raw) return null;
  const parsed = Number(raw);
  if (!Number.isFinite(parsed) || parsed <= 0) return null;
  return parsed;
}

export function setAuthExpiresAt(expiresAtMs: number | null): void {
  if (expiresAtMs === null || !Number.isFinite(expiresAtMs) || expiresAtMs <= 0) {
    safeSet(KEYS.AUTH_EXPIRES_AT, null);
    return;
  }
  safeSet(KEYS.AUTH_EXPIRES_AT, String(Math.round(expiresAtMs)));
}

export function getAuthProvider(): StoredAuthProvider | null {
  const raw = safeGet(KEYS.AUTH_PROVIDER)?.trim().toLowerCase();
  if (raw === 'builtin' || raw === 'oidc' || raw === 'dev') {
    return raw;
  }
  const token = getAuthToken();
  if (!token) return null;
  return isJwtToken(token) ? 'oidc' : 'builtin';
}

export function setAuthProvider(provider: StoredAuthProvider | null): void {
  safeSet(KEYS.AUTH_PROVIDER, provider);
}

export function getAuthSsoBound(): AuthSsoBoundState {
  const raw = safeGet(KEYS.AUTH_SSO_BOUND);
  if (raw === '1' || raw === '0') {
    return raw;
  }
  return null;
}

export function setAuthSsoBound(bound: AuthSsoBoundState): void {
  safeSet(KEYS.AUTH_SSO_BOUND, bound === '1' || bound === '0' ? bound : null);
}

export function clearAuthTokens(): void {
  setAuthToken(null);
  setAuthRefreshToken(null);
  setAuthExpiresAt(null);
  setAuthProvider(null);
  setAuthSsoBound(null);
}

export function isAutoSsoSuppressed(): boolean {
  return safeSessionGet(SESSION_KEYS.SUPPRESS_AUTO_SSO) === '1';
}

export function setAutoSsoSuppressed(suppressed: boolean): void {
  safeSessionSet(SESSION_KEYS.SUPPRESS_AUTO_SSO, suppressed ? '1' : null);
}

export function getActiveGroupId(): string | null {
  return safeGet(KEYS.ACTIVE_GROUP_ID);
}

export function setActiveGroupId(groupId: string | null): void {
  safeSet(KEYS.ACTIVE_GROUP_ID, groupId);
}

export function getPendingInviteCode(): string | null {
  return safeGet(KEYS.PENDING_INVITE);
}

export function setPendingInviteCode(code: string | null): void {
  safeSet(KEYS.PENDING_INVITE, code ? code.trim().toUpperCase() : null);
}

export function getThemeMode(): ThemeMode {
  const raw = safeGet(KEYS.THEME_MODE)?.trim().toLowerCase();
  if (raw === 'light' || raw === 'dark' || raw === 'system') {
    return raw;
  }
  return 'system';
}

export function setThemeMode(mode: ThemeMode): void {
  safeSet(KEYS.THEME_MODE, mode);
}

export function getTimeFormatMode(): TimeFormatMode {
  const raw = safeGet(KEYS.TIME_FORMAT_MODE)?.trim().toLowerCase();
  if (raw === '12h' || raw === '24h' || raw === 'system') {
    return raw;
  }
  return 'system';
}

export function setTimeFormatMode(mode: TimeFormatMode): void {
  safeSet(KEYS.TIME_FORMAT_MODE, mode);
}

export function isInstallBannerDismissed(): boolean {
  return safeGet(KEYS.INSTALL_DISMISSED) === '1';
}

export function setInstallBannerDismissed(dismissed: boolean): void {
  safeSet(KEYS.INSTALL_DISMISSED, dismissed ? '1' : null);
}

export function getPersonalTrackingOptIn(): boolean {
  return safeGet(KEYS.TRACKING_OPT_IN) === '1';
}

export function setPersonalTrackingOptIn(enabled: boolean): void {
  safeSet(KEYS.TRACKING_OPT_IN, enabled ? '1' : null);
}

export function getDeviceRemindersEnabled(): boolean {
  return safeGet(KEYS.DEVICE_REMINDERS_ENABLED) === '1';
}

export function setDeviceRemindersEnabled(enabled: boolean): void {
  safeSet(KEYS.DEVICE_REMINDERS_ENABLED, enabled ? '1' : null);
}

export function getCachedReminderMinutes(): number {
  const raw = safeGet(KEYS.REMINDER_MINUTES);
  const parsed = raw ? Number.parseInt(raw, 10) : NaN;
  if (!Number.isInteger(parsed) || parsed < 1 || parsed > 120) {
    return 15;
  }
  return parsed;
}

export function setCachedReminderMinutes(minutes: number): void {
  const clamped = Math.min(120, Math.max(1, Math.round(minutes)));
  safeSet(KEYS.REMINDER_MINUTES, String(clamped));
}

export function getCachedIshaBedtimeEnabled(): boolean {
  const raw = safeGet(KEYS.ISHA_BEDTIME_ENABLED);
  if (raw === '0') return false;
  if (raw === '1') return true;
  return true;
}

export function setCachedIshaBedtimeEnabled(enabled: boolean): void {
  safeSet(KEYS.ISHA_BEDTIME_ENABLED, enabled ? '1' : '0');
}

export function getCachedIshaBedtime(): string {
  const raw = safeGet(KEYS.ISHA_BEDTIME)?.trim() ?? '';
  return /^([01]\d|2[0-3]):([0-5]\d)$/.test(raw) ? raw : '22:00';
}

export function setCachedIshaBedtime(hhmm: string): void {
  const clean = hhmm.trim();
  safeSet(KEYS.ISHA_BEDTIME, /^([01]\d|2[0-3]):([0-5]\d)$/.test(clean) ? clean : '22:00');
}

export function getForegroundNotifiedKeys(): string[] {
  const raw = safeGet(KEYS.FOREGROUND_NOTIFIED_KEYS);
  if (!raw) return [];
  try {
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed.filter((v): v is string => typeof v === 'string') : [];
  } catch {
    return [];
  }
}

export function markForegroundNotifiedKey(key: string): void {
  const current = getForegroundNotifiedKeys();
  if (current.includes(key)) return;
  const next = [...current.slice(-39), key];
  safeSet(KEYS.FOREGROUND_NOTIFIED_KEYS, JSON.stringify(next));
}

interface CacheEnvelope<T> {
  savedAt: number;
  data: T;
}

export function cacheGet<T>(cacheKey: string): T | null {
  const raw = safeGet(`${KEYS.CACHE_PREFIX}${cacheKey}`);
  if (!raw) return null;
  try {
    const parsed = JSON.parse(raw) as CacheEnvelope<T>;
    return parsed?.data ?? null;
  } catch {
    return null;
  }
}

export function cacheSet<T>(cacheKey: string, data: T): void {
  try {
    const envelope: CacheEnvelope<T> = {
      savedAt: Date.now(),
      data,
    };
    safeSet(`${KEYS.CACHE_PREFIX}${cacheKey}`, JSON.stringify(envelope));
  } catch {
    // Ignore cache serialization errors
  }
}

export function clearOfflineCache(): void {
  try {
    if (typeof localStorage === 'undefined') return;
    const keysToRemove: string[] = [];
    for (let i = 0; i < localStorage.length; i += 1) {
      const k = localStorage.key(i);
      if (k && (k.startsWith(KEYS.CACHE_PREFIX) || k.startsWith(KEYS.LEGACY_CACHE_PREFIX))) {
        keysToRemove.push(k);
      }
    }
    for (const k of keysToRemove) {
      localStorage.removeItem(k);
    }
  } catch {
    // Non-fatal
  }
}

/**
 * Matches Android `SessionStore.clearAuth()`:
 * Clears auth tokens, active group, and user offline cache while PRESERVING
 * `pending_invite`, `theme_mode`, and `time_format_mode`.
 */
export function clearAuthStorage(): void {
  clearAuthTokens();
  setActiveGroupId(null);
  setDeviceRemindersEnabled(false);
  safeSet(KEYS.ISHA_BEDTIME_ENABLED, null);
  safeSet(KEYS.ISHA_BEDTIME, null);
  setPersonalTrackingOptIn(false);
  safeSet(KEYS.FOREGROUND_NOTIFIED_KEYS, null);
  clearOfflineCache();
}
