import type {
  PrayerScheduleItemDto,
  PrayerWindowDto,
  ResolvedTimeFormat,
  TimeFormatMode,
} from '../types/api';

interface ZonedParts {
  year: number;
  month: number;
  day: number;
  hour: number;
  minute: number;
  second: number;
}

function pad2(n: number): string {
  return String(n).padStart(2, '0');
}

function safeTimezone(zone: string | undefined | null): string {
  const candidate = zone?.trim();
  if (!candidate) return 'UTC';
  try {
    new Intl.DateTimeFormat('en-US', { timeZone: candidate }).format(new Date(0));
    return candidate;
  } catch {
    try {
      return Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC';
    } catch {
      return 'UTC';
    }
  }
}

function extractZonedParts(epochMs: number, zone: string): ZonedParts {
  const tz = safeTimezone(zone);
  const fmt = new Intl.DateTimeFormat('en-US', {
    timeZone: tz,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hourCycle: 'h23',
  });
  const parts = fmt.formatToParts(new Date(epochMs));
  const num = (type: string) => Number(parts.find((p) => p.type === type)?.value ?? 0);
  const rawHour = num('hour');
  return {
    year: num('year'),
    month: num('month'),
    day: num('day'),
    hour: rawHour === 24 ? 0 : rawHour,
    minute: num('minute'),
    second: num('second'),
  };
}

/**
 * Returns timezone offset in milliseconds (local - UTC) at a given UTC instant.
 */
function getOffsetMsAtInstant(epochMs: number, zone: string): number {
  const alignedSecMs = Math.floor(epochMs / 1000) * 1000;
  const p = extractZonedParts(alignedSecMs, zone);
  const localAsUtc = Date.UTC(p.year, p.month - 1, p.day, p.hour, p.minute, p.second);
  return localAsUtc - alignedSecMs;
}

/**
 * Converts a wall-clock local time in `zone` to a UTC epoch timestamp (ms),
 * staying accurate across DST fall-back overlaps (earliest occurrence) and
 * spring-forward gaps (stepping forward past the gap, matching ZonedDateTime.of).
 */
export function zonedLocalToUtcMs(
  year: number,
  month: number,
  day: number,
  hour: number,
  minute: number,
  second: number,
  zone: string
): number {
  const tz = safeTimezone(zone);
  const guessUtc = Date.UTC(year, month - 1, day, hour, minute, second);
  const offset1 = getOffsetMsAtInstant(guessUtc, tz);
  const epoch1 = guessUtc - offset1;
  const offset2 = getOffsetMsAtInstant(epoch1, tz);
  const epoch2 = guessUtc - offset2;
  if (offset2 === offset1) {
    const offsetEarlier = getOffsetMsAtInstant(epoch1 - 3_600_000, tz);
    if (offsetEarlier > offset1) {
      const earlier = guessUtc - offsetEarlier;
      const p = extractZonedParts(earlier, tz);
      if (
        p.year === year &&
        p.month === month &&
        p.day === day &&
        p.hour === hour &&
        p.minute === minute &&
        p.second === second
      ) {
        return earlier;
      }
    }
    return epoch2;
  }
  const offset3 = getOffsetMsAtInstant(epoch2, tz);
  if (offset3 === offset2) {
    return epoch2;
  }
  return Math.max(epoch1, epoch2);
}

function zonedWallClockToEpochMs(
  year: number,
  month: number,
  day: number,
  hour: number,
  minute: number,
  second: number,
  zone: string
): number {
  return zonedLocalToUtcMs(year, month, day, hour, minute, second, zone);
}

/**
 * Formats a UTC instant in `zone` as strict RFC 3339 with explicit seconds and offset (or Z for UTC).
 */
export function formatInstantInZoneRfc3339(epochMs: number, zone: string): string {
  const tz = safeTimezone(zone);
  const p = extractZonedParts(epochMs, tz);
  const offsetMs = getOffsetMsAtInstant(epochMs, tz);
  const offsetMin = Math.round(offsetMs / 60000);

  let offsetSuffix = 'Z';
  if (offsetMin !== 0) {
    const sign = offsetMin >= 0 ? '+' : '-';
    const absMin = Math.abs(offsetMin);
    const hh = Math.floor(absMin / 60);
    const mm = absMin % 60;
    offsetSuffix = `${sign}${pad2(hh)}:${pad2(mm)}`;
  }

  return `${p.year}-${pad2(p.month)}-${pad2(p.day)}T${pad2(p.hour)}:${pad2(p.minute)}:${pad2(p.second)}${offsetSuffix}`;
}

