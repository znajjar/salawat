import { describe, expect, it } from 'vitest';
import {
  buildPreviewCheckpoints,
  formatScoringPreviewLine,
  getCurveKind,
  previewPoints,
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
});
