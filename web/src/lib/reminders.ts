import {
  PRAYER_LABELS,
  PRAYER_NAMES,
  type DailyScheduleResponse,
  type PrayerName,
  type PushSubscriptionPayload,
} from '../types/api';
import type { PlatformInfo } from './platform';
import {
  formatHourMinute,
  formatTimeInTimezone,
  parseYyyyMmDd,
  shiftDate,
  zonedLocalToUtcMs,
} from './prayerTime';

export const DEFAULT_REMINDER_MINUTES = 15;
export const MIN_REMINDER_MINUTES = 1;
export const MAX_REMINDER_MINUTES = 120;
export const REMINDER_PRESET_MINUTES = [5, 10, 15, 30, 45, 60] as const;
export const DEFAULT_ISHA_BEDTIME = '22:00';
export const DEFAULT_ISHA_BEDTIME_ENABLED = true;
export const ISHA_BEDTIME_PRESETS = [
  '21:00',
  '21:30',
  '22:00',
  '22:30',
  '23:00',
  '00:00',
] as const;
export const NOTIFICATION_ACTION_PRAYED_NOW = 'prayed_now';
export const NOTIFICATION_ACTION_EARLIER_TIME = 'earlier_time';

const BEDTIME_HHMM_RE = /^([01]\d|2[0-3]):([0-5]\d)$/;
const PRAYER_DATE_RE = /^\d{4}-\d{2}-\d{2}$/;

export function parseBedtimeHHMM(
  raw: string | null | undefined
): { hour: number; minute: number } | null {
  if (typeof raw !== 'string') return null;
  const match = BEDTIME_HHMM_RE.exec(raw.trim());
  if (!match) return null;
  return {
    hour: Number.parseInt(match[1], 10),
    minute: Number.parseInt(match[2], 10),
  };
}

export function isValidBedtimeHHMM(raw: string): boolean {
  return parseBedtimeHHMM(raw) !== null;
}

export function normalizeBedtimeHHMM(raw: string | null | undefined): string {
  const parsed = parseBedtimeHHMM(raw);
  if (!parsed) return DEFAULT_ISHA_BEDTIME;
  return `${String(parsed.hour).padStart(2, '0')}:${String(parsed.minute).padStart(2, '0')}`;
}

export function formatBedtimeLabel(hhmm: string, use24Hour: boolean): string {
  const parsed = parseBedtimeHHMM(hhmm);
  if (!parsed) return hhmm;
  return formatHourMinute(parsed.hour, parsed.minute, use24Hour);
}

/**
 * Resolves a local Isha bedtime ("HH:MM") anchored to `prayerDate` ("YYYY-MM-DD") in `timezone`:
 * - `hour >= 12` anchors on `prayerDate` (e.g. 22:00 that evening)
 * - `hour < 12` anchors on `prayerDate + 1 day` (e.g. 00:30 or 01:00 after midnight)
 */
export function resolveIshaBedtimeMs(
  prayerDate: string,
  timezone: string,
  bedtimeHHMM: string
): number | null {
  const trimmedDate = prayerDate.trim();
  if (!PRAYER_DATE_RE.test(trimmedDate)) return null;
  const dateParts = parseYyyyMmDd(trimmedDate);
  const checkDate = new Date(Date.UTC(dateParts.year, dateParts.month - 1, dateParts.day));
  if (
    checkDate.getUTCFullYear() !== dateParts.year ||
    checkDate.getUTCMonth() + 1 !== dateParts.month ||
    checkDate.getUTCDate() !== dateParts.day
  ) {
    return null;
  }

  const parsedTime = parseBedtimeHHMM(bedtimeHHMM);
  if (!parsedTime) return null;

  const targetDateStr = parsedTime.hour >= 12 ? trimmedDate : shiftDate(trimmedDate, 1);
  const targetParts = parseYyyyMmDd(targetDateStr);
  return zonedLocalToUtcMs(
    targetParts.year,
    targetParts.month,
    targetParts.day,
    parsedTime.hour,
    parsedTime.minute,
    0,
    timezone
  );
}