export function parseYyyyMmDd(dateStr: string): { year: number; month: number; day: number } {
  const [y, m, d] = dateStr.split('-').map(Number);
  return { year: y, month: m, day: d };
}

export function shiftDate(dateStr: string, deltaDays: number): string {
  const { year, month, day } = parseYyyyMmDd(dateStr);
  const dt = new Date(Date.UTC(year, month - 1, day + deltaDays));
  return `${dt.getUTCFullYear()}-${pad2(dt.getUTCMonth() + 1)}-${pad2(dt.getUTCDate())}`;
}

export function getTodayInTimezone(timezone: string, now: Date = new Date()): string {
  const p = extractZonedParts(now.getTime(), timezone);
  return `${p.year}-${pad2(p.month)}-${pad2(p.day)}`;
}

export function getDateInTimezone(iso: string, timezone: string): string | null {
  const ms = Date.parse(iso);
  if (Number.isNaN(ms)) return null;
  const p = extractZonedParts(ms, timezone);
  return `${p.year}-${pad2(p.month)}-${pad2(p.day)}`;
}

/**
 * Resolves the initial prayed date for the log/edit time picker.
 * Unlogged prayers default to `prayerDate`; editing an existing log preserves its
 * local calendar date in `timezone`, clamped to `[prayerDate, max(prayerDate, todayInTz)]`.
 */
export function resolveInitialPrayedDate(
  prayerDate: string,
  existingPrayedAtIso: string | null | undefined,
  timezone: string,
  todayInTz: string
): string {
  if (!existingPrayedAtIso) return prayerDate;
  const existingDate = getDateInTimezone(existingPrayedAtIso, timezone);
  if (!existingDate) return prayerDate;
  const maxDate = todayInTz > prayerDate ? todayInTz : prayerDate;
  if (existingDate < prayerDate) return prayerDate;
  if (existingDate > maxDate) return maxDate;
  return existingDate;
}

export function getCurrentMonthInTimezone(timezone: string, now: Date = new Date()): string {
  const p = extractZonedParts(now.getTime(), timezone);
  return `${p.year}-${pad2(p.month)}`;
}

export function shiftMonth(monthStr: string, deltaMonths: number): string {
  const [y, m] = monthStr.split('-').map(Number);
  const dt = new Date(Date.UTC(y, m - 1 + deltaMonths, 1));
  return `${dt.getUTCFullYear()}-${pad2(dt.getUTCMonth() + 1)}`;
}

/**
 * Returns the final calendar date (`YYYY-MM-DD`) of a `YYYY-MM` month,
 * accurately handling 28/29/30/31-day months and leap years.
 */
export function getLastDayOfMonth(yearMonth: string): string {
  const [y, m] = yearMonth.split('-').map(Number);
  if (!y || !m) return `${yearMonth}-28`;
  const dt = new Date(Date.UTC(y, m, 0));
  return `${dt.getUTCFullYear()}-${pad2(dt.getUTCMonth() + 1)}-${pad2(dt.getUTCDate())}`;
}

export function canStepLeaderboardNextDay(currentDate: string, todayDate: string): boolean {
  return currentDate < todayDate;
}

export function canStepLeaderboardNextMonth(currentDate: string, todayDate: string): boolean {
  return currentDate.slice(0, 7) < todayDate.slice(0, 7);
}

/**
 * Steps the Leaderboard date by `deltaDays` (crossing month/year boundaries smoothly)
 * and strictly clamps the result so future dates beyond `todayDate` are never allowed.
 */
export function stepLeaderboardDay(
  currentDate: string,
  deltaDays: number,
  todayDate: string
): string {
  const candidate = shiftDate(currentDate, deltaDays);
  return candidate > todayDate ? todayDate : candidate;
}

/**
 * Jumps the Leaderboard by `deltaMonths`, landing on the last day of any past month
 * and clamping to `todayDate` when landing in (or attempting to move beyond) the current month.
 */
