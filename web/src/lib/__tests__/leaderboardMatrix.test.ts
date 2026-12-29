import { describe, expect, it } from 'vitest';
import type {
  GroupPrayerLogItem,
  LeaderboardEntryDto,
  LeaderboardResponse,
} from '../../types/api';
import {
  buildTodayMatrixCells,
  computeLeaderEyebrow,
  formatMatrixTimezoneChip,
  hasTodayPrayerSlots,
  isGoldLeaderEntry,
  resolveEntryStripMode,
  resolveLegendLiveDate,
} from '../leaderboardMatrix';

function makeLog(overrides: Partial<GroupPrayerLogItem> = {}): GroupPrayerLogItem {
  return {
    id: 'log-1',
    user_id: 'u1',
    display_name: 'Amira',
    avatar_url: null,
    role: 'admin',
    member_timezone: 'Asia/Amman',
    prayer_date: '2026-12-23',
    prayer: 'fajr',
    prayed_at: '2026-12-23T02:14:00Z', // 5:14 AM Amman
    logged_at: '2026-12-23T02:15:00Z',
    window_start: '2026-12-23T02:06:00Z',
    window_end: '2026-12-23T03:34:00Z',
    is_late: false,
    timing_status: 'on_time',
    elapsed_minutes: 8,
    in_grace_period: true,
    minutes_late: null,
    logged_delay_minutes: 1,
    is_backdated: false,
    base_points: 150,
    multiplier_pct: 170,
    points: 255,
    day_logged_count: 4,
    day_on_time_count: 3,
    day_is_completed: false,
    day_is_preserved: false,
    day_completion_bonus: 0,
    ...overrides,
  };
}

function makeEntry(overrides: Partial<LeaderboardEntryDto> = {}): LeaderboardEntryDto {
  return {
    rank: 1,
    user_id: 'u1',
    display_name: 'Amira Al-Najjar',
    avatar_url: null,
    role: 'admin',
    total_points: 3420,
    prayers_logged: 25,
    on_time_count: 24,
    late_count: 1,
    per_prayer_points: {
      fajr: 900,
      dhuhr: 650,
      asr: 620,
      maghrib: 630,
      isha: 620,
    },
    active_streak: 16,
    streak_status: 'active',
    weekly_multiplier: 1.7,
    weekly_multiplier_pct: 170,
    completed_days_count: 5,
    day_completion_bonus_points: 250,
    member_timezone: 'Asia/Amman',
    today_prayer_date: '2026-12-23',
    today_prayers: [],
    ...overrides,
  };
}

function makeLeaderboard(overrides: Partial<LeaderboardResponse> = {}): LeaderboardResponse {
  return {
    group_id: 'grp-1',
    month: '2026-12',
    timezone: 'Asia/Amman',
    is_month_complete: false,
    winner_user_id: 'u1',
    entries: [
      makeEntry({ rank: 1, user_id: 'u1', total_points: 3420 }),
      makeEntry({ rank: 2, user_id: 'u2', display_name: 'Tariq', total_points: 3105 }),
    ],
    ...overrides,
  };
}

