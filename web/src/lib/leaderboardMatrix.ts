import {
  PRAYER_LABELS,
  PRAYER_NAMES,
  type GroupPrayerLogItem,
  type LeaderboardEntryDto,
  type LeaderboardResponse,
  type PrayerName,
  type TodayPrayerSlotDto,
} from '../types/api';
import {
  formatCompactMatrixTime,
  formatShortCalendarDate,
  formatShortTimezoneLabel,
  isDifferentTimezone,
  resolveValidTimezone,
} from './prayerLogFormat';
import { formatTimeInTimezone } from './prayerTime';

export const PRAYER_SHORT_LABELS: Record<PrayerName, string> = {
  fajr: 'Faj',
  dhuhr: 'Dhu',
  asr: 'Asr',
  maghrib: 'Mag',
  isha: 'Ish',
};

export interface LeaderEyebrowInfo {
  kind: 'leader' | 'winner';
  label: string;
  marginText: string | null;
}

export type EntryStripMode =
  | 'today_matrix'
  | 'unconfigured_location'
  | 'monthly_points'
  | 'none';

export type MatrixCellState =
  | 'ontime'
  | 'ontime_decay'
  | 'late'
  | 'later_day'
  | 'open'
  | 'missed'
  | 'upcoming'
  | 'empty';

export interface TodayMatrixCell {
  prayer: PrayerName;
  label: string;
  shortLabel: string;
  state: MatrixCellState;
  subText: string;
  timeText: string | null;
  windowEndLabel?: string | null;
  log: GroupPrayerLogItem | null;
  interactive: boolean;
}

export interface TodayMatrixSummary {
  cells: TodayMatrixCell[];
  loggedCount: number;
  onTimeCount: number;
  isPerfect: boolean;
}

export interface MatrixTimezoneChip {
  text: string;
  title: string;
  hasGlobe: boolean;
}

/**
 * Authoritative golden #1 trigger: strictly matches backend `winner_user_id`
 * so 0-point ties (where `winner_user_id === null`) are never painted gold.
 */
export function isGoldLeaderEntry(
  leaderboard: Pick<LeaderboardResponse, 'winner_user_id'>,
  entry: Pick<LeaderboardEntryDto, 'user_id'>
): boolean {
  return (
    leaderboard.winner_user_id !== null &&
    entry.user_id === leaderboard.winner_user_id
  );
}

export interface ComputeLeaderEyebrowOptions {
  isHistoricalSnapshot?: boolean;
  snapshotShortDate?: string | null;
}

/**
 * Computes the built-in eyebrow for the golden #1 card.
 * Margin readout is only included when `leaderboard.entries.length >= 2`.
 */
export function computeLeaderEyebrow(
  leaderboard: Pick<
    LeaderboardResponse,
    'winner_user_id' | 'is_month_complete' | 'is_historical_snapshot' | 'as_of_date' | 'entries'
  >,
  entry: Pick<LeaderboardEntryDto, 'user_id' | 'total_points'>,
  options?: ComputeLeaderEyebrowOptions
): LeaderEyebrowInfo | null {
  if (!isGoldLeaderEntry(leaderboard, entry)) {
    return null;
  }

  const isSnapshot = Boolean(
    !leaderboard.is_month_complete &&
      (options?.isHistoricalSnapshot ?? leaderboard.is_historical_snapshot)
  );
  const snapshotDateLabel =
    options?.snapshotShortDate ||
    (leaderboard.as_of_date ? formatShortCalendarDate(leaderboard.as_of_date) : '');

  const kind = leaderboard.is_month_complete ? 'winner' : 'leader';
  const label = leaderboard.is_month_complete
    ? 'Month Winner'
    : isSnapshot && snapshotDateLabel
      ? `Leader · ${snapshotDateLabel}`
      : 'Leader';

  if (leaderboard.entries.length < 2) {
    return { kind, label, marginText: null };
  }

  let runnerUpPoints: number | null = null;
  for (const candidate of leaderboard.entries) {
    if (candidate.user_id === entry.user_id) continue;
    if (runnerUpPoints === null || candidate.total_points > runnerUpPoints) {
      runnerUpPoints = candidate.total_points;
    }
  }

  if (runnerUpPoints === null) {
    return { kind, label, marginText: null };
  }

  const leadMargin = Math.max(0, entry.total_points - runnerUpPoints);
  let marginText: string;
  if (leaderboard.is_month_complete) {
    marginText =
      leadMargin > 0
        ? `Final · +${leadMargin.toLocaleString()} pts`
        : 'Final · Won on tie-break';
  } else {
    marginText =
      leadMargin > 0
        ? `+${leadMargin.toLocaleString()} pts ahead`
        : 'Tied on points';
  }

  return { kind, label, marginText };
}

