import { describe, expect, it } from 'vitest';
import type { GroupPrayerLogItem, PrayerScoringRule } from '../../types/api';
import {
  computeWindowBarMetrics,
  formatCompactMatrixTime,
  formatElapsedMinutes,
  formatLogDayHeading,
  formatMinutesDuration,
  formatPrayedTimingLine,
  formatRelativeLoggedAt,
  formatShortCalendarDate,
  formatShortTimezoneLabel,
  getTimingStatusMeta,
  groupLogsForTimeline,
  isDifferentTimezone,
  resolveValidTimezone,
} from '../prayerLogFormat';

function makeLog(overrides: Partial<GroupPrayerLogItem> = {}): GroupPrayerLogItem {
  return {
    id: 'log-1',
    user_id: 'user-1',
    display_name: 'Tariq',
    avatar_url: null,
    role: 'member',
    member_timezone: 'Europe/Warsaw',
    prayer_date: '2026-12-23',
    prayer: 'fajr',
    prayed_at: '2026-12-23T04:38:00Z',
    logged_at: '2026-12-23T05:16:00Z',
    window_start: '2026-12-23T04:30:00Z',
    window_end: '2026-12-23T06:42:00Z',
    is_late: false,
    timing_status: 'on_time',
    elapsed_minutes: 8,
    in_grace_period: true,
    minutes_late: null,
    logged_delay_minutes: 38,
    is_backdated: true,
    base_points: 150,
    multiplier_pct: 160,
    points: 240,
    day_logged_count: 4,
    day_on_time_count: 4,
    day_is_completed: false,
    day_is_preserved: false,
    day_completion_bonus: 0,
    ...overrides,
  };
}

