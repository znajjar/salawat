import { describe, expect, it } from 'vitest';
import {
  buildPrayedAtIso,
  formatTimeInTimezone,
  getActivePrayerWindow,
  shiftDate,
  shiftMonth,
} from '../prayerTime';
import type { PrayerScheduleItemDto } from '../../types/api';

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
});

describe('date, time, and active window helpers', () => {
  it('shifts dates and months cleanly across year boundaries', () => {
    expect(shiftDate('2026-12-31', 1)).toBe('2027-01-01');
    expect(shiftDate('2026-01-01', -1)).toBe('2025-12-31');
    expect(shiftMonth('2026-12', 1)).toBe('2027-01');
    expect(shiftMonth('2026-01', -1)).toBe('2025-12');
  });

  it('formats ISO instants in target timezone as 24h HH:mm', () => {
    expect(formatTimeInTimezone('2026-12-18T02:42:37Z', 'Asia/Amman')).toBe('05:42');
    expect(formatTimeInTimezone('2026-12-18T02:42:37Z', 'Europe/Warsaw')).toBe('03:42');
  });

  it('detects active prayer window and remaining time', () => {
    const rule = {
      max_points: 100,
      min_points: 20,
      grace_minutes: 15,
      curve: { type: 'linear' as const },
    };
    const prayers: PrayerScheduleItemDto[] = [
      {
        prayer: 'fajr',
        window_start: '2026-12-18T03:00:00Z',
        window_end: '2026-12-18T04:30:00Z',
        rule,
        log: null,
      },
      {
        prayer: 'dhuhr',
        window_start: '2026-12-18T09:30:00Z',
        window_end: '2026-12-18T12:30:00Z',
        rule,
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
});
