import { describe, expect, it } from 'vitest';
import {
  CANONICAL_PRAYER_ANCHORS,
  computeDayLandscapeFrame,
  extractPrayerAnchors,
  formatPrayerPeriod,
  getDayPhaseLabel,
  LANDSCAPE_STARS,
  resolveBannerPrayerState,
} from '../dayLandscape';
import type { PrayerWindowDto } from '../../types/api';

function makeSchedule(
  timezoneOffset: string,
  times: Record<string, [string, string]>
): PrayerWindowDto[] {
  return (['fajr', 'dhuhr', 'asr', 'maghrib', 'isha'] as const).map((prayer) => ({
    prayer,
    window_start: `2026-12-20T${times[prayer][0]}:00${timezoneOffset}`,
    window_end: `2026-12-20T${times[prayer][1]}:00${timezoneOffset}`,
    log: null,
  }));
}

describe('dayLandscape (prayer-anchored 24h palette & celestial engine)', () => {
  it('extracts custom seasonal prayer anchors from a real daily schedule', () => {
    // Warsaw winter schedule (short day: Sunrise 07:45, Maghrib 15:25)
    const warsawWinter = makeSchedule('+01:00', {
      fajr: ['05:50', '07:45'],
      dhuhr: ['11:35', '13:30'],
      asr: ['13:30', '15:25'],
      maghrib: ['15:25', '17:15'],
      isha: ['17:15', '23:59'],
    });

    const anchors = extractPrayerAnchors(warsawWinter, 'Europe/Warsaw');
    expect(anchors.fajr).toBeCloseTo(350, 1);
    expect(anchors.sunrise).toBeCloseTo(465, 1);
    expect(anchors.dhuhr).toBeCloseTo(695, 1);
    expect(anchors.asr).toBeCloseTo(810, 1);
    expect(anchors.maghrib).toBeCloseTo(925, 1);
    expect(anchors.isha).toBeCloseTo(1035, 1);

    // At 15:25 in Warsaw winter, it should already be Maghrib Dusk with setting sun & glowing mosque
    const frame = computeDayLandscapeFrame(925, anchors);
    expect(frame.phaseLabel).toBe('Maghrib Dusk');
    expect(frame.palette.mosqueGlow).toBeGreaterThan(0.8);
    expect(frame.celestial.sunOpacity).toBeGreaterThan(0.6);
  });

  it('falls back to canonical anchors when schedule is empty or incomplete', () => {
    expect(extractPrayerAnchors(null, 'Asia/Amman')).toEqual(CANONICAL_PRAYER_ANCHORS);
    expect(extractPrayerAnchors([], 'Asia/Amman')).toEqual(CANONICAL_PRAYER_ANCHORS);
  });

  it('holds deep night sky cleanly before Fajr and wraps seamlessly across midnight', () => {
    const atMidnight = computeDayLandscapeFrame(0, CANONICAL_PRAYER_ANCHORS);
    const at0130 = computeDayLandscapeFrame(90, CANONICAL_PRAYER_ANCHORS);
    const atWrap = computeDayLandscapeFrame(1440, CANONICAL_PRAYER_ANCHORS);

    expect(atMidnight.palette.sky).toEqual(atWrap.palette.sky);
    expect(at0130.palette.sky).toEqual(atMidnight.palette.sky);
    expect(at0130.palette.starsOpacity).toBeGreaterThan(0.9);
    expect(at0130.palette.mosqueGlow).toBeGreaterThan(0.9);
    expect(at0130.celestial.sunOpacity).toBe(0);
    expect(at0130.celestial.moonOpacity).toBeGreaterThan(0.8);
  });

  it('transitions celestial arcs, stars, and mosque lanterns smoothly across prayer phases', () => {
    const fajr = computeDayLandscapeFrame(CANONICAL_PRAYER_ANCHORS.fajr);
    const sunrise = computeDayLandscapeFrame(CANONICAL_PRAYER_ANCHORS.sunrise);
    const dhuhr = computeDayLandscapeFrame(CANONICAL_PRAYER_ANCHORS.dhuhr);
    const asr = computeDayLandscapeFrame(CANONICAL_PRAYER_ANCHORS.asr);
    const maghrib = computeDayLandscapeFrame(CANONICAL_PRAYER_ANCHORS.maghrib);
    const isha = computeDayLandscapeFrame(CANONICAL_PRAYER_ANCHORS.isha);

    expect(getDayPhaseLabel(CANONICAL_PRAYER_ANCHORS.fajr)).toBe('Fajr Dawn');
    expect(getDayPhaseLabel(CANONICAL_PRAYER_ANCHORS.sunrise)).toBe('Sunrise');
    expect(getDayPhaseLabel(CANONICAL_PRAYER_ANCHORS.dhuhr)).toBe('Dhuhr');
    expect(getDayPhaseLabel(CANONICAL_PRAYER_ANCHORS.asr)).toBe('Asr Golden');
    expect(getDayPhaseLabel(CANONICAL_PRAYER_ANCHORS.maghrib)).toBe('Maghrib Dusk');
    expect(getDayPhaseLabel(CANONICAL_PRAYER_ANCHORS.isha)).toBe('Isha Night');

    // Sun climbs highest at Dhuhr (lower Y in SVG coordinates)
    expect(dhuhr.celestial.sunY).toBeLessThan(sunrise.celestial.sunY);
    expect(dhuhr.celestial.sunY).toBeLessThan(asr.celestial.sunY);
    expect(dhuhr.celestial.sunY).toBeLessThan(maghrib.celestial.sunY);

    // Sun visible during daylight, hidden at Isha
    expect(dhuhr.celestial.sunOpacity).toBe(1);
    expect(dhuhr.celestial.moonOpacity).toBe(0);
    expect(dhuhr.palette.starsOpacity).toBe(0);
    expect(dhuhr.palette.mosqueGlow).toBe(0);

    // Night restores stars, crescent moon, and glowing mosque windows
    expect(fajr.palette.mosqueGlow).toBeGreaterThan(0.75);
    expect(maghrib.palette.mosqueGlow).toBeGreaterThan(0.8);
    expect(isha.celestial.sunOpacity).toBe(0);
    expect(isha.celestial.moonOpacity).toBeGreaterThan(0.8);
    expect(isha.palette.starsOpacity).toBeGreaterThan(0.8);
    expect(LANDSCAPE_STARS.length).toBe(42);
  });
});

