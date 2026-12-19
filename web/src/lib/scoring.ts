import type { DecayCurve, GroupScoringConfig, PrayerName, PrayerScoringRule, ScoreStep } from '../types/api';

export type CurveKind =
  | 'linear'
  | 'early_drop'
  | 'late_drop'
  | 'custom_power'
  | 'stepped'
  | 'flat';

export const CURVE_KIND_LABELS: Record<CurveKind, string> = {
  linear: 'Linear',
  early_drop: 'Early Drop',
  late_drop: 'Late Drop',
  custom_power: 'Custom Power',
  stepped: 'Stepped Tiers',
  flat: 'Flat',
};

export const CURVE_KINDS: readonly CurveKind[] = [
  'linear',
  'early_drop',
  'late_drop',
  'custom_power',
  'stepped',
  'flat',
] as const;

export function getCurveKind(curve: DecayCurve): CurveKind {
  switch (curve.type) {
    case 'linear':
      return 'linear';
    case 'flat':
      return 'flat';
    case 'stepped':
      return 'stepped';
    case 'power':
      if (curve.exponent === 0.5) return 'early_drop';
      if (curve.exponent === 2.0) return 'late_drop';
      return 'custom_power';
  }
}

export function formatCurveLabel(curve: DecayCurve): string {
  switch (curve.type) {
    case 'linear':
      return 'Linear';
    case 'flat':
      return 'Flat';
    case 'stepped':
      return 'Stepped';
    case 'power':
      return `Power (${curve.exponent})`;
  }
}

export function defaultStepsForRule(rule: PrayerScoringRule): ScoreStep[] {
  return [
    { within_minutes: 15, points: rule.max_points },
    { within_minutes: 45, points: Math.floor((rule.max_points + rule.min_points) / 2) },
    { within_minutes: 90, points: rule.min_points },
  ];
}

export function defaultScoringConfig(): GroupScoringConfig {
  const std: PrayerScoringRule = {
    max_points: 100,
    min_points: 20,
    grace_minutes: 15,
    curve: { type: 'linear' },
  };
  return {
    fajr: { max_points: 150, min_points: 30, grace_minutes: 15, curve: { type: 'linear' } },
    dhuhr: { ...std },
    asr: { ...std },
    maghrib: { ...std },
    isha: { ...std },
    late_points: 0,
  };
}

export function getRuleForPrayer(config: GroupScoringConfig, prayer: PrayerName): PrayerScoringRule {
  return config[prayer];
}

export function setRuleForPrayer(
  config: GroupScoringConfig,
  prayer: PrayerName,
  rule: PrayerScoringRule
): GroupScoringConfig {
  return { ...config, [prayer]: rule };
}

/**
 * Mirrors the Rust backend and Android `previewPoints` scoring logic for live preview
 * in the Admin scoring editor.
 */
export function previewPoints(
  rule: PrayerScoringRule,
  windowMinutes: number,
  elapsedMinutes: number
): number {
  if (elapsedMinutes <= 0) return rule.max_points;
  if (windowMinutes <= 0) return rule.min_points;

  const curve = rule.curve;
  switch (curve.type) {
    case 'flat':
      return rule.max_points;
    case 'stepped': {
      const sorted = [...curve.steps].sort((a, b) => a.within_minutes - b.within_minutes);
      const match = sorted.find((step) => elapsedMinutes <= step.within_minutes);
      return match ? match.points : rule.min_points;
    }
    case 'linear':
    case 'power': {
      if (elapsedMinutes <= rule.grace_minutes || rule.grace_minutes >= windowMinutes) {
        return rule.max_points;
      }
      const effective = Math.max(1, windowMinutes - rule.grace_minutes);
      const progress = Math.min(1, Math.max(0, (elapsedMinutes - rule.grace_minutes) / effective));
      const curved = curve.type === 'power' ? Math.pow(progress, curve.exponent) : progress;
      const span = rule.max_points - rule.min_points;
      const raw = Math.round(rule.max_points - span * curved);
      return Math.min(rule.max_points, Math.max(rule.min_points, raw));
    }
  }
}

export interface PreviewCheckpoint {
  minutes: number;
  label: string;
  points: number;
}

export function buildPreviewCheckpoints(
  rule: PrayerScoringRule,
  sampleWindow = 90
): PreviewCheckpoint[] {
  const uniqueMinutes = Array.from(
    new Set([0, rule.grace_minutes, 30, 60, sampleWindow])
  ).sort((a, b) => a - b);

  return uniqueMinutes.map((m) => ({
    minutes: m,
    label: m === sampleWindow ? 'End' : `${m}m`,
    points: previewPoints(rule, sampleWindow, m),
  }));
}

export function formatScoringPreviewLine(rule: PrayerScoringRule, sampleWindow = 90): string {
  const parts = buildPreviewCheckpoints(rule, sampleWindow).map(
    (cp) => `${cp.label}: ${cp.points}`
  );
  return `Preview (${sampleWindow}m window): ${parts.join(' | ')}`;
}
