import type {
  GroupPrayerLogItem,
  GroupPrayerLogsSort,
  PrayerLogTimingStatus,
  PrayerScoringRule,
} from '../types/api';
import {
  formatDateHeading,
  formatTimeInTimezone,
  getTodayInTimezone,
  shiftDate,
} from './prayerTime';

export function isValidTimezone(zone: string | null | undefined): zone is string {
  const candidate = zone?.trim();
  if (!candidate) return false;
  try {
    new Intl.DateTimeFormat('en-US', { timeZone: candidate }).format(new Date(0));
    return true;
  } catch {
    return false;
  }
}

export function resolveValidTimezone(...candidates: Array<string | null | undefined>): string {
  for (const candidate of candidates) {
    if (isValidTimezone(candidate)) {
      return candidate.trim();
    }
  }
  return 'UTC';
}

export function formatMinutesDuration(minutes: number): string {
  const safe = Math.max(0, Math.round(minutes));
  const hours = Math.floor(safe / 60);
  const mins = safe % 60;
  if (hours > 0 && mins > 0) return `${hours}h ${mins}m`;
  if (hours > 0) return `${hours}h`;
  return `${mins}m`;
}

export function formatElapsedMinutes(elapsedMinutes: number): string {
  if (!Number.isFinite(elapsedMinutes) || elapsedMinutes <= 0) {
    return 'at start';
  }
  return `+${formatMinutesDuration(elapsedMinutes)}`;
}

export function formatShortTimezoneLabel(timezone: string | null | undefined): string {
  const clean = timezone?.trim();
  if (!clean) return '';
  const segments = clean.split('/').filter(Boolean);
  const last = segments[segments.length - 1] ?? clean;
  return last.replace(/_/g, ' ');
}

export function isDifferentTimezone(
  memberTimezone: string | null | undefined,
  viewerTimezone: string | null | undefined
): boolean {
  const m = memberTimezone?.trim();
  const v = viewerTimezone?.trim();
  if (!m || !v) return false;
  return m.toLowerCase() !== v.toLowerCase();
}

export function getIsoDateInTimezone(iso: string, timezone: string): string | null {
  const ms = Date.parse(iso);
  if (Number.isNaN(ms)) return null;
  return getTodayInTimezone(resolveValidTimezone(timezone), new Date(ms));
}

export function formatShortDateInTimezone(iso: string, timezone: string): string {
  const ms = Date.parse(iso);
  if (Number.isNaN(ms)) return iso;
  return new Intl.DateTimeFormat('en-US', {
    timeZone: resolveValidTimezone(timezone),
    month: 'short',
    day: 'numeric',
  }).format(new Date(ms));
}

export function formatShortCalendarDate(yyyyMmDd: string): string {
  const [y, m, d] = yyyyMmDd.split('-').map(Number);
  if (!y || !m || !d) return yyyyMmDd;
  const dt = new Date(Date.UTC(y, m - 1, d, 12, 0, 0));
  return new Intl.DateTimeFormat('en-US', {
    timeZone: 'UTC',
    month: 'short',
    day: 'numeric',
  }).format(dt);
}

export function formatRelativeLoggedAt(
  loggedAtIso: string,
  nowMs: number = Date.now(),
  timezone?: string
): string {
  const loggedMs = Date.parse(loggedAtIso);
  if (Number.isNaN(loggedMs)) return loggedAtIso;
  const diffSec = Math.floor((nowMs - loggedMs) / 1000);
  if (diffSec < 60) return 'just now';
  const diffMin = Math.floor(diffSec / 60);
  if (diffMin < 60) return `${diffMin}m ago`;
  const diffHr = Math.floor(diffMin / 60);
  if (diffHr < 24) return `${diffHr}h ago`;
  const diffDays = Math.floor(diffHr / 24);
  if (diffDays === 1) return 'Yesterday';
  if (diffDays < 7) return `${diffDays}d ago`;
  return formatShortDateInTimezone(loggedAtIso, timezone || 'UTC');
}