export function stepLeaderboardMonth(
  currentDate: string,
  deltaMonths: number,
  todayDate: string
): string {
  const clampedCurrent = currentDate > todayDate ? todayDate : currentDate;
  if (deltaMonths === 0) return clampedCurrent;

  const currentMonth = clampedCurrent.slice(0, 7);
  const todayMonth = todayDate.slice(0, 7);
  if (deltaMonths > 0 && currentMonth >= todayMonth) {
    return clampedCurrent;
  }

  const targetMonth = shiftMonth(currentMonth, deltaMonths);
  if (targetMonth >= todayMonth) {
    return todayDate;
  }
  return getLastDayOfMonth(targetMonth);
}

export function is24HourFromResolvedOptions(
  options: { hour12?: boolean; hourCycle?: string } | null | undefined
): boolean | null {
  if (!options) return null;
  if (typeof options.hour12 === 'boolean') {
    return !options.hour12;
  }
  if (options.hourCycle) {
    if (options.hourCycle === 'h23' || options.hourCycle === 'h24') return true;
    if (options.hourCycle === 'h11' || options.hourCycle === 'h12') return false;
  }
  return null;
}

export function getSystemPrefers24Hour(): boolean {
  try {
    const resolved = new Intl.DateTimeFormat(undefined, { hour: 'numeric' }).resolvedOptions();
    const fromOptions = is24HourFromResolvedOptions(resolved);
    if (fromOptions !== null) {
      return fromOptions;
    }
    const parts = new Intl.DateTimeFormat(undefined, {
      hour: 'numeric',
      minute: '2-digit',
      timeZone: 'UTC',
    }).formatToParts(new Date(Date.UTC(2026, 0, 1, 13, 0, 0)));
    return !parts.some((p) => p.type === 'dayPeriod');
  } catch {
    return true;
  }
}

export function resolveTimeFormat(
  mode: TimeFormatMode,
  systemPrefers24Hour: boolean
): ResolvedTimeFormat {
  if (mode === '12h') return '12h';
  if (mode === '24h') return '24h';
  return systemPrefers24Hour ? '24h' : '12h';
}

export function hour24To12(hour24: number): { hour12: number; period: 'AM' | 'PM' } {
  const h = ((Math.trunc(hour24) % 24) + 24) % 24;
  const period: 'AM' | 'PM' = h < 12 ? 'AM' : 'PM';
  const mod = h % 12;
  return { hour12: mod === 0 ? 12 : mod, period };
}

export function hour12To24(hour12: number, period: 'AM' | 'PM'): number {
  const clamped = Math.min(12, Math.max(1, Math.trunc(hour12)));
  if (period === 'AM') {
    return clamped === 12 ? 0 : clamped;
  }
  return clamped === 12 ? 12 : clamped + 12;
}

export function formatHourMinute(hour: number, minute: number, use24Hour: boolean): string {
  const safeHour = ((Math.trunc(hour) % 24) + 24) % 24;
  const safeMinute = ((Math.trunc(minute) % 60) + 60) % 60;
  if (use24Hour) {
    return `${pad2(safeHour)}:${pad2(safeMinute)}`;
  }
  const { hour12, period } = hour24To12(safeHour);
  return `${hour12}:${pad2(safeMinute)} ${period}`;
}

export function formatTimeInTimezone(
  iso: string,
  timezone: string,
  use24Hour = true
): string {
  const ms = Date.parse(iso);
  if (Number.isNaN(ms)) return iso;
  const p = extractZonedParts(ms, timezone);
  return formatHourMinute(p.hour, p.minute, use24Hour);
}

export function getTimePartsInTimezone(
  iso: string | null | undefined,
  timezone: string,
  fallbackNow: Date = new Date()
): { hour: number; minute: number } {
  const ms = iso ? Date.parse(iso) : NaN;
  const targetMs = Number.isNaN(ms) ? fallbackNow.getTime() : ms;
  const p = extractZonedParts(targetMs, timezone);
  return { hour: p.hour, minute: p.minute };
}

export function formatDateHeading(dateStr: string): string {
  const { year, month, day } = parseYyyyMmDd(dateStr);
  if (!year || !month || !day) return dateStr;
  const dt = new Date(Date.UTC(year, month - 1, day, 12, 0, 0));
  return new Intl.DateTimeFormat('en-US', {
    timeZone: 'UTC',
    weekday: 'short',
    month: 'short',
    day: 'numeric',
    year: 'numeric',
  }).format(dt);
}