describe('leaderboardMatrix helpers', () => {
  it('triggers golden #1 strictly on winner_user_id and NEVER on 0-pt ties', () => {
    const active = makeLeaderboard();
    expect(isGoldLeaderEntry(active, active.entries[0])).toBe(true);
    expect(isGoldLeaderEntry(active, active.entries[1])).toBe(false);

    // 0-point tie: backend sets winner_user_id = null even though rank === 1
    const zeroTie = makeLeaderboard({
      winner_user_id: null,
      entries: [
        makeEntry({ rank: 1, user_id: 'u1', total_points: 0 }),
        makeEntry({ rank: 1, user_id: 'u2', total_points: 0 }),
      ],
    });
    expect(isGoldLeaderEntry(zeroTie, zeroTie.entries[0])).toBe(false);
    expect(isGoldLeaderEntry(zeroTie, zeroTie.entries[1])).toBe(false);
    expect(computeLeaderEyebrow(zeroTie, zeroTie.entries[0])).toBeNull();
  });

  it('computes built-in Leader / Month Winner eyebrow copy across 1-member, lead, and tie cases', () => {
    // Active month with lead margin
    const active = makeLeaderboard();
    expect(computeLeaderEyebrow(active, active.entries[0])).toEqual({
      kind: 'leader',
      label: 'Leader',
      marginText: '+315 pts ahead',
    });
    expect(computeLeaderEyebrow(active, active.entries[1])).toBeNull();

    // Active month tied on points (broken on backend tie-breaker)
    const activeTie = makeLeaderboard({
      entries: [
        makeEntry({ rank: 1, user_id: 'u1', total_points: 1200 }),
        makeEntry({ rank: 2, user_id: 'u2', total_points: 1200 }),
      ],
    });
    expect(computeLeaderEyebrow(activeTie, activeTie.entries[0])).toEqual({
      kind: 'leader',
      label: 'Leader',
      marginText: 'Tied on points',
    });

    // Completed month with lead margin
    const completed = makeLeaderboard({ is_month_complete: true });
    expect(computeLeaderEyebrow(completed, completed.entries[0])).toEqual({
      kind: 'winner',
      label: 'Month Winner',
      marginText: 'Final · +315 pts',
    });

    // Completed month won on tie-break
    const completedTie = makeLeaderboard({
      is_month_complete: true,
      entries: [
        makeEntry({ rank: 1, user_id: 'u1', total_points: 1200 }),
        makeEntry({ rank: 2, user_id: 'u2', total_points: 1200 }),
      ],
    });
    expect(computeLeaderEyebrow(completedTie, completedTie.entries[0])).toEqual({
      kind: 'winner',
      label: 'Month Winner',
      marginText: 'Final · Won on tie-break',
    });

    // Solo group (< 2 entries) omits margin readout
    const solo = makeLeaderboard({
      entries: [makeEntry({ rank: 1, user_id: 'u1', total_points: 500 })],
    });
    expect(computeLeaderEyebrow(solo, solo.entries[0])).toEqual({
      kind: 'leader',
      label: 'Leader',
      marginText: null,
    });
  });

  it('resolves bottom strip modes for active, unconfigured, rollover, completed, future, and legacy payloads', () => {
    const activeEntry = makeEntry({ member_timezone: 'Asia/Amman', today_prayer_date: '2026-12-23' });
    const unconfiguredEntry = makeEntry({
      user_id: 'u2',
      member_timezone: null,
      today_prayer_date: null,
    });
    const nyRolloverEntry = makeEntry({
      user_id: 'u3',
      member_timezone: 'America/New_York',
      today_prayer_date: null,
    });

    const activeLb = makeLeaderboard({
      month: '2026-12',
      entries: [activeEntry, unconfiguredEntry, nyRolloverEntry],
    });
    expect(resolveEntryStripMode(activeLb, activeEntry, '2026-12')).toBe('today_matrix');
    expect(resolveEntryStripMode(activeLb, unconfiguredEntry, '2026-12')).toBe(
      'unconfigured_location'
    );
    expect(resolveEntryStripMode(activeLb, nyRolloverEntry, '2026-12')).toBe('none');

    // Completed past month always uses monthly_points strip
    const pastLb = makeLeaderboard({
      month: '2026-11',
      is_month_complete: true,
      entries: [
        makeEntry({ user_id: 'u1', today_prayer_date: null }),
        makeEntry({ user_id: 'u2', member_timezone: null, today_prayer_date: null }),
      ],
    });
    expect(resolveEntryStripMode(pastLb, pastLb.entries[0], '2026-12')).toBe('monthly_points');
    expect(resolveEntryStripMode(pastLb, pastLb.entries[1], '2026-12')).toBe('monthly_points');

    // Empty future month omits bottom strip cleanly even if a member has no configured timezone
    const futureLb = makeLeaderboard({
      month: '2027-01',
      is_month_complete: false,
      winner_user_id: null,
      entries: [
        makeEntry({ user_id: 'u1', member_timezone: 'Asia/Amman', today_prayer_date: null }),
        makeEntry({ user_id: 'u2', member_timezone: null, today_prayer_date: null }),
      ],
    });
    expect(resolveEntryStripMode(futureLb, futureLb.entries[0], '2026-12')).toBe('none');
    expect(resolveEntryStripMode(futureLb, futureLb.entries[1], '2026-12')).toBe('none');

    // Older backend payload (optional fields undefined) does not falsely report unconfigured location
    const legacyEntry = makeEntry({
      member_timezone: undefined,
      today_prayer_date: undefined,
      today_prayers: undefined,
    });
    const legacyLb = makeLeaderboard({ month: '2026-12', entries: [legacyEntry] });
    expect(resolveEntryStripMode(legacyLb, legacyEntry, '2026-12')).toBe('none');
  });

  it('builds 5-prayer daily matrix cells covering grace, decay, late, later_day, empty, and perfect 5/5', () => {
    const entry = makeEntry({
      today_prayers: [
        makeLog({
          id: 'p-fajr',
          prayer: 'fajr',
          timing_status: 'on_time',
          in_grace_period: true,
          points: 255,
          prayed_at: '2026-12-23T02:14:00Z', // 5:14 AM Amman
        }),
        makeLog({
          id: 'p-dhuhr',
          prayer: 'dhuhr',
          timing_status: 'on_time',
          in_grace_period: false,
          points: 142,
          prayed_at: '2026-12-23T10:14:00Z', // 1:14 PM Amman
        }),
        makeLog({
          id: 'p-asr',
          prayer: 'asr',
          timing_status: 'late',
          is_late: true,
          in_grace_period: false,
          points: 0,
          prayed_at: '2026-12-23T14:46:00Z', // 5:46 PM Amman
        }),
        makeLog({
          id: 'p-maghrib',
          prayer: 'maghrib',
          timing_status: 'later_day',
          is_late: true,
          in_grace_period: false,
          points: 0,
          prayed_at: '2026-12-24T05:10:00Z', // next day
        }),
      ],
    });

    const summary12 = buildTodayMatrixCells(entry, 'Asia/Amman', false);
    expect(summary12.loggedCount).toBe(4);
    expect(summary12.onTimeCount).toBe(2);
    expect(summary12.isPerfect).toBe(false);
    expect(summary12.cells.map((c) => [c.prayer, c.state, c.subText, c.timeText, c.interactive])).toEqual([
      ['fajr', 'ontime', '+255', '5:14a', true],
      ['dhuhr', 'ontime_decay', '+142', '1:14p', true],
      ['asr', 'late', 'Late', '5:46p', true],
      ['maghrib', 'later_day', 'Later', 'Next day', true],
      ['isha', 'empty', '—', null, false],
    ]);

    const summary24 = buildTodayMatrixCells(entry, 'Asia/Amman', true);
    expect(summary24.cells[0].timeText).toBe('05:14');
    expect(summary24.cells[1].timeText).toBe('13:14');
    expect(summary24.cells[2].timeText).toBe('17:46');
    expect(summary24.cells[3].timeText).toBe('Next day');

    // All 5 on-time -> isPerfect = true
    const perfectEntry = makeEntry({
      today_prayers: (['fajr', 'dhuhr', 'asr', 'maghrib', 'isha'] as const).map((prayer, i) =>
        makeLog({ id: `perf-${i}`, prayer, timing_status: 'on_time', points: 100 })
      ),
    });
    const perfectSummary = buildTodayMatrixCells(perfectEntry, 'Asia/Amman', false);
    expect(perfectSummary.loggedCount).toBe(5);
    expect(perfectSummary.onTimeCount).toBe(5);
    expect(perfectSummary.isPerfect).toBe(true);
  });

  it('formats conditional timezone and cross-date micro-header chips cleanly', () => {
    // Same timezone & same date -> null
    expect(
      formatMatrixTimezoneChip(
        { member_timezone: 'Asia/Amman', today_prayer_date: '2026-12-23' },
        'Asia/Amman',
        '2026-12-23'
      )
    ).toBeNull();

    // Different timezone & same date -> Warsaw with globe
    expect(
      formatMatrixTimezoneChip(
        { member_timezone: 'Europe/Warsaw', today_prayer_date: '2026-12-23' },
        'Asia/Amman',
        '2026-12-23'
      )
    ).toEqual({
      text: 'Warsaw',
      title: 'Europe/Warsaw',
      hasGlobe: true,
    });

    // Different timezone & cross-date rollover -> Tokyo · Dec 24 with globe
    expect(
      formatMatrixTimezoneChip(
        { member_timezone: 'Asia/Tokyo', today_prayer_date: '2026-12-24' },
        'Asia/Amman',
        '2026-12-23'
      )
    ).toEqual({
      text: 'Tokyo · Dec 24',
      title: 'Asia/Tokyo · Dec 24',
      hasGlobe: true,
    });

    // Same timezone & different active prayer date (e.g. pre-Fajr 2 AM) -> Dec 23 without globe
    expect(
      formatMatrixTimezoneChip(
        { member_timezone: 'Asia/Amman', today_prayer_date: '2026-12-23' },
        'Asia/Amman',
        '2026-12-24'
      )
    ).toEqual({
      text: 'Dec 23',
      title: 'Active prayer day: 2026-12-23',
      hasGlobe: false,
    });
  });

  it('resolves desktop legend live date preferring viewer date then entry date', () => {
    const lb = makeLeaderboard({
      entries: [
        makeEntry({ user_id: 'u1', today_prayer_date: '2026-12-24' }),
        makeEntry({ user_id: 'u2', today_prayer_date: '2026-12-23' }),
      ],
    });
    expect(resolveLegendLiveDate(lb, '2026-12-23')).toBe('Dec 23');
    expect(resolveLegendLiveDate(lb, '2026-12-22')).toBe('Dec 24');
  });

  it('renders open, missed, and upcoming today_prayer_slots while preserving logged prayers and legacy fallback', () => {
    const entryWithSlots = makeEntry({
      member_timezone: 'Asia/Amman',
      today_prayers: [
        makeLog({
          id: 'p-fajr',
          prayer: 'fajr',
          timing_status: 'on_time',
          in_grace_period: true,
          points: 200,
          prayed_at: '2026-12-23T02:14:00Z', // 5:14 AM Amman
        }),
      ],
      today_prayer_slots: [
        { prayer: 'fajr', state: 'on_time', window_end: '2026-12-23T03:34:00Z' },
        { prayer: 'dhuhr', state: 'missed', window_end: '2026-12-23T11:30:00Z' },
        { prayer: 'asr', state: 'open', window_end: '2026-12-23T13:45:00Z' }, // 4:45 PM Amman
        { prayer: 'maghrib', state: 'upcoming', window_end: '2026-12-23T15:10:00Z' },
        { prayer: 'isha', state: 'upcoming', window_end: '2026-12-24T02:06:00Z' },
      ],
    });

    const lbWithSlots = makeLeaderboard({ entries: [entryWithSlots] });
    expect(hasTodayPrayerSlots(lbWithSlots)).toBe(true);
    expect(hasTodayPrayerSlots(makeLeaderboard())).toBe(false);

    const summary12 = buildTodayMatrixCells(entryWithSlots, 'Asia/Amman', false);
    expect(summary12.loggedCount).toBe(1);
    expect(summary12.onTimeCount).toBe(1);
    expect(
      summary12.cells.map((c) => [c.prayer, c.state, c.subText, c.timeText, c.interactive])
    ).toEqual([
      ['fajr', 'ontime', '+200', '5:14a', true],
      ['dhuhr', 'missed', 'Missed', null, false],
      ['asr', 'open', 'Open', '→4:45p', false],
      ['maghrib', 'upcoming', '—', null, false],
      ['isha', 'upcoming', '—', null, false],
    ]);
    expect(summary12.cells[2].windowEndLabel).toBe('4:45 PM');

    const summary24 = buildTodayMatrixCells(entryWithSlots, 'Asia/Amman', true);
    expect(summary24.cells[2].timeText).toBe('→16:45');
    expect(summary24.cells[2].windowEndLabel).toBe('16:45');
  });

  it('adapts leader eyebrow, strip mode, and legend date for historical snapshots', () => {
    const dec24Snapshot = makeLeaderboard({
      month: '2026-12',
      as_of_date: '2026-12-24',
      is_historical_snapshot: true,
      is_month_complete: false,
      entries: [
        makeEntry({
          rank: 1,
          user_id: 'u1',
          total_points: 2680,
          today_prayer_date: '2026-12-24',
        }),
        makeEntry({
          rank: 2,
          user_id: 'u2',
          display_name: 'Tariq',
          total_points: 2450,
          member_timezone: null,
          today_prayer_date: null,
        }),
      ],
    });

    expect(computeLeaderEyebrow(dec24Snapshot, dec24Snapshot.entries[0])).toEqual({
      kind: 'leader',
      label: 'Leader · Dec 24',
      marginText: '+230 pts ahead',
    });
    expect(resolveEntryStripMode(dec24Snapshot, dec24Snapshot.entries[0], '2026-12')).toBe(
      'today_matrix'
    );
    expect(resolveEntryStripMode(dec24Snapshot, dec24Snapshot.entries[1], '2026-12')).toBe(
      'unconfigured_location'
    );
    expect(resolveLegendLiveDate(dec24Snapshot, '2026-12-29')).toBe('Dec 24');

    // Past month earlier day (Nov 29) uses daily matrix snapshot, NOT monthly points
    const nov29Snapshot = makeLeaderboard({
      month: '2026-11',
      as_of_date: '2026-11-29',
      is_historical_snapshot: true,
      is_month_complete: false,
      entries: [
        makeEntry({
          rank: 1,
          user_id: 'u1',
          total_points: 4820,
          today_prayer_date: '2026-11-29',
        }),
      ],
    });
    expect(resolveEntryStripMode(nov29Snapshot, nov29Snapshot.entries[0], '2026-12')).toBe(
      'today_matrix'
    );
  });
});
