import { describe, expect, it } from 'vitest';
import {
  buildPrayedAtIso,
  canStepLeaderboardNextDay,
  canStepLeaderboardNextMonth,
  evaluatePrayerLogTiming,
  formatElapsedAfterStart,
  formatHourMinute,
  formatMonthHeading,
  formatMonthToDateRange,
  formatShortMonthDay,
  formatShortMonthHeading,
  formatTimeInTimezone,
  formatTimeUntilIso,
  formatWeekdayShortMonthDay,
  getActivePrayerWindow,
  getDateInTimezone,
  getLastDayOfMonth,
  hour12To24,
  hour24To12,
  is24HourFromResolvedOptions,
  isFuturePrayer,
  resolveInitialPrayedDate,
  resolveTimeFormat,
  shiftDate,
  shiftMonth,
  stepLeaderboardDay,
  stepLeaderboardMonth,
} from '../prayerTime';
import type { PrayerWindowDto } from '../../types/api';

describe('buildPrayedAtIso (parity with Android PrayerTimeInputTest)', () => {
  it('always includes seconds for non-UTC offset', () => {
    const iso = buildPrayedAtIso({
      prayerDate: '2026-12-18',
      hour: 5,
      minute: 30,
      timezone: 'Asia/Riyadh',
    });
    expect(iso).toBe('2026-12-18T05:30:00+03:00');
  });

  it('always includes seconds for UTC', () => {
    const iso = buildPrayedAtIso({
      prayerDate: '2026-12-18',
      hour: 12,
      minute: 15,
      timezone: 'UTC',
    });
    expect(iso).toBe('2026-12-18T12:15:00Z');
  });

  it('clamps exact start-minute (1..59s early) to windowStart', () => {
    const iso = buildPrayedAtIso({
      prayerDate: '2026-12-18',
      hour: 5,
      minute: 42,
      timezone: 'Asia/Riyadh',
      windowStartIso: '2026-12-18T02:42:37Z',
      windowEndIso: '2026-12-18T04:00:00Z',
    });
    expect(iso).toBe('2026-12-18T05:42:37+03:00');
  });

  it('rolls post-midnight Isha to next calendar day when inside [windowStart, windowEnd]', () => {
    const iso = buildPrayedAtIso({
      prayerDate: '2026-12-18',
      hour: 0,
      minute: 30,
      timezone: 'Asia/Riyadh',
      windowStartIso: '2026-12-18T15:30:00Z', // 18:30 local
      windowEndIso: '2026-12-19T02:30:00Z', // 05:30 local next day
    });
    expect(iso).toBe('2026-12-19T00:30:00+03:00');
  });

  it('keeps clearly early time (>=60s early) unchanged so backend can reject it', () => {
    const iso = buildPrayedAtIso({
      prayerDate: '2026-12-18',
      hour: 5,
      minute: 0,
      timezone: 'Asia/Riyadh',
      windowStartIso: '2026-12-18T02:42:37Z',
      windowEndIso: '2026-12-18T04:00:00Z',
    });
    expect(iso).toBe('2026-12-18T05:00:00+03:00');
  });

  it('formats Warsaw and Amman winter offsets accurately', () => {
    const warsaw = buildPrayedAtIso({
      prayerDate: '2026-12-19',
      hour: 6,
      minute: 5,
      timezone: 'Europe/Warsaw',
    });
    const amman = buildPrayedAtIso({
      prayerDate: '2026-12-19',
      hour: 6,
      minute: 5,
      timezone: 'Asia/Amman',
    });
    expect(warsaw).toBe('2026-12-19T06:05:00+01:00');
    expect(amman).toBe('2026-12-19T06:05:00+03:00');
  });

  it('rolls post-midnight same-day late prayers to next calendar day when before dayEndIso', () => {
    // Maghrib 18:00..19:30 local (+03:00), Isha ends next day at 05:30 local
    const maghribLate = buildPrayedAtIso({
      prayerDate: '2026-12-18',
      hour: 1,
      minute: 15,
      timezone: 'Asia/Riyadh',
      windowStartIso: '2026-12-18T15:00:00Z', // 18:00 local
      windowEndIso: '2026-12-18T16:30:00Z', // 19:30 local
      dayEndIso: '2026-12-19T02:30:00Z', // 05:30 local next day
    });
    expect(maghribLate).toBe('2026-12-19T01:15:00+03:00');

    // Picking 05:00 for Fajr (windowStart 05:42) must NOT roll to next day despite dayEndIso
    const fajrEarly = buildPrayedAtIso({
      prayerDate: '2026-12-18',
      hour: 5,
      minute: 0,
      timezone: 'Asia/Riyadh',
      windowStartIso: '2026-12-18T02:42:37Z', // 05:42:37 local
      windowEndIso: '2026-12-18T04:00:00Z', // 07:00 local
      dayEndIso: '2026-12-19T02:43:00Z', // 05:43 local next day
    });
    expect(fajrEarly).toBe('2026-12-18T05:00:00+03:00');
  });

  it('builds directly on explicit prayedDate > prayerDate without double post-midnight rollover', () => {
    // Making up Dec 18 Maghrib on Dec 20 at 01:15 AM (must stay Dec 20, NOT roll to Dec 21!)
    const laterMorning = buildPrayedAtIso({
      prayerDate: '2026-12-18',
      prayedDate: '2026-12-20',
      hour: 1,
      minute: 15,
      timezone: 'Asia/Amman',
      windowStartIso: '2026-12-18T14:38:00Z', // 17:38 local
      windowEndIso: '2026-12-18T16:22:00Z', // 19:22 local
      dayEndIso: '2026-12-19T02:14:00Z', // 05:14 local next day
    });
    expect(laterMorning).toBe('2026-12-20T01:15:00+03:00');

    // Making up Dec 18 Dhuhr on Dec 19 at 14:00
    const nextDayAfternoon = buildPrayedAtIso({
      prayerDate: '2026-12-18',
      prayedDate: '2026-12-19',
      hour: 14,
      minute: 0,
      timezone: 'Asia/Amman',
      windowStartIso: '2026-12-18T09:30:00Z',
      windowEndIso: '2026-12-18T12:08:00Z',
      dayEndIso: '2026-12-19T02:14:00Z',
    });
    expect(nextDayAfternoon).toBe('2026-12-19T14:00:00+03:00');
  });
});