export function formatLogDayHeading(
  isoDate: string,
  viewerTimezone: string,
  now: Date = new Date()
): string {
  const base = formatDateHeading(isoDate);
  const today = getTodayInTimezone(resolveValidTimezone(viewerTimezone), now);
  if (isoDate === today) {
    return `Today · ${base}`;
  }
  const yesterday = shiftDate(today, -1);
  if (isoDate === yesterday) {
    return `Yesterday · ${base}`;
  }
  return base;
}

export interface TimingStatusMeta {
  label: string;
  badgeClass: 'badge-primary' | 'badge-late' | 'badge-later-day';
  timeClass: 'log-time-ontime' | 'log-time-late' | 'log-time-laterday';
  pinClass: 'log-pin-ontime' | 'log-pin-late' | 'log-pin-laterday';
}

export function getTimingStatusMeta(status: PrayerLogTimingStatus): TimingStatusMeta {
  switch (status) {
    case 'on_time':
      return {
        label: 'On Time',
        badgeClass: 'badge-primary',
        timeClass: 'log-time-ontime',
        pinClass: 'log-pin-ontime',
      };
    case 'late':
      return {
        label: 'Late',
        badgeClass: 'badge-late',
        timeClass: 'log-time-late',
        pinClass: 'log-pin-late',
      };
    case 'later_day':
      return {
        label: 'Later Day',
        badgeClass: 'badge-later-day',
        timeClass: 'log-time-laterday',
        pinClass: 'log-pin-laterday',
      };
  }
}

export function formatCompactMatrixTime(
  item: Pick<GroupPrayerLogItem, 'prayer_date' | 'prayed_at' | 'timing_status' | 'member_timezone'>,
  fallbackTimezone: string,
  use24Hour: boolean
): string {
  const tz = resolveValidTimezone(item.member_timezone, fallbackTimezone);
  if (item.timing_status === 'later_day') {
    const prayedDateLocal = getIsoDateInTimezone(item.prayed_at, tz);
    if (prayedDateLocal && prayedDateLocal === shiftDate(item.prayer_date, 1)) {
      return 'Next day';
    }
    if (prayedDateLocal && prayedDateLocal !== item.prayer_date) {
      return formatShortCalendarDate(prayedDateLocal);
    }
    return 'Next day';
  }
  const formatted = formatTimeInTimezone(item.prayed_at, tz, use24Hour);
  if (use24Hour) {
    return formatted;
  }
  return formatted.replace(' AM', 'a').replace(' PM', 'p');
}

export function formatPrayedTimingLine(
  item: Pick<
    GroupPrayerLogItem,
    | 'prayer_date'
    | 'prayed_at'
    | 'timing_status'
    | 'elapsed_minutes'
    | 'minutes_late'
    | 'member_timezone'
  >,
  fallbackTimezone: string,
  use24Hour: boolean
): string {
  const tz = resolveValidTimezone(item.member_timezone, fallbackTimezone);
  const timeStr = formatTimeInTimezone(item.prayed_at, tz, use24Hour);

  if (item.timing_status === 'on_time') {
    return `${timeStr} · ${formatElapsedMinutes(item.elapsed_minutes)}`;
  }

  if (item.timing_status === 'late') {
    if (item.minutes_late !== null && item.minutes_late > 0) {
      return `${timeStr} · +${formatMinutesDuration(item.minutes_late)} late`;
    }
    return `${timeStr} · late`;
  }

  const prayedDateLocal = getIsoDateInTimezone(item.prayed_at, tz);
  if (prayedDateLocal && prayedDateLocal !== item.prayer_date) {
    return `Made up ${formatShortDateInTimezone(item.prayed_at, tz)} · ${timeStr}`;
  }
  return `Made up later · ${timeStr}`;
}

export function formatTimestampWithOptionalDate(
  iso: string,
  timezone: string,
  referenceDate: string,
  use24Hour: boolean
): string {
  const tz = resolveValidTimezone(timezone);
  const timeStr = formatTimeInTimezone(iso, tz, use24Hour);
  const localDate = getIsoDateInTimezone(iso, tz);
  if (localDate && localDate !== referenceDate) {
    return `${formatShortDateInTimezone(iso, tz)} · ${timeStr}`;
  }
  return timeStr;
}

export interface WindowBarMetrics {
  windowMinutes: number;
  graceMinutes: number | null;
  gracePercent: number;
  pinPercent: number;
}