export function formatShortMonthDay(dateStr: string): string {
  const { year, month, day } = parseYyyyMmDd(dateStr);
  if (!year || !month || !day) return dateStr;
  const dt = new Date(Date.UTC(year, month - 1, day, 12, 0, 0));
  return new Intl.DateTimeFormat('en-US', {
    timeZone: 'UTC',
    month: 'short',
    day: 'numeric',
  }).format(dt);
}

export function formatWeekdayShortMonthDay(dateStr: string, includeYear = false): string {
  const { year, month, day } = parseYyyyMmDd(dateStr);
  if (!year || !month || !day) return dateStr;
  const dt = new Date(Date.UTC(year, month - 1, day, 12, 0, 0));
  return new Intl.DateTimeFormat('en-US', {
    timeZone: 'UTC',
    weekday: 'short',
    month: 'short',
    day: 'numeric',
    ...(includeYear ? { year: 'numeric' } : {}),
  }).format(dt);
}

export function formatMonthToDateRange(dateStr: string): string {
  const { year, month, day } = parseYyyyMmDd(dateStr);
  if (!year || !month || !day) return dateStr;
  const dt = new Date(Date.UTC(year, month - 1, day, 12, 0, 0));
  const mon = new Intl.DateTimeFormat('en-US', {
    timeZone: 'UTC',
    month: 'short',
  }).format(dt);
  return day <= 1 ? `${mon} 1` : `${mon} 1–${day}`;
}

export function formatMonthHeading(monthStr: string): string {
  const [y, m] = monthStr.split('-').map(Number);
  if (!y || !m) return monthStr;
  const dt = new Date(Date.UTC(y, m - 1, 15, 12, 0, 0));
  return new Intl.DateTimeFormat('en-US', {
    timeZone: 'UTC',
    month: 'long',
    year: 'numeric',
  }).format(dt);
}

export function formatShortMonthHeading(monthStr: string): string {
  const [y, m] = monthStr.split('-').map(Number);
  if (!y || !m) return monthStr;
  const dt = new Date(Date.UTC(y, m - 1, 15, 12, 0, 0));
  return new Intl.DateTimeFormat('en-US', {
    timeZone: 'UTC',
    month: 'short',
    year: 'numeric',
  }).format(dt);
}

export interface BuildPrayedAtIsoInput {
  prayerDate: string; // YYYY-MM-DD (the prayer's schedule day)
  /** Optional explicit calendar date when the prayer was actually prayed (YYYY-MM-DD, defaults to prayerDate). */
  prayedDate?: string | null;
  hour: number; // 0..23
  minute: number; // 0..59
  timezone: string; // IANA timezone or 'UTC'
  windowStartIso?: string | null;
  windowEndIso?: string | null;
  /** Optional end of the prayer day (Isha window_end) to roll post-midnight same-day late times to prayerDate + 1. */
  dayEndIso?: string | null;
}

const POST_MIDNIGHT_LATE_MIN_LEAD_MS = 4 * 60 * 60 * 1000;
const YYYY_MM_DD_RE = /^\d{4}-\d{2}-\d{2}$/;

/**
 * Exact TypeScript port of Android PrayerTimeInput.kt (`buildPrayedAtIso`).
 *
 * Formats a user-selected (date, hour, minute) in the effective timezone as a strict RFC 3339
 * timestamp (always including seconds) and handles prayer time-picker edge cases:
 *  - Explicit later `prayedDate > prayerDate`: builds directly on `prayedDate` without post-midnight rollover.
 *  - Post-midnight Isha (same prayerDate): rolls forward to `prayerDate + 1` if inside [windowStart, windowEnd].
 *  - Post-midnight same-day late prayers: when `dayEndIso` is provided and the selected time is well before
 *    `windowStart` (>= 4h early) yet falls before `dayEndIso` on the next calendar day, rolls to `prayerDate + 1`.
 *  - Start-minute rounding: if the selected minute equals windowStart's minute (so :00 is 1..59s early), clamps to windowStart.
 *  - Clearly early times (>= 60s early) remain unchanged so the backend can validate and reject them.
 */