describe('date, time, active window, and group-agnostic timing helpers', () => {
  it('shifts dates and months cleanly across year boundaries', () => {
    expect(shiftDate('2026-12-31', 1)).toBe('2027-01-01');
    expect(shiftDate('2026-01-01', -1)).toBe('2025-12-31');
    expect(shiftMonth('2026-12', 1)).toBe('2027-01');
    expect(shiftMonth('2026-01', -1)).toBe('2025-12');
    expect(formatMonthHeading('2026-11')).toBe('November 2026');
    expect(formatShortMonthHeading('2026-11')).toBe('Nov 2026');
    expect(formatShortMonthHeading('2026-12')).toBe('Dec 2026');
  });

  it('formats ISO instants in target timezone as 24h or 12h time', () => {
    expect(formatTimeInTimezone('2026-12-18T02:42:37Z', 'Asia/Amman')).toBe('05:42');
    expect(formatTimeInTimezone('2026-12-18T02:42:37Z', 'Europe/Warsaw')).toBe('03:42');
    expect(formatTimeInTimezone('2026-12-18T02:42:37Z', 'Asia/Amman', false)).toBe('5:42 AM');
    expect(formatTimeInTimezone('2026-12-18T12:42:37Z', 'Asia/Amman', false)).toBe('3:42 PM');
    expect(formatTimeInTimezone('2026-12-18T09:00:00Z', 'Asia/Amman', false)).toBe('12:00 PM');
    expect(formatTimeInTimezone('2026-12-18T21:05:00Z', 'Asia/Amman', false)).toBe('12:05 AM');
  });

  it('converts between 24h and 12h hours and resolves system time format mode', () => {
    expect(hour24To12(0)).toEqual({ hour12: 12, period: 'AM' });
    expect(hour24To12(1)).toEqual({ hour12: 1, period: 'AM' });
    expect(hour24To12(12)).toEqual({ hour12: 12, period: 'PM' });
    expect(hour24To12(17)).toEqual({ hour12: 5, period: 'PM' });
    expect(hour24To12(23)).toEqual({ hour12: 11, period: 'PM' });

    expect(hour12To24(12, 'AM')).toBe(0);
    expect(hour12To24(5, 'AM')).toBe(5);
    expect(hour12To24(12, 'PM')).toBe(12);
    expect(hour12To24(5, 'PM')).toBe(17);
    expect(hour12To24(11, 'PM')).toBe(23);

    expect(formatHourMinute(0, 5, true)).toBe('00:05');
    expect(formatHourMinute(0, 5, false)).toBe('12:05 AM');
    expect(formatHourMinute(15, 24, true)).toBe('15:24');
    expect(formatHourMinute(15, 24, false)).toBe('3:24 PM');

    expect(resolveTimeFormat('system', true)).toBe('24h');
    expect(resolveTimeFormat('system', false)).toBe('12h');
    expect(resolveTimeFormat('12h', true)).toBe('12h');
    expect(resolveTimeFormat('24h', false)).toBe('24h');

    expect(is24HourFromResolvedOptions({ hour12: true })).toBe(false);
    expect(is24HourFromResolvedOptions({ hour12: false })).toBe(true);
    expect(is24HourFromResolvedOptions({ hourCycle: 'h12' })).toBe(false);
    expect(is24HourFromResolvedOptions({ hourCycle: 'h11' })).toBe(false);
    expect(is24HourFromResolvedOptions({ hourCycle: 'h23' })).toBe(true);
    expect(is24HourFromResolvedOptions({ hourCycle: 'h24' })).toBe(true);
    expect(is24HourFromResolvedOptions({})).toBeNull();
  });

  it('detects active prayer window and remaining time', () => {
    const prayers: PrayerWindowDto[] = [
      {
        prayer: 'fajr',
        window_start: '2026-12-18T03:00:00Z',
        window_end: '2026-12-18T04:30:00Z',
        log: null,
      },
      {
        prayer: 'dhuhr',
        window_start: '2026-12-18T09:30:00Z',
        window_end: '2026-12-18T12:30:00Z',
        log: null,
      },
    ];

    const duringFajr = getActivePrayerWindow(prayers, Date.parse('2026-12-18T03:45:00Z'));
    expect(duringFajr.active?.prayer).toBe('fajr');
    expect(duringFajr.remainingLabel).toBe('45m');
    expect(duringFajr.elapsedProgress).toBeCloseTo(0.5, 2);

    const beforeDhuhr = getActivePrayerWindow(prayers, Date.parse('2026-12-18T08:00:00Z'));
    expect(beforeDhuhr.active).toBeNull();
    expect(beforeDhuhr.next?.prayer).toBe('dhuhr');
    expect(beforeDhuhr.remainingLabel).toBe('1h 30m');
  });

  it('evaluates early, on-time, late, later_day, and future prayer log timing', () => {
    const start = '2026-12-18T03:00:00Z';
    const end = '2026-12-18T04:30:00Z';
    const nowAfterAll = Date.parse('2026-12-21T12:00:00Z');

    expect(evaluatePrayerLogTiming('2026-12-18T02:50:00Z', start, end, null, nowAfterAll)).toEqual({
      kind: 'early',
      elapsedMinutes: null,
      label: 'Before window starts',
    });

    expect(evaluatePrayerLogTiming('2026-12-18T03:00:00Z', start, end, null, nowAfterAll)).toEqual({
      kind: 'ontime',
      elapsedMinutes: 0,
      label: 'On time · at window start',
    });

    expect(evaluatePrayerLogTiming('2026-12-18T03:25:00Z', start, end, null, nowAfterAll)).toEqual({
      kind: 'ontime',
      elapsedMinutes: 25,
      label: 'On time · 25m after start',
    });

    expect(evaluatePrayerLogTiming('2026-12-18T04:35:00Z', start, end, null, nowAfterAll)).toEqual({
      kind: 'late',
      elapsedMinutes: null,
      label: 'Late · after window ended',
    });

    const dayEnd = '2026-12-19T02:45:00Z';
    expect(
      evaluatePrayerLogTiming('2026-12-18T22:15:00Z', start, end, dayEnd, nowAfterAll)
    ).toEqual({
      kind: 'late',
      elapsedMinutes: null,
      label: 'Late · same day',
    });
    expect(
      evaluatePrayerLogTiming('2026-12-19T03:00:00Z', start, end, dayEnd, nowAfterAll)
    ).toEqual({
      kind: 'later_day',
      elapsedMinutes: null,
      label: 'Made up on a later day',
    });
    expect(
      evaluatePrayerLogTiming('2026-12-20T11:00:00Z', start, end, dayEnd, nowAfterAll, {
        prayerDate: '2026-12-18',
        timezone: 'Asia/Amman',
      })
    ).toEqual({
      kind: 'later_day',
      elapsedMinutes: null,
      label: 'Later day · Dec 20',
    });

    // Without dayEndIso, falls back to comparing local prayed date > prayerDate
    expect(
      evaluatePrayerLogTiming('2026-12-20T11:00:00Z', start, end, null, nowAfterAll, {
        prayerDate: '2026-12-18',
        timezone: 'Asia/Amman',
      })
    ).toEqual({
      kind: 'later_day',
      elapsedMinutes: null,
      label: 'Later day · Dec 20',
    });

    // Future check (> nowMs + 60s) takes precedence
    const nowOnDec19 = Date.parse('2026-12-19T10:00:00Z');
    expect(
      evaluatePrayerLogTiming('2026-12-19T10:02:00Z', start, end, dayEnd, nowOnDec19, {
        prayerDate: '2026-12-18',
        timezone: 'Asia/Amman',
      })
    ).toEqual({
      kind: 'future',
      elapsedMinutes: null,
      label: 'Selected time is in the future',
    });
    // Within 60s grace is NOT considered future
    expect(
      evaluatePrayerLogTiming('2026-12-19T10:00:45Z', start, end, dayEnd, nowOnDec19)?.kind
    ).toBe('later_day');
  });

  it('resolves and clamps initial prayedDate for editing existing and unlogged prayers', () => {
    expect(getDateInTimezone('2026-12-23T11:00:00Z', 'Asia/Amman')).toBe('2026-12-23');
    expect(getDateInTimezone('invalid', 'Asia/Amman')).toBeNull();
    expect(formatShortMonthDay('2026-12-23')).toBe('Dec 23');

    // Unlogged prayer defaults to prayerDate
    expect(resolveInitialPrayedDate('2026-12-21', null, 'Asia/Amman', '2026-12-24')).toBe(
      '2026-12-21'
    );

    // Editing an existing later-day log preserves its prayed date
    expect(
      resolveInitialPrayedDate(
        '2026-12-21',
        '2026-12-23T11:00:00Z', // 14:00 Asia/Amman on Dec 23
        'Asia/Amman',
        '2026-12-24'
      )
    ).toBe('2026-12-23');

    // Clamps dates before prayerDate up to prayerDate
    expect(
      resolveInitialPrayedDate('2026-12-21', '2026-12-19T11:00:00Z', 'Asia/Amman', '2026-12-24')
    ).toBe('2026-12-21');

    // Clamps dates after todayInTz down to todayInTz
    expect(
      resolveInitialPrayedDate('2026-12-21', '2026-12-26T11:00:00Z', 'Asia/Amman', '2026-12-24')
    ).toBe('2026-12-24');

    // Malformed ISO falls back to prayerDate
    expect(resolveInitialPrayedDate('2026-12-21', 'not-iso', 'Asia/Amman', '2026-12-24')).toBe(
      '2026-12-21'
    );
  });

  it('formats remaining time until an ISO deadline cleanly', () => {
    const deadline = '2026-12-19T02:30:00Z';
    expect(formatTimeUntilIso(deadline, Date.parse('2026-12-19T01:48:00Z'))).toBe('42m');
    expect(formatTimeUntilIso(deadline, Date.parse('2026-12-19T01:15:00Z'))).toBe('1h 15m');
    expect(formatTimeUntilIso(deadline, Date.parse('2026-12-19T02:30:00Z'))).toBeNull();
    expect(formatTimeUntilIso(deadline, Date.parse('2026-12-19T02:35:00Z'))).toBeNull();
  });

  it('formats elapsed time after start cleanly', () => {
    expect(formatElapsedAfterStart('2026-12-18T03:00:00Z', '2026-12-18T03:00:00Z')).toBe(
      'at start'
    );
    expect(formatElapsedAfterStart('2026-12-18T03:18:00Z', '2026-12-18T03:00:00Z')).toBe('+18m');
    expect(formatElapsedAfterStart('2026-12-18T04:05:00Z', '2026-12-18T03:00:00Z')).toBe(
      '+1h 5m'
    );
    expect(formatElapsedAfterStart('2026-12-18T02:55:00Z', '2026-12-18T03:00:00Z')).toBeNull();
  });

  it('identifies future prayers strictly before window_start', () => {
    const dhuhr = { window_start: '2026-12-23T09:30:00Z' }; // 12:30 Asia/Amman
    const tomorrowFajr = { window_start: '2026-12-24T02:14:00Z' };
    const yesterdayIsha = { window_start: '2026-12-22T16:22:00Z' };

    // Strictly before start -> true
    expect(isFuturePrayer(dhuhr, Date.parse('2026-12-23T07:17:00Z'))).toBe(true);
    expect(isFuturePrayer(dhuhr, Date.parse('2026-12-23T09:29:59Z'))).toBe(true);

    // Exact start boundary -> false (active & loggable)
    expect(isFuturePrayer(dhuhr, Date.parse('2026-12-23T09:30:00Z'))).toBe(false);

    // During and after window -> false
    expect(isFuturePrayer(dhuhr, Date.parse('2026-12-23T10:45:00Z'))).toBe(false);
    expect(isFuturePrayer(dhuhr, Date.parse('2026-12-23T15:00:00Z'))).toBe(false);

    // Future day vs past day
    const todayMorningMs = Date.parse('2026-12-23T07:17:00Z');
    expect(isFuturePrayer(tomorrowFajr, todayMorningMs)).toBe(true);
    expect(isFuturePrayer(yesterdayIsha, todayMorningMs)).toBe(false);

    // Invalid ISO string -> false (defensive)
    expect(isFuturePrayer({ window_start: 'not-a-date' }, todayMorningMs)).toBe(false);
    expect(isFuturePrayer({ window_start: '' }, todayMorningMs)).toBe(false);
  });
});

