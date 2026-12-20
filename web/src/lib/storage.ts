import type { ThemeMode } from '../types/api';

const KEYS = {
  AUTH_TOKEN: 'salawat_auth_token',
  ACTIVE_GROUP_ID: 'salawat_active_group_id',
  PENDING_INVITE: 'salawat_pending_invite',
  THEME_MODE: 'salawat_theme_mode',
  INSTALL_DISMISSED: 'salawat_install_banner_dismissed',
  DEVICE_REMINDERS_ENABLED: 'salawat_device_reminders_enabled',
  REMINDER_MINUTES: 'salawat_reminder_minutes_before_end',
  FOREGROUND_NOTIFIED_KEYS: 'salawat_foreground_notified_keys',
  CACHE_PREFIX: 'salawat_cache_v2:',
  LEGACY_CACHE_PREFIX: 'salawat_cache_v1:',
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

export function getAuthToken(): string | null {
  return safeGet(KEYS.AUTH_TOKEN);
}

export function setAuthToken(token: string | null): void {
  safeSet(KEYS.AUTH_TOKEN, token);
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

export function isInstallBannerDismissed(): boolean {
  return safeGet(KEYS.INSTALL_DISMISSED) === '1';
}

export function setInstallBannerDismissed(dismissed: boolean): void {
  safeSet(KEYS.INSTALL_DISMISSED, dismissed ? '1' : null);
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
 * Clears auth token, active group, and user offline cache while PRESERVING
 * `pending_invite` and `theme_mode`.
 */
export function clearAuthStorage(): void {
  setAuthToken(null);
  setActiveGroupId(null);
  setDeviceRemindersEnabled(false);
  safeSet(KEYS.FOREGROUND_NOTIFIED_KEYS, null);
  clearOfflineCache();
}
