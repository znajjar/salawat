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

export const DEFAULT_DAY_COMPLETION_BONUS = 50;
export const MAX_DAY_COMPLETION_BONUS = 100_000;
export const DEFAULT_STREAK_MULTIPLIER_START_PCT = 150;
export const MIN_STREAK_MULTIPLIER_START_PCT = 100;
export const MAX_STREAK_MULTIPLIER_START_PCT = 1000;
export const DEFAULT_STREAK_MULTIPLIER_STEP_PCT = 10;
export const MAX_STREAK_MULTIPLIER_STEP_PCT = 500;

export const WEEKDAY_SHORT_LABELS = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'] as const;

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
    day_completion_bonus: DEFAULT_DAY_COMPLETION_BONUS,
    streak_multiplier_start_pct: DEFAULT_STREAK_MULTIPLIER_START_PCT,
    streak_multiplier_step_pct: DEFAULT_STREAK_MULTIPLIER_STEP_PCT,
  };
}

/**
 * Normalizes a server or cached GroupScoringConfig so optional streak fields always have
 * canonical defaults and consistent key order for dirty checking.
 */
export function normalizeScoringConfig(
  config: Partial<GroupScoringConfig> & Pick<GroupScoringConfig, PrayerName | 'late_points'>
): GroupScoringConfig {
  return {
    fajr: config.fajr,
    dhuhr: config.dhuhr,
    asr: config.asr,
    maghrib: config.maghrib,
    isha: config.isha,
    late_points: config.late_points,
    day_completion_bonus:
      typeof config.day_completion_bonus === 'number' && Number.isFinite(config.day_completion_bonus)
        ? config.day_completion_bonus
        : DEFAULT_DAY_COMPLETION_BONUS,
    streak_multiplier_start_pct:
      typeof config.streak_multiplier_start_pct === 'number' &&
      Number.isFinite(config.streak_multiplier_start_pct)
        ? config.streak_multiplier_start_pct
        : DEFAULT_STREAK_MULTIPLIER_START_PCT,
    streak_multiplier_step_pct:
      typeof config.streak_multiplier_step_pct === 'number' &&
      Number.isFinite(config.streak_multiplier_step_pct)
        ? config.streak_multiplier_step_pct
        : DEFAULT_STREAK_MULTIPLIER_STEP_PCT,
  };
}

/**
 * Mirrors the backend weekly streak multiplier schedule (percentage integer, e.g. 150 = 1.5x).
 * Resets every Sunday (weekPriorCompletedDays = 0 -> 100%).
 */
export function weeklyMultiplierPct(
  weekPriorCompletedDays: number,
  startPct: number = DEFAULT_STREAK_MULTIPLIER_START_PCT,
  stepPct: number = DEFAULT_STREAK_MULTIPLIER_STEP_PCT
): number {
  if (weekPriorCompletedDays <= 0) return 100;
  return startPct + (weekPriorCompletedDays - 1) * stepPct;
}

export interface WeeklyMultiplierPoint {
  dayIndex: number;
  weekday: string;
  multiplierPct: number;
  multiplier: number;
  isBoosted: boolean;
}

export function buildWeeklyMultiplierCurve(
  startPct: number = DEFAULT_STREAK_MULTIPLIER_START_PCT,
  stepPct: number = DEFAULT_STREAK_MULTIPLIER_STEP_PCT
): WeeklyMultiplierPoint[] {
  return WEEKDAY_SHORT_LABELS.map((weekday, dayIndex) => {
    const multiplierPct = weeklyMultiplierPct(dayIndex, startPct, stepPct);
    return {
      dayIndex,
      weekday,
      multiplierPct,
      multiplier: multiplierPct / 100,
      isBoosted: multiplierPct > 100,
    };
  });
}

export function formatMultiplierPct(multiplierPct: number): string {
  const rounded = Math.round(multiplierPct);
  const val = rounded / 100;
  return `${rounded % 10 === 0 ? val.toFixed(1) : val.toFixed(2)}×`;
}

export function formatMultiplier(multiplier: number): string {
  if (!Number.isFinite(multiplier)) return '1.0×';
  return formatMultiplierPct(Math.round(multiplier * 100));
}

/**
 * Applies integer half-up multiplier scaling matching backend `(base * pct + 50) / 100`.
 */
export function applyMultiplierPoints(basePoints: number, multiplierPct: number): number {
  return Math.floor((basePoints * multiplierPct + 50) / 100);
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