describe('prayerLogFormat helpers', () => {
  it('formats elapsed minutes and minute durations concisely', () => {
    expect(formatElapsedMinutes(0)).toBe('at start');
    expect(formatElapsedMinutes(-2)).toBe('at start');
    expect(formatElapsedMinutes(8)).toBe('+8m');
    expect(formatElapsedMinutes(60)).toBe('+1h');
    expect(formatElapsedMinutes(75)).toBe('+1h 15m');

    expect(formatMinutesDuration(0)).toBe('0m');
    expect(formatMinutesDuration(38)).toBe('38m');
    expect(formatMinutesDuration(120)).toBe('2h');
    expect(formatMinutesDuration(135)).toBe('2h 15m');
  });

  it('extracts short timezone labels, resolves invalid timezones to fallback before UTC, and detects differences', () => {
    expect(formatShortTimezoneLabel('Europe/Warsaw')).toBe('Warsaw');
    expect(formatShortTimezoneLabel('America/New_York')).toBe('New York');
    expect(formatShortTimezoneLabel('America/Argentina/Buenos_Aires')).toBe('Buenos Aires');
    expect(formatShortTimezoneLabel('UTC')).toBe('UTC');
    expect(formatShortTimezoneLabel(null)).toBe('');

    expect(resolveValidTimezone('Europe/Warsaw', 'Asia/Amman')).toBe('Europe/Warsaw');
    expect(resolveValidTimezone('Invalid/Zone', 'Asia/Amman')).toBe('Asia/Amman');
    expect(resolveValidTimezone(null, 'Invalid/Fallback')).toBe('UTC');

    expect(isDifferentTimezone('Europe/Warsaw', 'Asia/Amman')).toBe(true);
    expect(isDifferentTimezone('Asia/Amman', 'Asia/Amman')).toBe(false);
    expect(isDifferentTimezone('asia/amman', 'Asia/Amman')).toBe(false);
    expect(isDifferentTimezone(null, 'Asia/Amman')).toBe(false);
    expect(isDifferentTimezone('', 'Asia/Amman')).toBe(false);
  });

  it('formats relative logged_at timestamps across ranges and short calendar dates', () => {
    const nowMs = Date.parse('2026-12-23T12:00:00Z');
    expect(formatRelativeLoggedAt('2026-12-23T11:59:35Z', nowMs, 'Asia/Amman')).toBe('just now');
    expect(formatRelativeLoggedAt('2026-12-23T11:56:00Z', nowMs, 'Asia/Amman')).toBe('4m ago');
    expect(formatRelativeLoggedAt('2026-12-23T10:00:00Z', nowMs, 'Asia/Amman')).toBe('2h ago');
    expect(formatRelativeLoggedAt('2026-12-22T09:00:00Z', nowMs, 'Asia/Amman')).toBe('Yesterday');
    expect(formatRelativeLoggedAt('2026-12-20T09:00:00Z', nowMs, 'Asia/Amman')).toBe('3d ago');
    expect(formatRelativeLoggedAt('2026-12-10T09:00:00Z', nowMs, 'Asia/Amman')).toBe('Dec 10');

    expect(formatShortCalendarDate('2026-12-22')).toBe('Dec 22');
    expect(formatShortCalendarDate('2026-04-05')).toBe('Apr 5');
  });

  it('formats day headings with Today / Yesterday relative prefixes in viewer timezone', () => {
    const now = new Date('2026-12-23T12:00:00Z'); // Dec 23 in Asia/Amman
    expect(formatLogDayHeading('2026-12-23', 'Asia/Amman', now)).toBe('Today · Wed, Dec 23, 2026');
    expect(formatLogDayHeading('2026-12-22', 'Asia/Amman', now)).toBe(
      'Yesterday · Tue, Dec 22, 2026'
    );
    expect(formatLogDayHeading('2026-04-17', 'Asia/Amman', now)).toBe('Fri, Apr 17, 2026');
  });

  it('formats prayed timing lines in member local timezone and falls back to group timezone if invalid', () => {
    // 2026-12-23T04:38:00Z in Europe/Warsaw (UTC+1) -> 05:38 / 5:38 AM
    const onTimeLog = makeLog();
    expect(formatPrayedTimingLine(onTimeLog, 'Asia/Amman', false)).toBe('5:38 AM · +8m');
    expect(formatPrayedTimingLine(onTimeLog, 'Asia/Amman', true)).toBe('05:38 · +8m');

    // Invalid non-empty member_timezone falls back to Asia/Amman (UTC+3 -> 7:38 AM), NOT UTC (4:38 AM)
    const invalidTzLog = makeLog({ member_timezone: 'Mars/Olympus' });
    expect(formatPrayedTimingLine(invalidTzLog, 'Asia/Amman', false)).toBe('7:38 AM · +8m');

    const atStartLog = makeLog({ elapsed_minutes: 0 });
    expect(formatPrayedTimingLine(atStartLog, 'Asia/Amman', false)).toBe('5:38 AM · at start');

    const lateLog = makeLog({
      timing_status: 'late',
      is_late: true,
      minutes_late: 6,
      prayed_at: '2026-12-23T06:48:00Z',
    });
    expect(formatPrayedTimingLine(lateLog, 'Asia/Amman', false)).toBe('7:48 AM · +6m late');

    const laterDayLog = makeLog({
      prayer_date: '2026-12-22',
      timing_status: 'later_day',
      is_late: true,
      minutes_late: 1500,
      member_timezone: 'Asia/Amman',
      prayed_at: '2026-12-23T06:10:00Z', // 09:10 AM Amman
    });
    expect(formatPrayedTimingLine(laterDayLog, 'Asia/Amman', false)).toBe(
      'Made up Dec 23 · 9:10 AM'
    );
    expect(formatPrayedTimingLine(laterDayLog, 'Asia/Amman', true)).toBe('Made up Dec 23 · 09:10');
  });

  it('maps 3-tier timing statuses to Salawat badge and color classes', () => {
    expect(getTimingStatusMeta('on_time')).toEqual({
      label: 'On Time',
      badgeClass: 'badge-primary',
      timeClass: 'log-time-ontime',
      pinClass: 'log-pin-ontime',
    });
    expect(getTimingStatusMeta('late')).toEqual({
      label: 'Late',
      badgeClass: 'badge-late',
      timeClass: 'log-time-late',
      pinClass: 'log-pin-late',
    });
    expect(getTimingStatusMeta('later_day')).toEqual({
      label: 'Later Day',
      badgeClass: 'badge-later-day',
      timeClass: 'log-time-laterday',
      pinClass: 'log-pin-laterday',
    });
  });

  it('formats compact matrix tile times in 12h and 24h in member local timezone', () => {
    // 2026-12-23T04:38:00Z -> 05:38 Warsaw / 5:38a
    const fajrWarsaw = makeLog();
    expect(formatCompactMatrixTime(fajrWarsaw, 'Asia/Amman', false)).toBe('5:38a');
    expect(formatCompactMatrixTime(fajrWarsaw, 'Asia/Amman', true)).toBe('05:38');

    // 2026-12-23T12:21:00Z -> 15:21 Amman / 3:21p
    const dhuhrLate = makeLog({
      timing_status: 'late',
      is_late: true,
      member_timezone: 'Asia/Amman',
      prayed_at: '2026-12-23T12:21:00Z',
    });
    expect(formatCompactMatrixTime(dhuhrLate, 'Asia/Amman', false)).toBe('3:21p');
    expect(formatCompactMatrixTime(dhuhrLate, 'Asia/Amman', true)).toBe('15:21');

    // Later day made up on next day -> "Next day"
    const nextDayMakeup = makeLog({
      prayer_date: '2026-12-23',
      timing_status: 'later_day',
      is_late: true,
      member_timezone: 'Asia/Amman',
      prayed_at: '2026-12-24T05:06:00Z',
    });
    expect(formatCompactMatrixTime(nextDayMakeup, 'Asia/Amman', false)).toBe('Next day');
    expect(formatCompactMatrixTime(nextDayMakeup, 'Asia/Amman', true)).toBe('Next day');

    // Later day made up multiple days later -> short date "Dec 26"
    const laterMakeup = makeLog({
      prayer_date: '2026-12-23',
      timing_status: 'later_day',
      is_late: true,
      member_timezone: 'Asia/Amman',
      prayed_at: '2026-12-26T05:06:00Z',
    });
    expect(formatCompactMatrixTime(laterMakeup, 'Asia/Amman', false)).toBe('Dec 26');
  });

  it('computes window bar metrics including grace highlight and post-midnight Isha windows', () => {
    const rule: PrayerScoringRule = {
      max_points: 150,
      min_points: 30,
      grace_minutes: 15,
      curve: { type: 'linear' },
    };
    const metrics = computeWindowBarMetrics(makeLog(), rule);
    expect(metrics.windowMinutes).toBe(132);
    expect(metrics.graceMinutes).toBe(15);
    expect(metrics.gracePercent).toBe(11);
    expect(metrics.pinPercent).toBe(6);

    const lateMetrics = computeWindowBarMetrics(
      makeLog({ timing_status: 'late', is_late: true, in_grace_period: false }),
      rule
    );
    expect(lateMetrics.pinPercent).toBe(99);

    const flatMetrics = computeWindowBarMetrics(
      makeLog({ in_grace_period: false }),
      { ...rule, curve: { type: 'flat' } }
    );
    expect(flatMetrics.graceMinutes).toBeNull();
    expect(flatMetrics.gracePercent).toBe(0);
  });

  it('groups by viewer-local logged_at date in recent sort so makeup logs stay under today', () => {
    // Sorted by logged_at DESC:
    // 1. Dec 22 Fajr made up TODAY (Dec 23 12:00 UTC / 3:00 PM Amman)
    // 2. Dec 23 Dhuhr logged TODAY (Dec 23 10:00 UTC / 1:00 PM Amman)
    // 3. Dec 22 Isha logged YESTERDAY (Dec 22 17:00 UTC / 8:00 PM Amman)
    const logs: GroupPrayerLogItem[] = [
      makeLog({
        id: 'makeup-today',
        prayer_date: '2026-12-22',
        prayer: 'fajr',
        timing_status: 'later_day',
        is_late: true,
        logged_at: '2026-12-23T12:00:00Z',
        day_is_completed: false,
      }),
      makeLog({
        id: 'today-dhuhr',
        prayer_date: '2026-12-23',
        prayer: 'dhuhr',
        logged_at: '2026-12-23T10:00:00Z',
        day_is_completed: false,
      }),
      makeLog({
        id: 'yesterday-isha',
        prayer_date: '2026-12-22',
        prayer: 'isha',
        logged_at: '2026-12-22T17:00:00Z',
        day_is_completed: true,
        day_completion_bonus: 50,
      }),
    ];

    const groups = groupLogsForTimeline(logs, 'recent', 'Asia/Amman');
    // Today stays ABOVE Yesterday, preserving strict logged_at DESC ordering!
    expect(groups.map((g) => g.date)).toEqual(['2026-12-23', '2026-12-22']);
    expect(groups[0].items.map((i) => i.id)).toEqual(['makeup-today', 'today-dhuhr']);
    expect(groups[1].items.map((i) => i.id)).toEqual(['yesterday-isha']);
    // Recent mode does not show perfect-day counts on logged_at day headers
    expect(groups[0].perfectMemberCount).toBe(0);
    expect(groups[1].perfectMemberCount).toBe(0);
    // Individual completed prayer card still receives its perfect badge
    expect(groups[1].perfectBadgeItemIds.has('yesterday-isha')).toBe(true);
  });

  it('groups by prayer_date in prayer_time sort keeping post-midnight Isha on its prayer day', () => {
    const logs: GroupPrayerLogItem[] = [
      makeLog({
        id: 'a1',
        prayer_date: '2026-12-23',
        user_id: 'u1',
        prayer: 'asr',
        logged_at: '2026-12-23T12:30:00Z',
        day_is_completed: false,
      }),
      makeLog({
        id: 'b-isha-postmidnight',
        prayer_date: '2026-12-22',
        user_id: 'u1',
        prayer: 'isha',
        prayed_at: '2026-12-22T22:15:00Z', // 01:15 AM Dec 23 in Asia/Amman
        logged_at: '2026-12-22T22:16:00Z',
        day_is_completed: true,
        day_completion_bonus: 50,
      }),
      makeLog({
        id: 'b-maghrib',
        prayer_date: '2026-12-22',
        user_id: 'u1',
        prayer: 'maghrib',
        logged_at: '2026-12-22T15:00:00Z',
        day_is_completed: true,
        day_completion_bonus: 50,
      }),
      makeLog({
        id: 'b-u2-fajr',
        prayer_date: '2026-12-22',
        user_id: 'u2',
        prayer: 'fajr',
        logged_at: '2026-12-22T03:00:00Z',
        day_is_completed: true,
        day_completion_bonus: 50,
      }),
    ];

    const groups = groupLogsForTimeline(logs, 'prayer_time', 'Asia/Amman');
    expect(groups.map((g) => g.date)).toEqual(['2026-12-23', '2026-12-22']);
    expect(groups[1].items.map((i) => i.id)).toEqual([
      'b-isha-postmidnight',
      'b-maghrib',
      'b-u2-fajr',
    ]);
    expect(groups[1].perfectMemberCount).toBe(2);
    // u1 prefers isha, u2 falls back to its first visible item
    expect(groups[1].perfectBadgeItemIds.has('b-isha-postmidnight')).toBe(true);
    expect(groups[1].perfectBadgeItemIds.has('b-maghrib')).toBe(false);
    expect(groups[1].perfectBadgeItemIds.has('b-u2-fajr')).toBe(true);
  });
});