/**
 * Determines which bottom strip (if any) a leaderboard card should render:
 * - Active month with `today_prayer_date != null` -> live 5-prayer Daily Matrix strip.
 * - Completed past month (`is_month_complete`) -> finalized non-interactive monthly points strip.
 * - Active month where member has `member_timezone === null` (explicitly unconfigured) -> calm note.
 * - Empty future month / timezone-rollover member not yet in this month / legacy backend -> omitted.
 */
export function resolveEntryStripMode(
  leaderboard: Pick<
    LeaderboardResponse,
    'is_month_complete' | 'is_historical_snapshot' | 'month' | 'entries'
  >,
  entry: Pick<LeaderboardEntryDto, 'member_timezone' | 'today_prayer_date'>,
  currentMonth: string
): EntryStripMode {
  if (leaderboard.is_month_complete) {
    return 'monthly_points';
  }

  if (entry.today_prayer_date != null) {
    return 'today_matrix';
  }

  const hasAnyTodayMatrix = leaderboard.entries.some((e) => e.today_prayer_date != null);
  const isActiveOrSnapshot =
    Boolean(leaderboard.is_historical_snapshot) ||
    hasAnyTodayMatrix ||
    leaderboard.month === currentMonth;

  if (isActiveOrSnapshot && entry.member_timezone === null) {
    return 'unconfigured_location';
  }

  return 'none';
}

function formatCompactWindowEnd(
  windowEndIso: string | null | undefined,
  timezone: string,
  use24Hour: boolean
): { compact: string; full: string } | null {
  if (!windowEndIso) return null;
  const parsed = Date.parse(windowEndIso);
  if (Number.isNaN(parsed)) return null;
  const full = formatTimeInTimezone(windowEndIso, timezone, use24Hour);
  if (!full || full === windowEndIso) return null;
  const compact = use24Hour ? full : full.replace(' AM', 'a').replace(' PM', 'p');
  return { compact: `→${compact}`, full };
}

/**
 * Returns true if any entry in `leaderboard` includes `today_prayer_slots` metadata
 * (used to adapt the status legend with Open Now / Missed / Upcoming badges).
 */
export function hasTodayPrayerSlots(
  leaderboard: Pick<LeaderboardResponse, 'entries'> | null | undefined
): boolean {
  if (!leaderboard) return false;
  return leaderboard.entries.some(
    (entry) => Array.isArray(entry.today_prayer_slots) && entry.today_prayer_slots.length > 0
  );
}

/**
 * Builds the 5 canonical prayer tiles (`fajr`..`isha`) for an active-month member card.
 * When `today_prayer_slots` is provided, unlogged prayers distinguish `open` (active window now),
 * `missed` (window already closed), and `upcoming` (window has not started yet).
 * When `today_prayer_slots` is absent, falls back cleanly to `'empty'`.
 */