describe('Leaderboard historical day & month navigation helpers', () => {
  it('computes exact last day of month across 28/29/30/31-day months and leap years', () => {
    expect(getLastDayOfMonth('2026-12')).toBe('2026-12-31');
    expect(getLastDayOfMonth('2026-11')).toBe('2026-11-30');
    expect(getLastDayOfMonth('2026-02')).toBe('2026-02-28');
    expect(getLastDayOfMonth('2024-02')).toBe('2024-02-29');
    expect(getLastDayOfMonth('2000-02')).toBe('2000-02-29');
    expect(getLastDayOfMonth('2100-02')).toBe('2100-02-28');
  });

  it('steps days across month/year boundaries and strictly blocks future dates', () => {
    const today = '2026-12-29';

    expect(stepLeaderboardDay('2026-12-29', -1, today)).toBe('2026-12-28');
    expect(stepLeaderboardDay('2026-12-01', -1, today)).toBe('2026-11-30');
    expect(stepLeaderboardDay('2026-11-30', -1, today)).toBe('2026-11-29');
    expect(stepLeaderboardDay('2026-11-30', 1, today)).toBe('2026-12-01');
    expect(stepLeaderboardDay('2026-01-01', -1, today)).toBe('2025-12-31');

    // Forward stepping strictly clamps at todayDate
    expect(stepLeaderboardDay('2026-12-29', 1, today)).toBe('2026-12-29');
    expect(stepLeaderboardDay('2026-12-28', 5, today)).toBe('2026-12-29');
  });

  it('steps months landing on last day of past months and clamping to today in current month', () => {
    const today = '2026-12-29';

    // Previous month lands on last day of previous month
    expect(stepLeaderboardMonth('2026-12-29', -1, today)).toBe('2026-11-30');
    expect(stepLeaderboardMonth('2026-12-24', -1, today)).toBe('2026-11-30');
    expect(stepLeaderboardMonth('2026-11-15', -1, today)).toBe('2026-10-31');
    expect(stepLeaderboardMonth('2026-03-15', -1, today)).toBe('2026-02-28');
    expect(stepLeaderboardMonth('2024-03-15', -1, '2024-03-20')).toBe('2024-02-29');
    expect(stepLeaderboardMonth('2026-01-10', -1, today)).toBe('2025-12-31');

    // Forward month into another past month lands on its last day
    expect(stepLeaderboardMonth('2026-10-31', 1, today)).toBe('2026-11-30');
    expect(stepLeaderboardMonth('2026-10-12', 1, today)).toBe('2026-11-30');

    // Forward month into current month clamps to todayDate (never Dec 31!)
    expect(stepLeaderboardMonth('2026-11-30', 1, today)).toBe('2026-12-29');
    expect(stepLeaderboardMonth('2026-11-15', 1, today)).toBe('2026-12-29');
    expect(stepLeaderboardMonth('2026-10-31', 3, today)).toBe('2026-12-29');

    // Forward month while already in current month is a strict no-op (keeps exact date)
    expect(stepLeaderboardMonth('2026-12-24', 1, today)).toBe('2026-12-24');
    expect(stepLeaderboardMonth('2026-12-29', 1, today)).toBe('2026-12-29');
  });

  it('evaluates canNextDay and canNextMonth guards accurately across Today, Past Day, and Past Month', () => {
    const today = '2026-12-29';

    // Today: both forward buttons disabled
    expect(canStepLeaderboardNextDay('2026-12-29', today)).toBe(false);
    expect(canStepLeaderboardNextMonth('2026-12-29', today)).toBe(false);

    // Past day in current month: next day enabled, next month disabled
    expect(canStepLeaderboardNextDay('2026-12-24', today)).toBe(true);
    expect(canStepLeaderboardNextMonth('2026-12-24', today)).toBe(false);

    // Past month (final day or mid-month): both forward buttons enabled
    expect(canStepLeaderboardNextDay('2026-11-30', today)).toBe(true);
    expect(canStepLeaderboardNextMonth('2026-11-30', today)).toBe(true);
    expect(canStepLeaderboardNextDay('2026-11-29', today)).toBe(true);
    expect(canStepLeaderboardNextMonth('2026-11-29', today)).toBe(true);
  });

  it('formats weekday short date and month-to-date range labels cleanly', () => {
    expect(formatWeekdayShortMonthDay('2026-12-29')).toBe('Tue, Dec 29');
    expect(formatWeekdayShortMonthDay('2025-11-30', true)).toBe('Sun, Nov 30, 2025');
    expect(formatMonthToDateRange('2026-12-24')).toBe('Dec 1–24');
    expect(formatMonthToDateRange('2026-12-01')).toBe('Dec 1');
  });
});