export function formatPersonalIshaBedtimeCopy(params: {
  bedtimeHHMM: string;
  windowEndIso: string;
  timezone: string;
  use24Hour: boolean;
}): { title: string; body: string } | null {
  if (!isValidBedtimeHHMM(params.bedtimeHHMM)) return null;
  const bedtimeFormatted = formatBedtimeLabel(params.bedtimeHHMM, params.use24Hour);
  const endFormatted = formatTimeInTimezone(
    params.windowEndIso,
    params.timezone,
    params.use24Hour
  );
  if (!endFormatted || endFormatted === params.windowEndIso) return null;
  return {
    title: `Isha before bedtime (${bedtimeFormatted})`,
    body: `Bedtime is at ${bedtimeFormatted} (Isha ends at ${endFormatted}). Pray and log it before bed.`,
  };
}

export function formatSpectatorIshaBedtimeBody(params: {
  bedtimeHHMM: string;
  windowEndIso: string;
  timezone: string;
  use24Hour: boolean;
  groupName?: string | null;
}): string | null {
  if (!isValidBedtimeHHMM(params.bedtimeHHMM)) return null;
  const bedtimeFormatted = formatBedtimeLabel(params.bedtimeHHMM, params.use24Hour);
  const endFormatted = formatTimeInTimezone(
    params.windowEndIso,
    params.timezone,
    params.use24Hour
  );
  if (!endFormatted || endFormatted === params.windowEndIso) return null;
  const prefix = params.groupName?.trim() ? `${params.groupName.trim()} · ` : '';
  return `${prefix}Bedtime at ${bedtimeFormatted} (Isha ends at ${endFormatted}).`;
}

export type NotificationActionType =
  | typeof NOTIFICATION_ACTION_PRAYED_NOW
  | typeof NOTIFICATION_ACTION_EARLIER_TIME;

export interface ParsedReminderNotificationAction {
  prayerDate: string | null;
  prayer: PrayerName | null;
  action: NotificationActionType | null;
}

export function buildReminderNotificationTag(prayerDate: string, prayer: PrayerName): string {
  return `salawat-reminder-${prayerDate}-${prayer}`;
}

export function formatSpectatorParticipantNames(names: readonly string[]): string {
  const clean = names.map((n) => n.trim()).filter((n) => n.length > 0);
  if (clean.length === 0) return 'A participant';
  if (clean.length === 1) return clean[0];
  if (clean.length === 2) return `${clean[0]} & ${clean[1]}`;
  const others = clean.length - 2;
  const suffix = others === 1 ? 'other' : 'others';
  return `${clean[0]}, ${clean[1]} & ${others} ${suffix}`;
}

export function formatSpectatorAlertTitle(
  names: readonly string[],
  prayer: PrayerName
): string {
  const clean = names.map((n) => n.trim()).filter((n) => n.length > 0);
  const verb = clean.length <= 1 ? "hasn't" : "haven't";
  return `${formatSpectatorParticipantNames(clean)} ${verb} prayed ${PRAYER_LABELS[prayer]}`;
}

export function buildSpectatorAlertUrl(groupId: string): string {
  const search = new URLSearchParams();
  search.set('tab', 'leaderboard');
  if (groupId.trim()) {
    search.set('group', groupId.trim());
  }
  return `/?${search.toString()}`;
}

export function buildReminderActionUrl(params: {
  prayerDate?: string | null;
  prayer?: PrayerName | null;
  action?: NotificationActionType | null;
}): string {
  const search = new URLSearchParams();
  search.set('tab', 'today');
  if (params.prayerDate) search.set('date', params.prayerDate);
  if (params.prayer) search.set('prayer', params.prayer);
  if (params.action) search.set('action', params.action);
  return `/?${search.toString()}`;
}

export function parsePrayerNameParam(raw: string | null | undefined): PrayerName | null {
  const clean = raw?.trim().toLowerCase();
  if (!clean) return null;
  return (PRAYER_NAMES as readonly string[]).includes(clean) ? (clean as PrayerName) : null;
}

export function parseReminderNotificationQuery(
  search: URLSearchParams
): ParsedReminderNotificationAction {
  const rawDate = search.get('date')?.trim() || null;
  const prayerDate = rawDate && /^\d{4}-\d{2}-\d{2}$/.test(rawDate) ? rawDate : null;
  const prayer = parsePrayerNameParam(search.get('prayer'));
  const rawAction = search.get('action')?.trim().toLowerCase();
  const action: NotificationActionType | null =
    rawAction === NOTIFICATION_ACTION_PRAYED_NOW || rawAction === NOTIFICATION_ACTION_EARLIER_TIME
      ? rawAction
      : null;

  return { prayerDate, prayer, action };
}