export function buildPrayedAtIso(input: BuildPrayedAtIsoInput): string {
  const {
    prayerDate,
    prayedDate,
    hour,
    minute,
    timezone,
    windowStartIso,
    windowEndIso,
    dayEndIso,
  } = input;
  const tz = safeTimezone(timezone);
  const effectiveDate = prayedDate && YYYY_MM_DD_RE.test(prayedDate) ? prayedDate : prayerDate;
  const { year, month, day } = parseYyyyMmDd(effectiveDate);

  let candidateMs = zonedWallClockToEpochMs(year, month, day, hour, minute, 0, tz);

  const windowStartMs = windowStartIso ? Date.parse(windowStartIso) : NaN;
  const windowEndMs = windowEndIso ? Date.parse(windowEndIso) : NaN;
  const dayEndMs = dayEndIso ? Date.parse(dayEndIso) : NaN;

  if (effectiveDate > prayerDate) {
    if (!Number.isNaN(windowStartMs) && candidateMs < windowStartMs) {
      const secondsEarly = Math.trunc((windowStartMs - candidateMs) / 1000);
      if (secondsEarly >= 1 && secondsEarly <= 59) {
        candidateMs = windowStartMs;
      }
    }
    return formatInstantInZoneRfc3339(candidateMs, tz);
  }

  if (!Number.isNaN(windowStartMs) && candidateMs < windowStartMs) {
    const nextDateStr = shiftDate(prayerDate, 1);
    const nextParts = parseYyyyMmDd(nextDateStr);
    const nextDayMs = zonedWallClockToEpochMs(
      nextParts.year,
      nextParts.month,
      nextParts.day,
      hour,
      minute,
      0,
      tz
    );

    const insidePostMidnightWindow =
      !Number.isNaN(windowEndMs) && nextDayMs >= windowStartMs && nextDayMs <= windowEndMs;
    const insidePostMidnightSameDayLate =
      !Number.isNaN(dayEndMs) &&
      windowStartMs - candidateMs >= POST_MIDNIGHT_LATE_MIN_LEAD_MS &&
      nextDayMs >= windowStartMs &&
      nextDayMs < dayEndMs;

    if (insidePostMidnightWindow || insidePostMidnightSameDayLate) {
      candidateMs = nextDayMs;
    } else {
      const secondsEarly = Math.trunc((windowStartMs - candidateMs) / 1000);
      if (secondsEarly >= 1 && secondsEarly <= 59) {
        candidateMs = windowStartMs;
      }
    }
  }

  return formatInstantInZoneRfc3339(candidateMs, tz);
}

export interface ActivePrayerWindowInfo {
  active: PrayerScheduleItemDto | null;
  next: PrayerScheduleItemDto | null;
  remainingMs: number | null;
  elapsedProgress: number | null;
  remainingLabel: string | null;
}

export function formatDurationShort(ms: number): string {
  const totalMinutes = Math.max(0, Math.ceil(ms / 60000));
  const hours = Math.floor(totalMinutes / 60);
  const minutes = totalMinutes % 60;
  if (hours > 0 && minutes > 0) return `${hours}h ${minutes}m`;
  if (hours > 0) return `${hours}h`;
  return `${minutes}m`;
}

export function formatTimeUntilIso(
  targetIso: string | null | undefined,
  nowMs: number = Date.now()
): string | null {
  if (!targetIso) return null;
  const targetMs = Date.parse(targetIso);
  if (Number.isNaN(targetMs)) return null;
  const remainingMs = targetMs - nowMs;
  if (remainingMs <= 0) return null;
  return formatDurationShort(remainingMs);
}

export interface PrayerTimingFeedback {
  kind: 'early' | 'ontime' | 'late' | 'later_day' | 'future';
  elapsedMinutes: number | null;
  label: string;
}

export interface EvaluatePrayerLogTimingOptions {
  prayerDate?: string | null;
  timezone?: string | null;
}

/**
 * Evaluates a candidate prayed_at timestamp against a prayer's [windowStart, windowEnd],
 * optional prayer-day cutoff (`dayEndIso`), and current time (`nowMs`) to produce a
 * group-agnostic timing status matching Android `PrayerTimeInput.classifyPrayedAtIso`.
 */
