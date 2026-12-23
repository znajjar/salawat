import { describe, expect, it } from 'vitest';
import {
  DEFAULT_DAY_COMPLETION_BONUS,
  DEFAULT_STREAK_MULTIPLIER_START_PCT,
  DEFAULT_STREAK_MULTIPLIER_STEP_PCT,
  applyMultiplierPoints,
  buildPreviewCheckpoints,
  buildWeeklyMultiplierCurve,
  defaultScoringConfig,
  formatMultiplier,
  formatMultiplierPct,
  formatScoringPreviewLine,
  getCurveKind,
  normalizeScoringConfig,
  previewPoints,
  weeklyMultiplierPct,
} from '../scoring';
import type { PrayerScoringRule } from '../../types/api';

describe('scoring preview (parity with Android ScoringPreviewTest)', () => {
  it('computes linear preview respecting grace and window end', () => {
    const rule: PrayerScoringRule = {
      max_points: 100,
      min_points: 20,
      grace_minutes: 15,
      curve: { type: 'linear' },
    };
    expect(previewPoints(rule, 75, 0)).toBe(100);
    expect(previewPoints(rule, 75, 15)).toBe(100);
    expect(previewPoints(rule, 75, 45)).toBe(60);
    expect(previewPoints(rule, 75, 75)).toBe(20);
  });

  it('computes stepped preview by picking first matching sorted tier', () => {
    const rule: PrayerScoringRule = {
      max_points: 150,
      min_points: 10,
      grace_minutes: 0,
      curve: {
        type: 'stepped',
        steps: [
          { within_minutes: 45, points: 80 },
          { within_minutes: 15, points: 150 },
        ],
      },
    };
    expect(previewPoints(rule, 90, 10)).toBe(150);
    expect(previewPoints(rule, 90, 30)).toBe(80);
    expect(previewPoints(rule, 90, 70)).toBe(10);
  });

  it('computes flat and power curves accurately', () => {
    const flatRule: PrayerScoringRule = {
      max_points: 100,
      min_points: 20,
      grace_minutes: 15,
      curve: { type: 'flat' },
    };
    expect(previewPoints(flatRule, 90, 89)).toBe(100);

    const earlyDrop: PrayerScoringRule = {
      max_points: 100,
      min_points: 20,
      grace_minutes: 0,
      curve: { type: 'power', exponent: 0.5 },
    };
    const lateDrop: PrayerScoringRule = {
      max_points: 100,
      min_points: 20,
      grace_minutes: 0,
      curve: { type: 'power', exponent: 2.0 },
    };

    // At halfway (45/90), earlyDrop drops faster than lateDrop
    expect(previewPoints(earlyDrop, 90, 45)).toBeLessThan(60);
    expect(previewPoints(lateDrop, 90, 45)).toBeGreaterThan(60);
    expect(getCurveKind(earlyDrop.curve)).toBe('early_drop');
    expect(getCurveKind(lateDrop.curve)).toBe('late_drop');
    expect(getCurveKind({ type: 'power', exponent: 1.5 })).toBe('custom_power');
  });

  it('builds deduplicated sorted 90m preview checkpoints', () => {
    const rule: PrayerScoringRule = {
      max_points: 100,
      min_points: 20,
      grace_minutes: 30, // overlaps checkpoint 30
      curve: { type: 'linear' },
    };
    const checkpoints = buildPreviewCheckpoints(rule, 90);
    expect(checkpoints.map((c) => c.label)).toEqual(['0m', '30m', '60m', 'End']);
    expect(formatScoringPreviewLine(rule, 90)).toBe(
      'Preview (90m window): 0m: 100 | 30m: 100 | 60m: 60 | End: 20'
    );
  });

  it('normalizes legacy scoring configs with canonical streak bonus and multiplier defaults', () => {
    const base = defaultScoringConfig();
    expect(base.day_completion_bonus).toBe(DEFAULT_DAY_COMPLETION_BONUS);
    expect(base.streak_multiplier_start_pct).toBe(DEFAULT_STREAK_MULTIPLIER_START_PCT);
    expect(base.streak_multiplier_step_pct).toBe(DEFAULT_STREAK_MULTIPLIER_STEP_PCT);

    const legacy = {
      fajr: base.fajr,
      dhuhr: base.dhuhr,
      asr: base.asr,
      maghrib: base.maghrib,
      isha: base.isha,
      late_points: 10,
    };
    const normalized = normalizeScoringConfig(legacy);
    expect(normalized.late_points).toBe(10);
    expect(normalized.day_completion_bonus).toBe(50);
    expect(normalized.streak_multiplier_start_pct).toBe(150);
    expect(normalized.streak_multiplier_step_pct).toBe(10);
  });

  it('computes the Sun–Sat weekly multiplier curve and integer half-up scaled points', () => {
    // Default curve: Sun 1.0x, Mon 1.5x, Tue 1.6x, ..., Sat 2.0x
    expect(weeklyMultiplierPct(0, 150, 10)).toBe(100);
    expect(weeklyMultiplierPct(1, 150, 10)).toBe(150);
    expect(weeklyMultiplierPct(2, 150, 10)).toBe(160);
    expect(weeklyMultiplierPct(6, 150, 10)).toBe(200);

    const curve = buildWeeklyMultiplierCurve(150, 10);
    expect(curve.map((p) => p.weekday)).toEqual(['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat']);
    expect(curve.map((p) => formatMultiplierPct(p.multiplierPct))).toEqual([
      '1.0×',
      '1.5×',
      '1.6×',
      '1.7×',
      '1.8×',
      '1.9×',
      '2.0×',
    ]);
    expect(curve[0].isBoosted).toBe(false);
    expect(curve[1].isBoosted).toBe(true);

    // Disabled multiplier (100% start, 0% step) stays 1.0x all week
    const disabled = buildWeeklyMultiplierCurve(100, 0);
    expect(disabled.every((p) => p.multiplierPct === 100 && !p.isBoosted)).toBe(true);

    // Formatting hundredths and rounding half-up
    expect(formatMultiplierPct(125)).toBe('1.25×');
    expect(formatMultiplier(1.7)).toBe('1.7×');
    expect(applyMultiplierPoints(100, 150)).toBe(150);
    expect(applyMultiplierPoints(95, 150)).toBe(143); // 142.5 rounds half-up to 143
    expect(applyMultiplierPoints(100, 200)).toBe(200);
  });
});