const MIN_REMAINING_MS_TO_NOTIFY = 10_000;

export type BrowserNotificationPermission = NotificationPermission | 'unsupported';

export interface NotificationCapabilities {
  notificationSupported: boolean;
  pushSupported: boolean;
  needsIOSHomeScreenInstall: boolean;
  isSecureContext: boolean;
  permission: BrowserNotificationPermission;
}

export interface DueForegroundReminder {
  key: string;
  prayerDate: string;
  prayer: PrayerName;
  remainingMinutes: number;
  title: string;
  body: string;
  tag: string;
  url: string;
  usedBedtime?: boolean;
  bedtimeHHMM?: string | null;
}

export interface ComputePrayerReminderTriggerParams {
  prayer: PrayerName;
  prayerDate: string;
  windowStartIso: string;
  windowEndIso: string;
  timezone: string;
  minutesBeforeEnd: number;
  ishaBedtimeEnabled?: boolean;
  ishaBedtime?: string;
}

export interface ComputedPrayerReminderTrigger {
  triggerMs: number;
  usedBedtime: boolean;
  bedtimeHHMM: string | null;
}

export function clampReminderMinutes(value: number): number {
  if (!Number.isFinite(value)) return DEFAULT_REMINDER_MINUTES;
  return Math.min(MAX_REMINDER_MINUTES, Math.max(MIN_REMINDER_MINUTES, Math.round(value)));
}

export function validateReminderMinutes(value: number): string | null {
  if (!Number.isInteger(value)) {
    return 'Please enter a whole number of minutes.';
  }
  if (value < MIN_REMINDER_MINUTES || value > MAX_REMINDER_MINUTES) {
    return `Enter a value between ${MIN_REMINDER_MINUTES} and ${MAX_REMINDER_MINUTES} minutes.`;
  }
  return null;
}

export function urlBase64ToUint8Array(base64Url: string): Uint8Array<ArrayBuffer> {
  const normalized = base64Url.trim().replace(/-/g, '+').replace(/_/g, '/');
  const padding = '='.repeat((4 - (normalized.length % 4)) % 4);
  const raw = atob(normalized + padding);
  const buffer = new ArrayBuffer(raw.length);
  const output = new Uint8Array(buffer);
  for (let i = 0; i < raw.length; i += 1) {
    output[i] = raw.charCodeAt(i);
  }
  return output;
}

export function arrayBufferToBase64Url(buffer: ArrayBuffer): string {
  const bytes = new Uint8Array(buffer);
  let binary = '';
  for (let i = 0; i < bytes.length; i += 1) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '');
}

/**
 * Computes the UTC epoch ms when a prayer-end reminder should trigger:
 * `max(windowStart, windowEnd - minutesBeforeEnd * 60_000)`.
 */
export function computeReminderTriggerMs(
  windowStartIso: string,
  windowEndIso: string,
  minutesBeforeEnd: number
): number | null {
  const startMs = Date.parse(windowStartIso);
  const endMs = Date.parse(windowEndIso);
  if (Number.isNaN(startMs) || Number.isNaN(endMs) || endMs <= startMs) {
    return null;
  }
  const mins = clampReminderMinutes(minutesBeforeEnd);
  return Math.max(startMs, endMs - mins * 60_000);
}

/**
 * Computes the bedtime-aware UTC epoch ms when a prayer reminder should trigger.
 * - For Isha with `ishaBedtimeEnabled`: uses `bedtimeMs` as effective deadline when earlier than `windowEnd`,
 *   otherwise falls back to `windowEnd` (Fajr).
 * - Clamps trigger time to `max(windowStart, effectiveDeadline - clampedLead * 60_000)`.
 * - Countdown & expiry always continue to run until actual `windowEnd` (Fajr).
 */
