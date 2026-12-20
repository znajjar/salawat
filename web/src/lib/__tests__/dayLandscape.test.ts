import { describe, expect, it } from 'vitest';
import {
  CANONICAL_PRAYER_ANCHORS,
  computeDayLandscapeFrame,
  extractPrayerAnchors,
  getDayPhaseLabel,
  LANDSCAPE_STARS,
} from '../dayLandscape';
import type { PrayerScheduleItemDto, PrayerScoringRule } from '../../types/api';

const DUMMY_RULE: PrayerScoringRule = {
  max_points: 100,
  min_points: 20,
  grace_minutes: 15,
  curve: { type: 'linear' },
};

function makeSchedule(timezoneOffset: string, times: Record<string, [string, string]>): PrayerScheduleItemDto[] {
  return (['fajr', 'dhuhr', 'asr', 'maghrib', 'isha'] as const).map((prayer) => ({
    prayer,
    window_start: `2026-12-20T${times[prayer][0]}:00${timezoneOffset}`,
    window_end: `2026-12-20T${times[prayer][1]}:00${timezoneOffset}`,
    rule: DUMMY_RULE,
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