describe('resolveBannerPrayerState (current prayer name, period, countdown & 5-segment progress)', () => {
  const ammanSchedule: PrayerWindowDto[] = [
    {
      prayer: 'fajr',
      window_start: '2026-12-22T05:14:00+03:00',
      window_end: '2026-12-22T06:39:00+03:00',
      log: null,
    },
    {
      prayer: 'dhuhr',
      window_start: '2026-12-22T12:30:00+03:00',
      window_end: '2026-12-22T15:00:00+03:00',
      log: null,
    },
    {
      prayer: 'asr',
      window_start: '2026-12-22T15:00:00+03:00',
      window_end: '2026-12-22T17:30:00+03:00',
      log: null,
    },
    {
      prayer: 'maghrib',
      window_start: '2026-12-22T17:30:00+03:00',
      window_end: '2026-12-22T19:22:00+03:00',
      log: null,
    },
    {
      prayer: 'isha',
      window_start: '2026-12-22T19:22:00+03:00',
      window_end: '2026-12-23T05:14:00+03:00',
      log: null,
    },
  ];

  it('resolves active midday prayer, 5-segment live progress, and countdown without prayer name', () => {
    // Midpoint of Dhuhr (12:30 -> 15:00 is 150m; 13:45 is 75m = 0.5; 1h 15m left)
    const midDhuhrMs = Date.parse('2026-12-22T13:45:00+03:00');
    const state24 = resolveBannerPrayerState({
      prayers: ammanSchedule,
      nowMs: midDhuhrMs,
      timezone: 'Asia/Amman',
      use24Hour: true,
      isToday: true,
      selectedDate: '2026-12-22',
    });

    expect(state24).toEqual({
      kind: 'active',
      title: 'Dhuhr',
      periodText: '12:30 – 15:00',
      countdownText: '1h 15m left',
      isActivePrayerLogged: false,
      progress: 0.5,
      segmentProgresses: [1, 0.5, 0, 0, 0],
      activeSegmentIndex: 1,
      prayer: 'dhuhr',
    });
    expect(state24.countdownText).not.toContain('Dhuhr');
  });

  it('hides countdownText once the active prayer is logged while keeping title, period & segments', () => {
    const ishaMs = Date.parse('2026-12-22T22:02:00+03:00');

    // Unlogged active Isha -> countdownText shown, isActivePrayerLogged = false
    const unloggedState = resolveBannerPrayerState({
      prayers: ammanSchedule,
      nowMs: ishaMs,
      timezone: 'Asia/Amman',
      use24Hour: true,
      isToday: true,
      selectedDate: '2026-12-22',
    });
    expect(unloggedState.kind).toBe('active');
    expect(unloggedState.title).toBe('Isha');
    expect(unloggedState.periodText).toBe('19:22 – 05:14');
    expect(unloggedState.countdownText).toBe('7h 12m left');
    expect(unloggedState.isActivePrayerLogged).toBe(false);
    expect(unloggedState.activeSegmentIndex).toBe(4);
    expect(unloggedState.segmentProgresses.slice(0, 4)).toEqual([1, 1, 1, 1]);
    expect(unloggedState.segmentProgresses[4]).toBeCloseTo(160 / 592, 4);

    // Logged active Isha -> countdownText hidden (null), isActivePrayerLogged = true,
    // title, periodText, and 5-segment live progress all remain intact
    const loggedSchedule: PrayerWindowDto[] = ammanSchedule.map((item) =>
      item.prayer === 'isha'
        ? {
            ...item,
            log: {
              id: 'log-isha-1',
              user_id: 'u1',
              prayer_date: '2026-12-22',
              prayer: 'isha',
              prayed_at: '2026-12-22T20:15:00+03:00',
              logged_at: '2026-12-22T20:15:00+03:00',
              window_start: item.window_start,
              window_end: item.window_end,
              is_late: false,
            },
          }
        : item
    );

    const loggedState = resolveBannerPrayerState({
      prayers: loggedSchedule,
      nowMs: ishaMs,
      timezone: 'Asia/Amman',
      use24Hour: true,
      isToday: true,
      selectedDate: '2026-12-22',
    });
    expect(loggedState.kind).toBe('active');
    expect(loggedState.title).toBe('Isha');
    expect(loggedState.periodText).toBe('19:22 – 05:14');
    expect(loggedState.countdownText).toBeNull();
    expect(loggedState.isActivePrayerLogged).toBe(true);
    expect(loggedState.activeSegmentIndex).toBe(4);
    expect(loggedState.segmentProgresses).toEqual(unloggedState.segmentProgresses);
    expect(loggedState.progress).toBe(unloggedState.progress);

    // Defensively hides countdownText if a between-prayers upcoming prayer already has a log
    const loggedUpcomingSchedule: PrayerWindowDto[] = ammanSchedule.map((item) =>
      item.prayer === 'dhuhr'
        ? {
            ...item,
            log: {
              id: 'log-dhuhr-1',
              user_id: 'u1',
              prayer_date: '2026-12-22',
              prayer: 'dhuhr',
              prayed_at: '2026-12-22T12:30:00+03:00',
              logged_at: '2026-12-22T12:30:00+03:00',
              window_start: item.window_start,
              window_end: item.window_end,
              is_late: false,
            },
          }
        : item
    );
    const loggedGap = resolveBannerPrayerState({
      prayers: loggedUpcomingSchedule,
      nowMs: Date.parse('2026-12-22T09:00:00+03:00'),
      timezone: 'Asia/Amman',
      use24Hour: true,
      isToday: true,
    });
    expect(loggedGap.kind).toBe('upcoming');
    expect(loggedGap.title).toBe('Next: Dhuhr');
    expect(loggedGap.periodText).toBe('12:30 – 15:00');
    expect(loggedGap.countdownText).toBeNull();
    expect(loggedGap.isActivePrayerLogged).toBe(false);
    expect(loggedGap.segmentProgresses).toEqual([1, 0, 0, 0, 0]);
  });

  it('resolves active Fajr and overnight Isha in 12h/24h with accurate segment progresses', () => {
    // During Fajr (05:14 -> 06:39 = 85m; at 05:56:30 it is exactly 50%)
    const midFajr = resolveBannerPrayerState({
      prayers: ammanSchedule,
      nowMs: Date.parse('2026-12-22T05:56:30+03:00'),
      timezone: 'Asia/Amman',
      use24Hour: true,
      isToday: true,
      selectedDate: '2026-12-22',
    });
    expect(midFajr.kind).toBe('active');
    expect(midFajr.title).toBe('Fajr');
    expect(midFajr.periodText).toBe('05:14 – 06:39');
    expect(midFajr.countdownText).toBe('43m left');
    expect(midFajr.countdownText).not.toContain('Fajr');
    expect(midFajr.activeSegmentIndex).toBe(0);
    expect(midFajr.segmentProgresses[0]).toBeCloseTo(0.5, 4);
    expect(midFajr.segmentProgresses.slice(1)).toEqual([0, 0, 0, 0]);

    // Overnight Isha formatted in 12h clock (22:02 -> 7h 12m left)
    const ishaMs = Date.parse('2026-12-22T22:02:00+03:00');
    const state12 = resolveBannerPrayerState({
      prayers: ammanSchedule,
      nowMs: ishaMs,
      timezone: 'Asia/Amman',
      use24Hour: false,
      isToday: true,
      selectedDate: '2026-12-22',
    });

    expect(state12.kind).toBe('active');
    expect(state12.title).toBe('Isha');
    expect(state12.periodText).toBe('7:22 PM – 5:14 AM');
    expect(state12.countdownText).toBe('7h 12m left');
    expect(state12.countdownText).not.toContain('Isha');
    expect(state12.prayer).toBe('isha');
    expect(state12.activeSegmentIndex).toBe(4);
    expect(state12.segmentProgresses.slice(0, 4)).toEqual([1, 1, 1, 1]);
    expect(state12.segmentProgresses[4]).toBeCloseTo(160 / 592, 4);
    expect(state12.progress).toBe(state12.segmentProgresses[4]);
  });

  it('clamps active progress at exact boundaries and formats < 1m countdown cleanly', () => {
    const exactStart = resolveBannerPrayerState({
      prayers: ammanSchedule,
      nowMs: Date.parse('2026-12-22T12:30:00+03:00'),
      timezone: 'Asia/Amman',
      isToday: true,
    });
    expect(exactStart.kind).toBe('active');
    expect(exactStart.title).toBe('Dhuhr');
    expect(exactStart.progress).toBe(0);
    expect(exactStart.activeSegmentIndex).toBe(1);
    expect(exactStart.segmentProgresses).toEqual([1, 0, 0, 0, 0]);
    expect(exactStart.countdownText).toBe('2h 30m left');

    // 30 seconds before Dhuhr ends -> "< 1m left"
    const nearEnd = resolveBannerPrayerState({
      prayers: ammanSchedule,
      nowMs: Date.parse('2026-12-22T14:59:30+03:00'),
      timezone: 'Asia/Amman',
      isToday: true,
    });
    expect(nearEnd.kind).toBe('active');
    expect(nearEnd.title).toBe('Dhuhr');
    expect(nearEnd.countdownText).toBe('< 1m left');
    expect(nearEnd.progress).toBeGreaterThan(0.99);
    expect(nearEnd.progress).toBeLessThanOrEqual(1);
    expect(nearEnd.segmentProgresses[0]).toBe(1);
    expect(nearEnd.segmentProgresses[1]).toBe(nearEnd.progress);
    expect(nearEnd.segmentProgresses.slice(2)).toEqual([0, 0, 0]);

    // At exact Dhuhr end = Asr start, transitions immediately into Asr at 0 progress
    const exactAsrStart = resolveBannerPrayerState({
      prayers: ammanSchedule,
      nowMs: Date.parse('2026-12-22T15:00:00+03:00'),
      timezone: 'Asia/Amman',
      isToday: true,
    });
    expect(exactAsrStart.kind).toBe('active');
    expect(exactAsrStart.title).toBe('Asr');
    expect(exactAsrStart.activeSegmentIndex).toBe(2);
    expect(exactAsrStart.segmentProgresses).toEqual([1, 1, 0, 0, 0]);
    expect(exactAsrStart.countdownText).toBe('2h 30m left');
  });

  it('handles pre-Fajr and Sunrise→Dhuhr gaps with segments and countdown without prayer name', () => {
    // Pre-Fajr (after midnight, before Fajr start: 3h 14m until 05:14)
    const preFajr = resolveBannerPrayerState({
      prayers: ammanSchedule,
      nowMs: Date.parse('2026-12-22T02:00:00+03:00'),
      timezone: 'Asia/Amman',
      use24Hour: true,
      isToday: true,
    });
    expect(preFajr).toEqual({
      kind: 'upcoming',
      title: 'Next: Fajr',
      periodText: '05:14 – 06:39',
      countdownText: 'in 3h 14m',
      isActivePrayerLogged: false,
      progress: 0,
      segmentProgresses: [0, 0, 0, 0, 0],
      activeSegmentIndex: null,
      prayer: 'fajr',
    });
    expect(preFajr.countdownText).not.toContain('Fajr');

    // After Sunrise (Fajr window_end) before Dhuhr start: Fajr segment=1, others=0
    const morningGap = resolveBannerPrayerState({
      prayers: ammanSchedule,
      nowMs: Date.parse('2026-12-22T09:00:00+03:00'),
      timezone: 'Asia/Amman',
      use24Hour: false,
      isToday: true,
    });
    expect(morningGap).toEqual({
      kind: 'upcoming',
      title: 'Next: Dhuhr',
      periodText: '12:30 PM – 3:00 PM',
      countdownText: 'in 3h 30m',
      isActivePrayerLogged: false,
      progress: 0,
      segmentProgresses: [1, 0, 0, 0, 0],
      activeSegmentIndex: null,
      prayer: 'dhuhr',
    });
    expect(morningGap.countdownText).not.toContain('Dhuhr');

    // 20 seconds before Dhuhr starts -> "in < 1m"
    const rightBeforeDhuhr = resolveBannerPrayerState({
      prayers: ammanSchedule,
      nowMs: Date.parse('2026-12-22T12:29:40+03:00'),
      timezone: 'Asia/Amman',
      isToday: true,
    });
    expect(rightBeforeDhuhr.countdownText).toBe('in < 1m');
    expect(rightBeforeDhuhr.segmentProgresses).toEqual([1, 0, 0, 0, 0]);
  });

  it('returns Day Complete with all 5 segments filled and null countdown when all windows elapsed', () => {
    const afterAll = resolveBannerPrayerState({
      prayers: ammanSchedule,
      nowMs: Date.parse('2026-12-23T05:14:00+03:00'),
      timezone: 'Asia/Amman',
      isToday: true,
    });
    expect(afterAll).toEqual({
      kind: 'all_passed',
      title: 'Day Complete',
      periodText: null,
      countdownText: null,
      isActivePrayerLogged: false,
      progress: 1,
      segmentProgresses: [1, 1, 1, 1, 1],
      activeSegmentIndex: null,
      prayer: null,
    });
  });

  it('handles non-today past and future dates with [1..1] / [0..0] segments and null countdown', () => {
    const nowMs = Date.parse('2026-12-22T14:00:00+03:00');

    const pastDay = resolveBannerPrayerState({
      prayers: ammanSchedule,
      nowMs,
      timezone: 'Asia/Amman',
      isToday: false,
      selectedDate: '2026-12-21',
    });
    expect(pastDay).toEqual({
      kind: 'past_date',
      title: 'Past Schedule',
      periodText: 'Mon, Dec 21',
      countdownText: null,
      isActivePrayerLogged: false,
      progress: 1,
      segmentProgresses: [1, 1, 1, 1, 1],
      activeSegmentIndex: null,
      prayer: null,
    });

    const futureDay = resolveBannerPrayerState({
      prayers: ammanSchedule,
      nowMs,
      timezone: 'Asia/Amman',
      isToday: false,
      selectedDate: '2026-12-23',
    });
    expect(futureDay).toEqual({
      kind: 'future_date',
      title: 'Upcoming Schedule',
      periodText: 'Wed, Dec 23',
      countdownText: null,
      isActivePrayerLogged: false,
      progress: 0,
      segmentProgresses: [0, 0, 0, 0, 0],
      activeSegmentIndex: null,
      prayer: null,
    });
  });

  it('gracefully falls back on null, empty, or malformed schedules', () => {
    const nowMs = Date.parse('2026-12-22T14:00:00+03:00');

    expect(
      resolveBannerPrayerState({
        prayers: null,
        nowMs,
        timezone: 'Asia/Amman',
        isToday: true,
      })
    ).toEqual({
      kind: 'empty',
      title: 'Prayer Schedule',
      periodText: null,
      countdownText: null,
      isActivePrayerLogged: false,
      progress: 0,
      segmentProgresses: [0, 0, 0, 0, 0],
      activeSegmentIndex: null,
      prayer: null,
    });

    expect(
      resolveBannerPrayerState({
        prayers: [],
        nowMs,
        timezone: 'Asia/Amman',
        isToday: true,
      })
    ).toEqual({
      kind: 'empty',
      title: 'Prayer Schedule',
      periodText: null,
      countdownText: null,
      isActivePrayerLogged: false,
      progress: 0,
      segmentProgresses: [0, 0, 0, 0, 0],
      activeSegmentIndex: null,
      prayer: null,
    });

    expect(
      formatPrayerPeriod(
        '2026-12-22T16:22:00Z',
        '2026-12-23T02:14:00Z',
        'Asia/Amman',
        true
      )
    ).toBe('19:22 – 05:14');
    expect(
      formatPrayerPeriod(
        '2026-12-22T16:22:00Z',
        '2026-12-23T02:14:00Z',
        'Asia/Amman',
        false
      )
    ).toBe('7:22 PM – 5:14 AM');
  });
});