export function computePrayerReminderTriggerMs(
  params: ComputePrayerReminderTriggerParams
): ComputedPrayerReminderTrigger | null {
  const startMs = Date.parse(params.windowStartIso);
  const endMs = Date.parse(params.windowEndIso);
  if (Number.isNaN(startMs) || Number.isNaN(endMs) || endMs <= startMs) {
    return null;
  }

  const clampedLead = clampReminderMinutes(params.minutesBeforeEnd);
  const bedtimeEnabled = params.ishaBedtimeEnabled ?? DEFAULT_ISHA_BEDTIME_ENABLED;
  const rawBedtime = params.ishaBedtime ?? DEFAULT_ISHA_BEDTIME;

  let effectiveDeadline = endMs;
  let usedBedtime = false;
  let bedtimeHHMM: string | null = null;

  if (params.prayer === 'isha' && bedtimeEnabled) {
    const parsed = parseBedtimeHHMM(rawBedtime);
    const bedtimeMs = parsed
      ? resolveIshaBedtimeMs(params.prayerDate, params.timezone, rawBedtime)
      : null;
    if (parsed && bedtimeMs !== null && bedtimeMs < endMs) {
      effectiveDeadline = bedtimeMs;
      usedBedtime = true;
      bedtimeHHMM = `${String(parsed.hour).padStart(2, '0')}:${String(parsed.minute).padStart(2, '0')}`;
    }
  }

  const triggerMs = Math.max(startMs, effectiveDeadline - clampedLead * 60_000);
  return {
    triggerMs,
    usedBedtime,
    bedtimeHHMM,
  };
}

/**
 * Pure helper evaluating which unlogged prayers in a schedule are currently due
 * for a foreground browser notification (used as fallback when Web Push is not active).
 */
export function findDueForegroundReminders(
  schedule: DailyScheduleResponse,
  minutesBeforeEnd: number,
  nowMs: number,
  alreadyNotifiedKeys: ReadonlySet<string>,
  use24Hour = true,
  ishaBedtimeEnabled = DEFAULT_ISHA_BEDTIME_ENABLED,
  ishaBedtime = DEFAULT_ISHA_BEDTIME
): DueForegroundReminder[] {
  if (!schedule.location_configured || !schedule.timezone) {
    return [];
  }

  const due: DueForegroundReminder[] = [];

  for (const item of schedule.prayers) {
    if (item.log !== null) continue;

    const endMs = Date.parse(item.window_end);
    const computed = computePrayerReminderTriggerMs({
      prayer: item.prayer,
      prayerDate: schedule.date,
      windowStartIso: item.window_start,
      windowEndIso: item.window_end,
      timezone: schedule.timezone,
      minutesBeforeEnd,
      ishaBedtimeEnabled,
      ishaBedtime,
    });
    if (computed === null || Number.isNaN(endMs)) continue;

    const remainingMs = endMs - nowMs;
    if (nowMs < computed.triggerMs || remainingMs < MIN_REMAINING_MS_TO_NOTIFY) {
      continue;
    }

    const key = `${schedule.date}:${item.prayer}`;
    if (alreadyNotifiedKeys.has(key)) continue;

    const remainingMinutes = Math.max(1, Math.ceil(remainingMs / 60_000));
    const prayerLabel = PRAYER_LABELS[item.prayer];
    const endFormatted = formatTimeInTimezone(item.window_end, schedule.timezone, use24Hour);

    let title = `${prayerLabel} ends in ${remainingMinutes} min`;
    let body = `${prayerLabel} window ends at ${endFormatted}. Pray and log it before time runs out.`;

    if (computed.usedBedtime && computed.bedtimeHHMM) {
      const bedtimeCopy = formatPersonalIshaBedtimeCopy({
        bedtimeHHMM: computed.bedtimeHHMM,
        windowEndIso: item.window_end,
        timezone: schedule.timezone,
        use24Hour,
      });
      if (bedtimeCopy) {
        title = bedtimeCopy.title;
        body = bedtimeCopy.body;
      }
    }

    due.push({
      key,
      prayerDate: schedule.date,
      prayer: item.prayer,
      remainingMinutes,
      title,
      body,
      tag: buildReminderNotificationTag(schedule.date, item.prayer),
      url: buildReminderActionUrl({ prayerDate: schedule.date }),
      usedBedtime: computed.usedBedtime,
      bedtimeHHMM: computed.bedtimeHHMM,
    });
  }

  return due;
}