export function buildTodayMatrixCells(
  entry: Pick<LeaderboardEntryDto, 'today_prayers' | 'today_prayer_slots' | 'member_timezone'>,
  fallbackTimezone: string,
  use24Hour: boolean
): TodayMatrixSummary {
  const byPrayer = new Map<PrayerName, GroupPrayerLogItem>();
  for (const log of entry.today_prayers ?? []) {
    byPrayer.set(log.prayer, log);
  }

  const slotByPrayer = new Map<PrayerName, TodayPrayerSlotDto>();
  for (const slot of entry.today_prayer_slots ?? []) {
    slotByPrayer.set(slot.prayer, slot);
  }

  const effectiveTz = resolveValidTimezone(entry.member_timezone, fallbackTimezone);

  let loggedCount = 0;
  let onTimeCount = 0;

  const cells: TodayMatrixCell[] = PRAYER_NAMES.map((prayer) => {
    const log = byPrayer.get(prayer) ?? null;
    if (!log) {
      const slot = slotByPrayer.get(prayer);
      if (slot) {
        if (slot.state === 'open') {
          const end = formatCompactWindowEnd(slot.window_end, effectiveTz, use24Hour);
          return {
            prayer,
            label: PRAYER_LABELS[prayer],
            shortLabel: PRAYER_SHORT_LABELS[prayer],
            state: 'open',
            subText: 'Open',
            timeText: end?.compact ?? null,
            windowEndLabel: end?.full ?? null,
            log: null,
            interactive: false,
          };
        }
        if (slot.state === 'missed') {
          return {
            prayer,
            label: PRAYER_LABELS[prayer],
            shortLabel: PRAYER_SHORT_LABELS[prayer],
            state: 'missed',
            subText: 'Missed',
            timeText: null,
            windowEndLabel: null,
            log: null,
            interactive: false,
          };
        }
        if (slot.state === 'upcoming') {
          return {
            prayer,
            label: PRAYER_LABELS[prayer],
            shortLabel: PRAYER_SHORT_LABELS[prayer],
            state: 'upcoming',
            subText: '—',
            timeText: null,
            windowEndLabel: null,
            log: null,
            interactive: false,
          };
        }
      }

      return {
        prayer,
        label: PRAYER_LABELS[prayer],
        shortLabel: PRAYER_SHORT_LABELS[prayer],
        state: 'empty',
        subText: '—',
        timeText: null,
        windowEndLabel: null,
        log: null,
        interactive: false,
      };
    }

    loggedCount += 1;
    let state: MatrixCellState;
    let subText: string;

    if (log.timing_status === 'on_time') {
      onTimeCount += 1;
      state = log.in_grace_period ? 'ontime' : 'ontime_decay';
      subText = `+${log.points.toLocaleString()}`;
    } else if (log.timing_status === 'late') {
      state = 'late';
      subText = 'Late';
    } else {
      state = 'later_day';
      subText = 'Later';
    }

    return {
      prayer,
      label: PRAYER_LABELS[prayer],
      shortLabel: PRAYER_SHORT_LABELS[prayer],
      state,
      subText,
      timeText: formatCompactMatrixTime(log, fallbackTimezone, use24Hour),
      windowEndLabel: null,
      log,
      interactive: true,
    };
  });

  return {
    cells,
    loggedCount,
    onTimeCount,
    isPerfect: loggedCount === 5 && onTimeCount === 5,
  };
}

/**
 * Formats the conditional timezone/cross-date chip next to "Today" on the matrix micro-header.
 * - Same timezone & same calendar date -> `null` (clean "Today" with no noise).
 * - Different timezone & same calendar date -> `{ text: "Warsaw", hasGlobe: true }`.
 * - Different timezone & different calendar date -> `{ text: "Tokyo · Dec 24", hasGlobe: true }`.
 * - Same timezone & different calendar date (e.g. pre-Fajr rollover) -> `{ text: "Dec 23", hasGlobe: false }`.
 */
export function formatMatrixTimezoneChip(
  entry: Pick<LeaderboardEntryDto, 'member_timezone' | 'today_prayer_date'>,
  viewerTimezone: string,
  viewerTodayDate: string
): MatrixTimezoneChip | null {
  const isRemoteTz = isDifferentTimezone(entry.member_timezone, viewerTimezone);
  const isCrossDate =
    Boolean(entry.today_prayer_date) && entry.today_prayer_date !== viewerTodayDate;

  if (!isRemoteTz && !isCrossDate) {
    return null;
  }

  const shortDate = entry.today_prayer_date
    ? formatShortCalendarDate(entry.today_prayer_date)
    : '';

  if (isRemoteTz && entry.member_timezone) {
    const shortTz = formatShortTimezoneLabel(entry.member_timezone) || entry.member_timezone;
    return {
      text: isCrossDate && shortDate ? `${shortTz} · ${shortDate}` : shortTz,
      title: isCrossDate && shortDate ? `${entry.member_timezone} · ${shortDate}` : entry.member_timezone,
      hasGlobe: true,
    };
  }

  if (isCrossDate && shortDate) {
    return {
      text: shortDate,
      title: `Active prayer day: ${entry.today_prayer_date}`,
      hasGlobe: false,
    };
  }

  return null;
}

/**
 * Picks the date label shown in the Desktop "Today's Prayers Legend" pill (`Live · Dec 23` or `Snapshot · Dec 24`).
 */
export function resolveLegendLiveDate(
  leaderboard: Pick<LeaderboardResponse, 'as_of_date' | 'is_historical_snapshot' | 'entries'>,
  viewerTodayDate: string
): string {
  if (leaderboard.is_historical_snapshot && leaderboard.as_of_date) {
    return formatShortCalendarDate(leaderboard.as_of_date);
  }
  const matchingViewer = leaderboard.entries.find(
    (e) => e.today_prayer_date === viewerTodayDate
  );
  if (matchingViewer?.today_prayer_date) {
    return formatShortCalendarDate(matchingViewer.today_prayer_date);
  }
  const firstWithDate = leaderboard.entries.find((e) => e.today_prayer_date != null);
  if (firstWithDate?.today_prayer_date) {
    return formatShortCalendarDate(firstWithDate.today_prayer_date);
  }
  return formatShortCalendarDate(leaderboard.as_of_date || viewerTodayDate);
}