export function computeWindowBarMetrics(
  item: Pick<
    GroupPrayerLogItem,
    'window_start' | 'window_end' | 'prayed_at' | 'timing_status' | 'in_grace_period'
  >,
  rule?: PrayerScoringRule | null
): WindowBarMetrics {
  const startMs = Date.parse(item.window_start);
  const endMs = Date.parse(item.window_end);
  const prayedMs = Date.parse(item.prayed_at);

  const windowMs =
    !Number.isNaN(startMs) && !Number.isNaN(endMs) && endMs > startMs ? endMs - startMs : 60 * 60000;
  const windowMinutes = Math.max(1, Math.round(windowMs / 60000));

  const supportsGrace =
    rule != null &&
    (rule.curve.type === 'linear' || rule.curve.type === 'power') &&
    rule.grace_minutes > 0;
  const graceMinutes = supportsGrace ? rule.grace_minutes : null;

  let gracePercent = 0;
  if (graceMinutes !== null) {
    gracePercent = Math.min(100, Math.max(6, Math.round((graceMinutes / windowMinutes) * 100)));
  } else if (item.in_grace_period) {
    gracePercent = 18;
  }

  let pinPercent = 99;
  if (item.timing_status === 'on_time' && !Number.isNaN(startMs) && !Number.isNaN(prayedMs)) {
    const ratio = (prayedMs - startMs) / windowMs;
    pinPercent = Math.min(97, Math.max(3, Math.round(ratio * 100)));
  }

  return {
    windowMinutes,
    graceMinutes,
    gracePercent,
    pinPercent,
  };
}

export interface PrayerLogDayGroup {
  date: string;
  items: GroupPrayerLogItem[];
  perfectMemberCount: number;
  perfectBadgeItemIds: Set<string>;
}

/**
 * Groups timeline feed items by day according to the active sort order:
 * - `recent`: grouped by viewer-local calendar date of `logged_at` so `logged_at DESC`
 *   order is never broken when a member logs a prior day's makeup/backdated prayer today.
 * - `prayer_time`: grouped by `item.prayer_date` so post-midnight Isha stays under its
 *   prayer day and day headers reflect completed 5/5 perfect days.
 */
export function groupLogsForTimeline(
  items: readonly GroupPrayerLogItem[],
  sort: GroupPrayerLogsSort,
  viewerTimezone: string
): PrayerLogDayGroup[] {
  const groups: PrayerLogDayGroup[] = [];
  const byDate = new Map<string, PrayerLogDayGroup>();
  const resolvedTz = resolveValidTimezone(viewerTimezone);

  for (const item of items) {
    const groupDate =
      sort === 'recent'
        ? (getIsoDateInTimezone(item.logged_at, resolvedTz) ?? item.prayer_date)
        : item.prayer_date;

    let group = byDate.get(groupDate);
    if (!group) {
      group = {
        date: groupDate,
        items: [],
        perfectMemberCount: 0,
        perfectBadgeItemIds: new Set<string>(),
      };
      byDate.set(groupDate, group);
      groups.push(group);
    }
    group.items.push(item);
  }

  // Pick at most one perfect-day badge per (user_id, prayer_date) across the feed,
  // preferring Isha when present, otherwise the first visible item for that member-day.
  const completedByUserDay = new Map<string, string>();
  for (const item of items) {
    if (!item.day_is_completed) continue;
    const key = `${item.user_id}|${item.prayer_date}`;
    if (!completedByUserDay.has(key) || item.prayer === 'isha') {
      completedByUserDay.set(key, item.id);
    }
  }
  const allPerfectBadgeIds = new Set(completedByUserDay.values());

  for (const group of groups) {
    for (const item of group.items) {
      if (allPerfectBadgeIds.has(item.id)) {
        group.perfectBadgeItemIds.add(item.id);
      }
    }
    if (sort === 'prayer_time') {
      const perfectUsers = new Set<string>();
      for (const item of group.items) {
        if (item.day_is_completed) {
          perfectUsers.add(item.user_id);
        }
      }
      group.perfectMemberCount = perfectUsers.size;
    } else {
      group.perfectMemberCount = 0;
    }
  }

  return groups;
}