export function getBrowserNotificationPermission(): BrowserNotificationPermission {
  if (typeof window === 'undefined' || typeof Notification === 'undefined') {
    return 'unsupported';
  }
  return Notification.permission;
}

export function getNotificationCapabilities(
  platform: PlatformInfo,
  env?: {
    hasNotification?: boolean;
    hasServiceWorker?: boolean;
    hasPushManager?: boolean;
    isSecureContext?: boolean;
    permission?: BrowserNotificationPermission;
  }
): NotificationCapabilities {
  const hasNotification =
    env?.hasNotification ?? (typeof window !== 'undefined' && typeof Notification !== 'undefined');
  const hasServiceWorker =
    env?.hasServiceWorker ?? (typeof navigator !== 'undefined' && 'serviceWorker' in navigator);
  const hasPushManager =
    env?.hasPushManager ?? (typeof window !== 'undefined' && 'PushManager' in window);
  const isSecureContext =
    env?.isSecureContext ?? (typeof window !== 'undefined' ? window.isSecureContext : false);

  const needsIOSHomeScreenInstall = platform.isIOS && !platform.isStandalone;
  const notificationSupported = hasNotification && isSecureContext;
  const pushSupported =
    notificationSupported && hasServiceWorker && hasPushManager && !needsIOSHomeScreenInstall;
  const permission: BrowserNotificationPermission =
    env?.permission ?? (notificationSupported ? getBrowserNotificationPermission() : 'unsupported');

  return {
    notificationSupported,
    pushSupported,
    needsIOSHomeScreenInstall,
    isSecureContext,
    permission,
  };
}

export async function requestBrowserNotificationPermission(): Promise<BrowserNotificationPermission> {
  if (typeof window === 'undefined' || typeof Notification === 'undefined') {
    return 'unsupported';
  }
  try {
    return await Notification.requestPermission();
  } catch {
    return Notification.permission;
  }
}

async function getActiveServiceWorkerRegistration(): Promise<ServiceWorkerRegistration | null> {
  if (typeof navigator === 'undefined' || !('serviceWorker' in navigator)) {
    return null;
  }
  try {
    const reg = await navigator.serviceWorker.getRegistration();
    if (!reg) return null;
    if (reg.active) return reg;
    // Wait briefly if the service worker is still activating
    const ready = await Promise.race([
      navigator.serviceWorker.ready,
      new Promise<null>((resolve) => window.setTimeout(() => resolve(null), 2500)),
    ]);
    return ready;
  } catch {
    return null;
  }
}

export function serializePushSubscription(
  sub: PushSubscription
): PushSubscriptionPayload | null {
  const p256dhBuf = sub.getKey('p256dh');
  const authBuf = sub.getKey('auth');
  if (!p256dhBuf || !authBuf) {
    return null;
  }
  return {
    endpoint: sub.endpoint,
    keys: {
      p256dh: arrayBufferToBase64Url(p256dhBuf),
      auth: arrayBufferToBase64Url(authBuf),
    },
    user_agent: typeof navigator !== 'undefined' ? navigator.userAgent : undefined,
  };
}

export async function getCurrentPushSubscription(): Promise<PushSubscription | null> {
  if (typeof window === 'undefined' || !('PushManager' in window)) {
    return null;
  }
  const reg = await getActiveServiceWorkerRegistration();
  if (!reg || !reg.pushManager) return null;
  try {
    return await reg.pushManager.getSubscription();
  } catch {
    return null;
  }
}

export async function subscribeBrowserPush(
  vapidPublicKey: string
): Promise<PushSubscriptionPayload | null> {
  if (typeof window === 'undefined' || !('PushManager' in window)) {
    return null;
  }
  const reg = await getActiveServiceWorkerRegistration();
  if (!reg || !reg.pushManager) {
    return null;
  }

  let subscription = await reg.pushManager.getSubscription();
  const desiredKey = urlBase64ToUint8Array(vapidPublicKey);

  // If the server VAPID key rotated, recreate the subscription so it matches the new key
  if (subscription?.options?.applicationServerKey) {
    const existing = new Uint8Array(subscription.options.applicationServerKey);
    const keyMatches =
      existing.length === desiredKey.length &&
      existing.every((b, idx) => b === desiredKey[idx]);
    if (!keyMatches) {
      await subscription.unsubscribe().catch(() => {});
      subscription = null;
    }
  }

  if (!subscription) {
    subscription = await reg.pushManager.subscribe({
      userVisibleOnly: true,
      applicationServerKey: desiredKey,
    });
  }

  return serializePushSubscription(subscription);
}