export function evaluatePrayerLogTiming(
  candidateIso: string,
  windowStartIso: string,
  windowEndIso: string,
  dayEndIso?: string | null,
  nowMs: number = Date.now(),
  options?: EvaluatePrayerLogTimingOptions
): PrayerTimingFeedback | null {
  const candidateMs = Date.parse(candidateIso);
  const startMs = Date.parse(windowStartIso);
  const endMs = Date.parse(windowEndIso);
  if (Number.isNaN(candidateMs) || Number.isNaN(startMs) || Number.isNaN(endMs)) {
    return null;
  }
  if (candidateMs > nowMs + 60_000) {
    return { kind: 'future', elapsedMinutes: null, label: 'Selected time is in the future' };
  }
  if (candidateMs < startMs) {
    return { kind: 'early', elapsedMinutes: null, label: 'Before window starts' };
  }
  if (candidateMs > endMs) {
    const dayEndMs = dayEndIso ? Date.parse(dayEndIso) : NaN;
    const prayedLocalDate = options?.timezone
      ? getDateInTimezone(candidateIso, options.timezone)
      : null;

    if (!Number.isNaN(dayEndMs)) {
      if (candidateMs >= dayEndMs) {
        return {
          kind: 'later_day',
          elapsedMinutes: null,
          label: prayedLocalDate
            ? `Later day · ${formatShortMonthDay(prayedLocalDate)}`
            : 'Made up on a later day',
        };
      }
      return {
        kind: 'late',
        elapsedMinutes: null,
        label: 'Late · same day',
      };
    }

    if (options?.prayerDate && prayedLocalDate && prayedLocalDate > options.prayerDate) {
      return {
        kind: 'later_day',
        elapsedMinutes: null,
        label: `Later day · ${formatShortMonthDay(prayedLocalDate)}`,
      };
    }

    return { kind: 'late', elapsedMinutes: null, label: 'Late · after window ended' };
  }
  const elapsedMinutes = Math.max(0, Math.round((candidateMs - startMs) / 60000));
  if (elapsedMinutes === 0) {
    return { kind: 'ontime', elapsedMinutes: 0, label: 'On time · at window start' };
  }
  return {
    kind: 'ontime',
    elapsedMinutes,
    label: `On time · ${formatDurationShort(elapsedMinutes * 60000)} after start`,
  };
}

/**
 * Returns a short elapsed label relative to window start for an on-time logged prayer
 * (e.g. "at Adhan", "12m after start", "1h 15m after start").
 */
export function formatElapsedAfterStart(
  prayedAtIso: string,
  windowStartIso: string
): string | null {
  const prayedMs = Date.parse(prayedAtIso);
  const startMs = Date.parse(windowStartIso);
  if (Number.isNaN(prayedMs) || Number.isNaN(startMs) || prayedMs < startMs) {
    return null;
  }
  const elapsedMin = Math.round((prayedMs - startMs) / 60000);
  if (elapsedMin <= 0) return 'at start';
  return `+${formatDurationShort(elapsedMin * 60000)}`;
}

/**
 * Returns true if the prayer's window has not started yet (`nowMs < window_start`).
 * At exact `nowMs === startMs` the prayer is active and loggable (`false`).
 * Returns `false` if `window_start` cannot be parsed.
 */
export function isFuturePrayer(
  item: Pick<PrayerWindowDto, 'window_start'>,
  nowMs: number = Date.now()
): boolean {
  const startMs = Date.parse(item.window_start);
  return Number.isFinite(startMs) && nowMs < startMs;
}

export function getActivePrayerWindow(
  prayers: readonly PrayerScheduleItemDto[],
  nowMs: number = Date.now()
): ActivePrayerWindowInfo {
  let active: PrayerScheduleItemDto | null = null;
  let next: PrayerScheduleItemDto | null = null;

  for (const item of prayers) {
    const startMs = Date.parse(item.window_start);
    const endMs = Date.parse(item.window_end);
    if (Number.isNaN(startMs) || Number.isNaN(endMs)) continue;

    if (nowMs >= startMs && nowMs < endMs) {
      active = item;
      const total = Math.max(1, endMs - startMs);
      const remainingMs = Math.max(0, endMs - nowMs);
      const elapsedProgress = Math.min(1, Math.max(0, (nowMs - startMs) / total));
      return {
        active,
        next: null,
        remainingMs,
        elapsedProgress,
        remainingLabel: formatDurationShort(remainingMs),
      };
    }

    if (nowMs < startMs && next === null) {
      next = item;
    }
  }

  if (next) {
    const startMs = Date.parse(next.window_start);
    const remainingMs = Math.max(0, startMs - nowMs);
    return {
      active: null,
      next,
      remainingMs,
      elapsedProgress: null,
      remainingLabel: formatDurationShort(remainingMs),
    };
  }

  return {
    active: null,
    next: null,
    remainingMs: null,
    elapsedProgress: null,
    remainingLabel: null,
  };
}