export async function unsubscribeBrowserPush(): Promise<string | null> {
  const sub = await getCurrentPushSubscription();
  if (!sub) return null;
  const endpoint = sub.endpoint;
  try {
    await sub.unsubscribe();
  } catch {
    // Still return endpoint so the server can delete it
  }
  return endpoint;
}

export async function showLocalBrowserNotification(
  title: string,
  body: string,
  tag: string,
  url = '/?tab=today',
  prayerContext?: {
    prayerDate: string;
    prayer: PrayerName;
  },
  extraData?: {
    kind?: string;
    groupId?: string | null;
  }
): Promise<boolean> {
  if (typeof window === 'undefined' || typeof Notification === 'undefined') {
    return false;
  }
  if (Notification.permission !== 'granted') {
    return false;
  }

  const reg = await getActiveServiceWorkerRegistration();
  if (reg && typeof reg.showNotification === 'function') {
    try {
      const options: NotificationOptions & {
        actions?: Array<{ action: string; title: string }>;
      } = {
        body,
        icon: '/icons/icon-192.png',
        badge: '/icons/icon-192.png',
        tag,
        data: {
          url,
          kind: extraData?.kind ?? null,
          groupId: extraData?.groupId ?? null,
          prayerDate: prayerContext?.prayerDate ?? null,
          prayer: prayerContext?.prayer ?? null,
        },
        ...(prayerContext
          ? {
              actions: [
                { action: NOTIFICATION_ACTION_PRAYED_NOW, title: 'Prayed Now' },
                { action: NOTIFICATION_ACTION_EARLIER_TIME, title: 'Earlier Time' },
              ],
            }
          : {}),
      };
      await reg.showNotification(title, options);
      return true;
    } catch {
      // Fall back to direct Notification constructor below
    }
  }

  try {
    const n = new Notification(title, {
      body,
      icon: '/icons/icon-192.png',
      tag,
    });
    n.onclick = () => {
      window.focus();
      n.close();
    };
    return true;
  } catch {
    return false;
  }
}

type NotificationClosingRegistration = {
  getNotifications?: (filter?: { tag?: string }) => Promise<Array<{ tag?: string; close(): void }>>;
};

export async function dismissPrayerReminderNotification(
  prayerDate: string,
  prayer: PrayerName,
  registrationOverride?: NotificationClosingRegistration | null
): Promise<number> {
  const tag = buildReminderNotificationTag(prayerDate, prayer);
  const reg: NotificationClosingRegistration | null =
    registrationOverride !== undefined
      ? registrationOverride
      : await getActiveServiceWorkerRegistration();
  if (!reg || typeof reg.getNotifications !== 'function') {
    return 0;
  }
  try {
    const notifications = await reg.getNotifications({ tag });
    let closed = 0;
    for (const notification of notifications) {
      notification.close();
      closed += 1;
    }
    return closed;
  } catch {
    return 0;
  }
}

export async function dismissLoggedPrayerReminderNotifications(
  prayerDate: string,
  loggedPrayers: readonly PrayerName[],
  registrationOverride?: NotificationClosingRegistration | null
): Promise<number> {
  if (loggedPrayers.length === 0) return 0;
  const reg: NotificationClosingRegistration | null =
    registrationOverride !== undefined
      ? registrationOverride
      : await getActiveServiceWorkerRegistration();
  if (!reg || typeof reg.getNotifications !== 'function') {
    return 0;
  }
  const targetTags = new Set(
    loggedPrayers.map((prayer) => buildReminderNotificationTag(prayerDate, prayer))
  );
  try {
    const notifications = await reg.getNotifications();
    let closed = 0;
    for (const notification of notifications) {
      if (notification.tag && targetTags.has(notification.tag)) {
        notification.close();
        closed += 1;
      }
    }
    return closed;
  } catch {
    return 0;
  }
}
