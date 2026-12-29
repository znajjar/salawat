import React, { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import {
  ArrowLeftRight,
  Crown,
  Eye,
  Flame,
  Globe,
  Plus,
  RefreshCw,
  ScrollText,
  Trophy,
  UserPlus,
  Users,
  Zap,
} from 'lucide-react';
import { CreateGroupModal } from '../components/CreateGroupModal';
import { GroupSwitcherSheet } from '../components/GroupSwitcherSheet';
import { LeaderboardDateDock } from '../components/LeaderboardDateDock';
import { PrayerLogDetailSheet } from '../components/PrayerLogDetailSheet';
import { UserAvatar } from '../components/ui';
import {
  PRAYER_SHORT_LABELS,
  buildTodayMatrixCells,
  computeLeaderEyebrow,
  formatMatrixTimezoneChip,
  hasTodayPrayerSlots,
  isGoldLeaderEntry,
  resolveEntryStripMode,
  resolveLegendLiveDate,
  type MatrixCellState,
} from '../lib/leaderboardMatrix';
import { getTimingStatusMeta } from '../lib/prayerLogFormat';
import {
  canStepLeaderboardNextDay,
  canStepLeaderboardNextMonth,
  formatMonthHeading,
  formatMonthToDateRange,
  formatShortMonthDay,
  formatShortMonthHeading,
  formatWeekdayShortMonthDay,
  getCurrentMonthInTimezone,
  getTodayInTimezone,
} from '../lib/prayerTime';
import { formatMultiplierPct, getRuleForPrayer, normalizeScoringConfig } from '../lib/scoring';
import { isSpectatorRole, resolveViewerTimezone } from '../lib/spectatorMode';
import { getDeviceTimezone } from '../lib/worldCities';
import { useApp } from '../state/AppContext';
import {
  PRAYER_LABELS,
  PRAYER_NAMES,
  type GroupPrayerLogItem,
  type LeaderboardEntryDto,
  type LeaderboardResponse,
} from '../types/api';
import { GroupPrayerLogView } from './GroupPrayerLogView';
import { GroupSettingsView } from './GroupSettingsView';
import './SocialSettings.css';

const MATRIX_STATE_CLASS: Record<MatrixCellState, string> = {
  ontime: 'st-ontime',
  ontime_decay: 'st-ontime-decay',
  late: 'st-late',
  later_day: 'st-laterday',
  open: 'st-open',
  missed: 'st-missed',
  upcoming: 'st-upcoming',
  empty: 'st-empty',
};

export const LeaderboardScreen: React.FC = () => {
  const {
    groups,
    activeGroup,
    isPureSpectator,
    currentUser,
    myLocation,
    selectedLeaderboardDate,
    leaderboard,
    pendingInviteCode,
    showGroupSettings,
    showGroupPrayerLog,
    resolvedTimeFormat,
    isLoading,
    openGroup,
    createGroup,
    joinInviteInput,
    changeLeaderboardDay,
    changeLeaderboardMonth,
    jumpLeaderboardToLatest,
    refreshLeaderboard,
    openGroupSettings,
    closeGroupSettings,
    openGroupPrayerLog,
    closeGroupPrayerLog,
  } = useApp();

  const use24Hour = resolvedTimeFormat === '24h';
  const deviceTz = useMemo(() => getDeviceTimezone(), []);

  const [switcherOpen, setSwitcherOpen] = useState(false);
  const [createOpen, setCreateOpen] = useState(false);
  const [emptyInviteInput, setEmptyInviteInput] = useState(pendingInviteCode ?? '');
  const [selectedLog, setSelectedLog] = useState<GroupPrayerLogItem | null>(null);
  const [nowMs, setNowMs] = useState<number>(() => Date.now());

  useEffect(() => {
    if (pendingInviteCode) {
      setEmptyInviteInput(pendingInviteCode);
    }
  }, [pendingInviteCode]);

  // Clear any open Log Detail sheet when active group or selected date changes
  const activeGroupId = activeGroup?.id ?? null;
  useEffect(() => {
    setSelectedLog(null);
  }, [activeGroupId, selectedLeaderboardDate]);

  // Keep relative timestamps fresh while viewing the screen / detail sheet
  useEffect(() => {
    const id = window.setInterval(() => setNowMs(Date.now()), 60_000);
    return () => window.clearInterval(id);
  }, []);

  const groupTimezone = leaderboard?.timezone || activeGroup?.timezone || deviceTz;
  const viewerTimezone = resolveViewerTimezone(
    myLocation?.timezone,
    currentUser?.location?.timezone,
    deviceTz,
    groupTimezone
  );
  const activeGroupSummary = useMemo(
    () => (activeGroup ? groups.find((g) => g.id === activeGroup.id) : groups[0]) ?? null,
    [activeGroup, groups]
  );
  const isSpectatingActiveGroup = isSpectatorRole(
    activeGroup?.my_role ?? activeGroupSummary?.role
  );
  const spectatorCount = useMemo(
    () =>
      activeGroup
        ? activeGroup.members.filter((m) => m.role === 'spectator').length
        : (activeGroupSummary?.spectator_count ?? 0),
    [activeGroup, activeGroupSummary?.spectator_count]
  );
  const showSlotLegend = useMemo(() => hasTodayPrayerSlots(leaderboard), [leaderboard]);

  const currentMonth = useMemo(
    () => getCurrentMonthInTimezone(groupTimezone, new Date(nowMs)),
    [groupTimezone, nowMs]
  );

  const groupTodayDate = useMemo(
    () => getTodayInTimezone(groupTimezone, new Date(nowMs)),
    [groupTimezone, nowMs]
  );

  const viewerTodayDate = useMemo(
    () => getTodayInTimezone(viewerTimezone, new Date(nowMs)),
    [viewerTimezone, nowMs]
  );

  const canNextDay = canStepLeaderboardNextDay(selectedLeaderboardDate, groupTodayDate);
  const canNextMonth = canStepLeaderboardNextMonth(selectedLeaderboardDate, groupTodayDate);

  const normalizedScoring = useMemo(
    () => (activeGroup ? normalizeScoringConfig(activeGroup.scoring_config) : null),
    [activeGroup]
  );

  // Keyboard shortcuts: [ / ] step days, Shift+[ / Shift+] step months (respecting no-future guards)
  useEffect(() => {
    if (
      showGroupSettings ||
      showGroupPrayerLog ||
      switcherOpen ||
      createOpen ||
      selectedLog !== null ||
      !activeGroup
    ) {
      return;
    }
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.metaKey || e.ctrlKey || e.altKey) return;
      const target = e.target as HTMLElement | null;
      if (
        target &&
        (target.tagName === 'INPUT' ||
          target.tagName === 'TEXTAREA' ||
          target.tagName === 'SELECT' ||
          target.isContentEditable)
      ) {
        return;
      }
      if (e.key === '{' || (e.shiftKey && e.code === 'BracketLeft')) {
        e.preventDefault();
        changeLeaderboardMonth(-1);
      } else if (e.key === '}' || (e.shiftKey && e.code === 'BracketRight')) {
        e.preventDefault();
        if (canNextMonth) changeLeaderboardMonth(1);
      } else if (e.key === '[') {
        e.preventDefault();
        changeLeaderboardDay(-1);
      } else if (e.key === ']') {
        e.preventDefault();
        if (canNextDay) changeLeaderboardDay(1);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [
    activeGroup,
    canNextDay,
    canNextMonth,
    changeLeaderboardDay,
    changeLeaderboardMonth,
    createOpen,
    selectedLog,
    showGroupPrayerLog,
    showGroupSettings,
    switcherOpen,
  ]);

  const monthStats = useMemo(() => {
    if (!leaderboard) return null;
    const totalPrayers = leaderboard.entries.reduce((sum, e) => sum + e.prayers_logged, 0);
    const totalOnTime = leaderboard.entries.reduce((sum, e) => sum + e.on_time_count, 0);
    const activeMembers = leaderboard.entries.filter((e) => e.prayers_logged > 0).length;
    const onTimeRate = totalPrayers > 0 ? Math.round((totalOnTime / totalPrayers) * 100) : null;
    const hasAnyTodayMatrix = leaderboard.entries.some((e) => e.today_prayer_date != null);
    return {
      totalPrayers,
      activeMembers,
      totalMembers: leaderboard.entries.length,
      onTimeRate,
      hasAnyTodayMatrix,
    };
  }, [leaderboard]);

  const selectedLogDayPrayers = useMemo(() => {
    if (!selectedLog || !leaderboard) return undefined;
    const match = leaderboard.entries.find((e) => e.user_id === selectedLog.user_id);
    return match?.today_prayers;
  }, [leaderboard, selectedLog]);

  const handleSelectLog = (item: GroupPrayerLogItem) => {
    setNowMs(Date.now());
    setSelectedLog(item);
  };

  const handleEmptyJoinSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!emptyInviteInput.trim() || isLoading) return;
    const ok = await joinInviteInput(emptyInviteInput);
    if (ok) {
      setEmptyInviteInput('');
    }
  };

  // In-tab Group & Admin Settings sub-view
  if (showGroupSettings && activeGroup) {
    return <GroupSettingsView onBack={closeGroupSettings} />;
  }

  // In-tab Group Prayer Log sub-view
  if (showGroupPrayerLog && activeGroup) {
    return <GroupPrayerLogView onBack={closeGroupPrayerLog} />;
  }

  // 0-Group Empty State (Create / Join inside Leaderboard tab)
  if (groups.length === 0) {
    return (
      <div className="ss-screen">
        <header className="ss-header">
          <div style={{ minWidth: 0 }}>
            <h1 className="ss-title">Leaderboard</h1>
            <p className="ss-subtitle">
              Track monthly prayer consistency together with family &amp; friends
            </p>
          </div>
        </header>

        <div className="lb-empty-grid">
          <section className="card settings-card-stack">
            <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
              <div className="lb-empty-icon" aria-hidden="true">
                <Trophy size={22} />
              </div>
              <div>
                <h2 className="ss-section-title">Start a New Group</h2>
                <p className="field-hint" style={{ margin: '2px 0 0' }}>
                  Invite family or friends and customize scoring curves.
                </p>
              </div>
            </div>

            <p style={{ margin: 0, fontSize: 14.5, color: 'var(--color-on-surface-variant)' }}>
              Your personal prayer logs automatically count toward every group you belong to — no
              need to log prayers twice.
            </p>

            <button
              type="button"
              className="btn btn-primary btn-full btn-pill"
              disabled={isLoading}
              onClick={() => setCreateOpen(true)}
            >
              <Plus size={18} />
              Create New Group
            </button>
          </section>

          <section className="card">
            <form
              onSubmit={(e) => void handleEmptyJoinSubmit(e)}
              className="settings-card-stack"
            >
              <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
                <div className="lb-empty-icon" aria-hidden="true">
                  <UserPlus size={22} />
                </div>
                <div>
                  <h2 className="ss-section-title">Join a Group</h2>
                  <p className="field-hint" style={{ margin: '2px 0 0' }}>
                    Have an invite link or code from a group admin?
                  </p>
                </div>
              </div>

              <label className="field">
                <span className="field-label">Invite Link or Code</span>
                <input
                  type="text"
                  className="input"
                  value={emptyInviteInput}
                  onChange={(e) => setEmptyInviteInput(e.target.value)}
                  placeholder="Paste invite link or code"
                  autoCapitalize="characters"
                  autoCorrect="off"
                  spellCheck={false}
                />
              </label>

              <button
                type="submit"
                className="btn btn-secondary btn-full btn-pill"
                disabled={!emptyInviteInput.trim() || isLoading}
              >
                {isLoading ? <span className="spinner spinner-sm" /> : null}
                Join Group
              </button>
            </form>
          </section>
        </div>

        <CreateGroupModal
          open={createOpen}
          defaultTimezone={myLocation?.timezone}
          isLoading={isLoading}
          onClose={() => setCreateOpen(false)}
          onCreate={async (payload) => {
            const ok = await createGroup(payload);
            if (ok) setCreateOpen(false);
          }}
        />
      </div>
    );
  }

  const effectiveAsOfDate = leaderboard?.as_of_date ?? selectedLeaderboardDate;
  const isMonthComplete = Boolean(leaderboard?.is_month_complete);
  const isHistoricalSnapshot = Boolean(
    leaderboard &&
      !isMonthComplete &&
      (leaderboard.is_historical_snapshot || effectiveAsOfDate < groupTodayDate)
  );
  const isViewingActiveMonth = Boolean(
    leaderboard &&
      !isMonthComplete &&
      (isHistoricalSnapshot || monthStats?.hasAnyTodayMatrix || leaderboard.month === currentMonth)
  );
  const includeSnapshotYear = effectiveAsOfDate.slice(0, 4) !== groupTodayDate.slice(0, 4);
  const asOfWeekdayShort = formatWeekdayShortMonthDay(effectiveAsOfDate, includeSnapshotYear);
  const asOfShortDate = formatShortMonthDay(effectiveAsOfDate);
  const monthToDateRange = formatMonthToDateRange(effectiveAsOfDate);
  const fullMonthLabel = leaderboard ? formatMonthHeading(leaderboard.month) : '';
  const shortMonthLabel = leaderboard ? formatShortMonthHeading(leaderboard.month) : '';
  const legendLiveDate = leaderboard
    ? isHistoricalSnapshot
      ? asOfShortDate
      : resolveLegendLiveDate(leaderboard, viewerTodayDate)
    : '';

  return (
    <div className={`ss-screen ${isSpectatingActiveGroup ? 'spectator-readable' : ''}`.trim()}>
      {/* Compact Single-Row Screen Header */}
      <header className="lb-header">
        <div className="lb-header-title-wrap">
          <div className="lb-title-row">
            <h1
              className="ss-title lb-group-title truncate"
              onClick={() => {
                if (!isLoading) setSwitcherOpen(true);
              }}
              title="Switch group"
            >
              {activeGroup?.name ?? groups[0]?.name ?? 'Leaderboard'}
            </h1>
            <button
              type="button"
              className="lb-group-switch-btn"
              onClick={() => setSwitcherOpen(true)}
              disabled={isLoading}
              aria-label="Switch group"
              title="Switch group"
            >
              <ArrowLeftRight size={16} aria-hidden="true" />
            </button>
          </div>
          <div className="lb-subtitle-row">
            <p className="ss-subtitle">Monthly Leaderboard</p>
            {isSpectatingActiveGroup && (
              <span className="lb-spectator-pill" role="status">
                <Eye size={13} aria-hidden="true" />
                Viewing as Spectator
              </span>
            )}
          </div>
        </div>

        <div className="lb-header-actions">
          {isSpectatingActiveGroup ? (
            <button
              type="button"
              className="btn btn-tonal btn-sm btn-pill lb-header-log-pill"
              onClick={openGroupPrayerLog}
              disabled={!activeGroup}
              aria-label="Open prayer log"
              title="Prayer log"
            >
              <ScrollText size={16} aria-hidden="true" />
              <span>Prayer Log</span>
            </button>
          ) : (
            <button
              type="button"
              className="icon-btn"
              onClick={openGroupPrayerLog}
              disabled={!activeGroup}
              aria-label="Prayer log"
              title="Prayer log"
            >
              <ScrollText size={20} />
            </button>
          )}
          <button
            type="button"
            className="icon-btn"
            onClick={openGroupSettings}
            disabled={!activeGroup}
            aria-label={isSpectatingActiveGroup ? 'Group info' : 'Group settings'}
            title={isSpectatingActiveGroup ? 'Group info' : 'Group settings'}
          >
            <Users size={20} />
          </button>
          <button
            type="button"
            className="icon-btn"
            onClick={() => void refreshLeaderboard()}
            disabled={isLoading || !activeGroup}
            aria-label="Refresh leaderboard"
            title="Refresh leaderboard"
          >
            <RefreshCw size={20} className={isLoading ? 'ss-spin' : ''} />
          </button>
        </div>
      </header>

      {/* Body */}
      {leaderboard === null ? (
        <div
          className="card"
          style={{
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'center',
            gap: 10,
            padding: '28px 16px',
            color: 'var(--color-on-surface-variant)',
          }}
        >
          <span className="spinner spinner-sm" aria-hidden="true" />
          <span>Loading leaderboard...</span>
        </div>
      ) : (
        <div className="lb-layout">
          {/* Desktop / iPad Landscape Sticky Left Rail (>=1024px): Month Overview + Legend / Finalized Card */}
          <aside className="lb-spotlight-col lb-desktop-rail" aria-label="Month summary">
            {monthStats && (
              <section className="card settings-card-stack">
                <div
                  style={{
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'space-between',
                    gap: 8,
                    flexWrap: 'wrap',
                  }}
                >
                  <span style={{ fontWeight: 700, fontSize: 15 }}>Month Overview</span>
                  {isHistoricalSnapshot ? (
                    <span className="badge badge-secondary lb-legend-badge ss-tabular">
                      As of {asOfShortDate}
                    </span>
                  ) : isMonthComplete ? (
                    <span className="badge badge-secondary lb-legend-badge ss-tabular">
                      Final · {asOfShortDate}
                    </span>
                  ) : (
                    <span
                      className="field-hint"
                      style={{ display: 'inline-flex', alignItems: 'center', gap: 4 }}
                    >
                      <Users size={13} aria-hidden="true" />
                      {monthStats.totalMembers}{' '}
                      {monthStats.totalMembers === 1 ? 'member' : 'members'}
                      {spectatorCount > 0
                        ? ` · ${spectatorCount} ${spectatorCount === 1 ? 'spectator' : 'spectators'}`
                        : ''}
                    </span>
                  )}
                </div>

                <div className="lb-stats-grid">
                  <div className="lb-stat-tile">
                    <span className="lb-stat-label">Group Prayers</span>
                    <span className="lb-stat-value ss-tabular">
                      {monthStats.totalPrayers.toLocaleString()}
                    </span>
                    {monthStats.onTimeRate !== null && (
                      <span className="field-hint ss-tabular">
                        {monthStats.onTimeRate}% on-time
                      </span>
                    )}
                  </div>
                  <div className="lb-stat-tile">
                    <span className="lb-stat-label">Active Members</span>
                    <span className="lb-stat-value ss-tabular">
                      {monthStats.activeMembers} / {monthStats.totalMembers}
                    </span>
                    <span className="field-hint">
                      {isMonthComplete
                        ? `logged in ${shortMonthLabel}`
                        : isHistoricalSnapshot
                          ? `logged ${monthToDateRange}`
                          : 'logged this month'}
                    </span>
                  </div>
                </div>

                <div
                  style={{
                    display: 'flex',
                    alignItems: 'center',
                    gap: 6,
                    fontSize: 12.5,
                    color: 'var(--color-on-surface-variant)',
                  }}
                >
                  <Globe size={14} aria-hidden="true" style={{ flexShrink: 0 }} />
                  <span className="font-mono truncate">{leaderboard.timezone}</span>
                </div>

                <div className="lb-kbd-hint">
                  <kbd className="sidebar-kbd" style={{ display: 'inline-flex' }}>
                    [
                  </kbd>
                  <span>/</span>
                  <kbd className="sidebar-kbd" style={{ display: 'inline-flex' }}>
                    ]
                  </kbd>
                  <span>days · Shift + [ / ] months</span>
                </div>
              </section>
            )}

            {isMonthComplete ? (
              <section className="card lb-legend-card" aria-label="Completed month note">
                <div className="lb-legend-head">
                  <span className="lb-legend-title">Month Finalized</span>
                  <span className="badge badge-secondary lb-legend-badge ss-tabular">
                    Final · {asOfShortDate}
                  </span>
                </div>
                <div className="lb-legend-note">
                  <Trophy
                    size={14}
                    aria-hidden="true"
                    style={{ color: 'var(--color-secondary)', flexShrink: 0, marginTop: 2 }}
                  />
                  <span>
                    <strong>{fullMonthLabel}</strong> is complete. Cards display finalized monthly
                    points per prayer instead of daily prayer slots.
                  </span>
                </div>
              </section>
            ) : isViewingActiveMonth ? (
              <section
                className="card lb-legend-card"
                aria-label={isHistoricalSnapshot ? 'Snapshot prayers legend' : "Today's prayers legend"}
              >
                <div className="lb-legend-head">
                  <span className="lb-legend-title">
                    {isHistoricalSnapshot ? 'Daily Prayers Legend' : "Today's Prayers Legend"}
                  </span>
                  <span
                    className={`badge ${
                      isHistoricalSnapshot ? 'badge-secondary' : 'badge-primary'
                    } lb-legend-badge ss-tabular`}
                  >
                    {isHistoricalSnapshot ? `Snapshot · ${asOfShortDate}` : `Live · ${legendLiveDate}`}
                  </span>
                </div>

                <div className="lb-legend-grid">
                  <div className="lb-legend-pill">
                    <span className="lb-legend-swatch sw-ontime" aria-hidden="true" />
                    <span>On Time</span>
                  </div>
                  <div className="lb-legend-pill">
                    <span className="lb-legend-swatch sw-late" aria-hidden="true" />
                    <span>Late</span>
                  </div>
                  <div className="lb-legend-pill">
                    <span className="lb-legend-swatch sw-later" aria-hidden="true" />
                    <span>Later Day</span>
                  </div>
                  {isHistoricalSnapshot ? (
                    <div className="lb-legend-pill">
                      <span className="lb-legend-swatch sw-missed" aria-hidden="true" />
                      <span>Missed</span>
                    </div>
                  ) : showSlotLegend ? (
                    <>
                      <div className="lb-legend-pill">
                        <span className="lb-legend-swatch sw-open" aria-hidden="true" />
                        <span>Open Now</span>
                      </div>
                      <div className="lb-legend-pill">
                        <span className="lb-legend-swatch sw-missed" aria-hidden="true" />
                        <span>Missed</span>
                      </div>
                      <div className="lb-legend-pill">
                        <span className="lb-legend-swatch sw-upcoming" aria-hidden="true" />
                        <span>Upcoming</span>
                      </div>
                    </>
                  ) : (
                    <div className="lb-legend-pill">
                      <span className="lb-legend-swatch sw-empty" aria-hidden="true" />
                      <span>Not Logged</span>
                    </div>
                  )}
                </div>

                <div className="lb-legend-note">
                  <Globe
                    size={14}
                    aria-hidden="true"
                    style={{ color: 'var(--color-primary)', flexShrink: 0, marginTop: 2 }}
                  />
                  <span>
                    Each member&apos;s 5-prayer strip uses their <strong>own local timezone</strong>
                    . Tap any logged tile to inspect its prayer window &amp; scoring breakdown.
                  </span>
                </div>
              </section>
            ) : null}
          </aside>

          {/* Right / Main Rankings List */}
          <div className="lb-rankings-col">
            {/* Compact Single-Line Overview Strip (<1024px — keeps Golden #1 + Matrix above the fold) */}
            {monthStats && (
              <div className="lb-mobile-overview ss-tabular" aria-label="Month overview">
                <span className="lb-mobile-overview-metric">
                  <strong>{monthStats.totalPrayers.toLocaleString()}</strong> prayers
                  {monthStats.onTimeRate !== null && (
                    <>
                      {' '}
                      · <strong>{monthStats.onTimeRate}%</strong> on-time
                    </>
                  )}
                </span>
                <span className="lb-mobile-overview-metric">
                  <Users size={12} aria-hidden="true" />
                  <strong>{monthStats.totalMembers}</strong> ·{' '}
                  {isMonthComplete ? (
                    <span className="lb-overview-final">
                      <Trophy size={11} aria-hidden="true" />
                      Final · {asOfShortDate}
                    </span>
                  ) : isHistoricalSnapshot ? (
                    <span className="lb-overview-snapshot">{monthToDateRange}</span>
                  ) : (
                    <span className="lb-overview-live">
                      <span className="lb-live-dot" aria-hidden="true" />
                      Live
                    </span>
                  )}
                </span>
              </div>
            )}

            {/* Compact Color Legend (<1024px) during active month or historical snapshot */}
            {isViewingActiveMonth && (
              <div className="lb-mobile-legend" aria-label="Prayer status legend">
                <span className="lb-mobile-legend-item">
                  <span className="lb-legend-swatch sw-ontime" aria-hidden="true" />
                  On Time
                </span>
                <span className="lb-mobile-legend-item">
                  <span className="lb-legend-swatch sw-late" aria-hidden="true" />
                  Late
                </span>
                <span className="lb-mobile-legend-item">
                  <span className="lb-legend-swatch sw-later" aria-hidden="true" />
                  Later
                </span>
                {isHistoricalSnapshot ? (
                  <span className="lb-mobile-legend-item">
                    <span className="lb-legend-swatch sw-missed" aria-hidden="true" />
                    Missed
                  </span>
                ) : showSlotLegend ? (
                  <>
                    <span className="lb-mobile-legend-item">
                      <span className="lb-legend-swatch sw-open" aria-hidden="true" />
                      Open Now
                    </span>
                    <span className="lb-mobile-legend-item">
                      <span className="lb-legend-swatch sw-missed" aria-hidden="true" />
                      Missed
                    </span>
                    <span className="lb-mobile-legend-item">
                      <span className="lb-legend-swatch sw-upcoming" aria-hidden="true" />
                      Upcoming
                    </span>
                  </>
                ) : (
                  <span className="lb-mobile-legend-item">
                    <span className="lb-legend-swatch sw-empty" aria-hidden="true" />
                    Not Yet
                  </span>
                )}
              </div>
            )}

            {leaderboard.entries.length === 0 ? (
              <div
                className="card"
                style={{
                  textAlign: 'center',
                  padding: '28px 16px',
                  color: 'var(--color-on-surface-variant)',
                }}
              >
                {spectatorCount > 0 || isSpectatingActiveGroup
                  ? 'No competing members in this group yet.'
                  : 'No members in this group yet.'}
              </div>
            ) : (
              leaderboard.entries.map((entry) => (
                <LeaderboardRow
                  key={entry.user_id}
                  entry={entry}
                  leaderboard={leaderboard}
                  currentMonth={currentMonth}
                  groupTimezone={groupTimezone}
                  viewerTimezone={viewerTimezone}
                  viewerTodayDate={viewerTodayDate}
                  effectiveAsOfDate={effectiveAsOfDate}
                  isHistoricalSnapshot={isHistoricalSnapshot}
                  asOfWeekdayShort={asOfWeekdayShort}
                  asOfShortDate={asOfShortDate}
                  use24Hour={use24Hour}
                  onSelectLog={handleSelectLog}
                />
              ))
            )}
          </div>
        </div>
      )}

      {/* Floating Bottom Dual-Chevron Day & Month Stepping Pill */}
      <LeaderboardDateDock
        selectedDate={selectedLeaderboardDate}
        todayDate={groupTodayDate}
        isMonthComplete={isMonthComplete}
        onChangeDay={changeLeaderboardDay}
        onChangeMonth={changeLeaderboardMonth}
        onJumpToLatest={jumpLeaderboardToLatest}
      />

      {/* Switch Group Modal / Sheet */}
      <GroupSwitcherSheet
        open={switcherOpen}
        groups={groups}
        activeGroupId={activeGroup?.id ?? null}
        pendingInviteCode={pendingInviteCode}
        isPureSpectator={isPureSpectator}
        isLoading={isLoading}
        onClose={() => setSwitcherOpen(false)}
        onSelectGroup={openGroup}
        onOpenCreateGroup={() => setCreateOpen(true)}
        onJoinInvite={joinInviteInput}
      />

      {/* Create New Group Modal */}
      <CreateGroupModal
        open={createOpen}
        defaultTimezone={myLocation?.timezone}
        isLoading={isLoading}
        onClose={() => setCreateOpen(false)}
        onCreate={async (payload) => {
          const ok = await createGroup(payload);
          if (ok) setCreateOpen(false);
        }}
      />

      {/* Shared Prayer Log Detail Sheet (opened instantly from any logged matrix tile) */}
      {activeGroup && (
        <PrayerLogDetailSheet
          item={selectedLog}
          groupName={activeGroup.name}
          groupTimezone={groupTimezone}
          viewerTimezone={viewerTimezone}
          currentUserId={currentUser?.id ?? null}
          use24Hour={use24Hour}
          nowMs={nowMs}
          scoringRule={
            selectedLog && normalizedScoring
              ? getRuleForPrayer(normalizedScoring, selectedLog.prayer)
              : null
          }
          dayPrayers={selectedLogDayPrayers}
          onSelectLog={handleSelectLog}
          onClose={() => setSelectedLog(null)}
        />
      )}
    </div>
  );
};

interface LeaderboardRowProps {
  entry: LeaderboardEntryDto;
  leaderboard: LeaderboardResponse;
  currentMonth: string;
  groupTimezone: string;
  viewerTimezone: string;
  viewerTodayDate: string;
  effectiveAsOfDate: string;
  isHistoricalSnapshot: boolean;
  asOfWeekdayShort: string;
  asOfShortDate: string;
  use24Hour: boolean;
  onSelectLog: (log: GroupPrayerLogItem) => void;
}

const LeaderboardRow: React.FC<LeaderboardRowProps> = ({
  entry,
  leaderboard,
  currentMonth,
  groupTimezone,
  viewerTimezone,
  viewerTodayDate,
  effectiveAsOfDate,
  isHistoricalSnapshot,
  asOfWeekdayShort,
  asOfShortDate,
  use24Hour,
  onSelectLog,
}) => {
  const cardRef = useRef<HTMLElement | null>(null);
  const avatarWrapRef = useRef<HTMLSpanElement | null>(null);

  const isGoldLeader = isGoldLeaderEntry(leaderboard, entry);
  const eyebrow = useMemo(
    () =>
      computeLeaderEyebrow(leaderboard, entry, {
        isHistoricalSnapshot,
        snapshotShortDate: asOfShortDate,
      }),
    [asOfShortDate, entry, isHistoricalSnapshot, leaderboard]
  );
  const stripMode = useMemo(
    () => resolveEntryStripMode(leaderboard, entry, currentMonth),
    [currentMonth, entry, leaderboard]
  );

  const hasStreak = entry.active_streak !== undefined;
  const activeStreak = entry.active_streak ?? 0;
  const isAtRisk = entry.streak_status === 'at_risk';
  const hasMultiplier =
    entry.weekly_multiplier_pct !== undefined || entry.weekly_multiplier !== undefined;
  const multiplierPct =
    entry.weekly_multiplier_pct ?? Math.round((entry.weekly_multiplier ?? 1) * 100);
  const isMultiplierBoosted = multiplierPct > 100;
  const bonusPoints = entry.day_completion_bonus_points ?? 0;

  // Dynamically anchor the 2-layer satin shine precisely on the #1 leader's avatar center
  useLayoutEffect(() => {
    if (!isGoldLeader) return;
    const cardEl = cardRef.current;
    const avatarEl = avatarWrapRef.current;
    if (!cardEl || !avatarEl) return;

    const syncShineCenter = () => {
      const cardRect = cardEl.getBoundingClientRect();
      const avRect = avatarEl.getBoundingClientRect();
      if (cardRect.width <= 0 || avRect.width <= 0) return;
      const cx = Math.round(avRect.left - cardRect.left + avRect.width / 2);
      const cy = Math.round(avRect.top - cardRect.top + avRect.height / 2);
      const diameter = Math.round(Math.max(cardRect.width * 1.9, 640));
      cardEl.style.setProperty('--shine-cx', `${cx}px`);
      cardEl.style.setProperty('--shine-cy', `${cy}px`);
      cardEl.style.setProperty('--shine-size', `${diameter}px`);
    };

    syncShineCenter();
    const rafId =
      typeof requestAnimationFrame === 'function'
        ? requestAnimationFrame(syncShineCenter)
        : null;

    let ro: ResizeObserver | null = null;
    if (typeof ResizeObserver !== 'undefined') {
      ro = new ResizeObserver(syncShineCenter);
      ro.observe(cardEl);
      ro.observe(avatarEl);
    }
    window.addEventListener('resize', syncShineCenter);

    return () => {
      if (rafId !== null && typeof cancelAnimationFrame === 'function') {
        cancelAnimationFrame(rafId);
      }
      ro?.disconnect();
      window.removeEventListener('resize', syncShineCenter);
    };
  }, [isGoldLeader, eyebrow, stripMode, bonusPoints, entry.display_name, entry.rank]);

  const todayMatrix = useMemo(() => {
    if (stripMode !== 'today_matrix') return null;
    return buildTodayMatrixCells(entry, groupTimezone, use24Hour);
  }, [entry, groupTimezone, stripMode, use24Hour]);

  const tzChip = useMemo(() => {
    if (stripMode !== 'today_matrix') return null;
    const referenceDate = isHistoricalSnapshot ? effectiveAsOfDate : viewerTodayDate;
    return formatMatrixTimezoneChip(entry, viewerTimezone, referenceDate);
  }, [effectiveAsOfDate, entry, isHistoricalSnapshot, stripMode, viewerTodayDate, viewerTimezone]);

  const shortMonthLabel = useMemo(
    () => formatShortMonthHeading(leaderboard.month),
    [leaderboard.month]
  );
  const fullMonthLabel = useMemo(
    () => formatMonthHeading(leaderboard.month),
    [leaderboard.month]
  );

  const bonusTooltip = entry.completed_days_count
    ? `${entry.completed_days_count} completed 5/5 ${entry.completed_days_count === 1 ? 'day' : 'days'} (+${bonusPoints.toLocaleString()} pts)`
    : `Full-day completion bonuses (+${bonusPoints.toLocaleString()} pts)`;

  const bonusPill =
    bonusPoints > 0 ? (
      <span className="lb-bonus-pill ss-tabular" title={bonusTooltip} aria-label={bonusTooltip}>
        <span aria-hidden="true">★</span> +{bonusPoints.toLocaleString()} bonus
      </span>
    ) : null;

  return (
    <article
      ref={cardRef}
      className={`card lb-entry-card ${isGoldLeader ? 'lb-entry-first' : ''}`.trim()}
    >
      {/* 2-Layer Card-Spanning Satin Ambient Shine (#1 Leader Only) */}
      {isGoldLeader && (
        <div className="card-shine-layer" aria-hidden="true">
          <div className="card-shine-anchor">
            <div className="card-shine-glow" />
            <div className="card-shine-rays-mask">
              <div className="card-shine-rays" />
            </div>
          </div>
        </div>
      )}

      {/* Built-in Leader / Month Winner Eyebrow (#1 Only) */}
      {eyebrow && (
        <div className="lb-first-eyebrow">
          <span className="lb-first-tag">
            {eyebrow.kind === 'winner' ? (
              <Trophy size={11} aria-hidden="true" />
            ) : (
              <Crown size={11} aria-hidden="true" />
            )}
            <span>{eyebrow.label}</span>
          </span>
          {eyebrow.marginText && (
            <span className="lb-first-lead ss-tabular">{eyebrow.marginText}</span>
          )}
        </div>
      )}

      {/* Top Monthly Standing Row */}
      <div className="lb-entry-top">
        <div className="lb-entry-identity">
          <span
            className={`lb-rank-pill ss-tabular ${
              isGoldLeader ? 'lb-rank-first' : 'badge-solid'
            }`}
            aria-label={
              isGoldLeader
                ? leaderboard.is_month_complete
                  ? 'Rank 1, Month Winner'
                  : 'Rank 1, Current Leader'
                : `Rank ${entry.rank}`
            }
          >
            {isGoldLeader && <Crown size={12} aria-hidden="true" />}#{entry.rank}
          </span>

          <span
            ref={isGoldLeader ? avatarWrapRef : undefined}
            className={`lb-avatar-slot ${isGoldLeader ? 'lb-avatar-gold' : ''}`.trim()}
          >
            <UserAvatar
              displayName={entry.display_name}
              avatarUrl={entry.avatar_url}
              size={40}
              borderVariant={isGoldLeader ? 'secondary' : 'default'}
            />
          </span>

          <div className="lb-entry-name-block">
            <div className="lb-entry-name-row">
              <span className="lb-entry-name">{entry.display_name}</span>
              {hasStreak && (
                <span
                  className={`lb-inline-streak ss-tabular ${
                    isAtRisk ? 'at-risk' : activeStreak === 0 ? 'zero' : ''
                  }`.trim()}
                  title={
                    isAtRisk
                      ? `${activeStreak}-day streak (at risk until Fajr)`
                      : activeStreak > 0
                        ? `${activeStreak}-day active streak`
                        : 'No active streak'
                  }
                  aria-label={
                    isAtRisk
                      ? `${activeStreak}-day streak at risk`
                      : `${activeStreak}-day streak`
                  }
                >
                  <Flame size={11} aria-hidden="true" />
                  {activeStreak}d
                </span>
              )}
            </div>
            <div className="lb-entry-sub ss-tabular">
              {entry.prayers_logged} logged · {entry.on_time_count} on-time · {entry.late_count}{' '}
              late
            </div>
            {bonusPill && (
              <div className="lb-monthly-bonus-row lb-bonus-compact">{bonusPill}</div>
            )}
          </div>
        </div>

        <div className="lb-score-col">
          <span className="lb-entry-points ss-tabular">
            {entry.total_points.toLocaleString()} pts
          </span>
          {(bonusPill || hasMultiplier) && (
            <div className="lb-score-badges">
              {bonusPill && <span className="lb-bonus-wide">{bonusPill}</span>}
              {hasMultiplier && (
                <span
                  className={`lb-mult-badge ss-tabular ${isMultiplierBoosted ? '' : 'base'}`.trim()}
                  title={`Current weekly prayer multiplier: ${formatMultiplierPct(multiplierPct)}`}
                  aria-label={`Weekly multiplier ${formatMultiplierPct(multiplierPct)}`}
                >
                  {isMultiplierBoosted && <Zap size={10} aria-hidden="true" />}
                  {formatMultiplierPct(multiplierPct)}
                </span>
              )}
            </div>
          )}
        </div>
      </div>

      {/* Bottom Strip: Active/Snapshot 5-Prayer Daily Matrix / Unconfigured Note / Completed Month Points */}
      {stripMode === 'today_matrix' && todayMatrix && (
        <div className="lb-matrix-section">
          <div className="lb-matrix-head">
            <div className="lb-matrix-context ss-tabular">
              <span>{isHistoricalSnapshot ? asOfWeekdayShort : 'Today'}</span>
              {tzChip && (
                <span className="lb-matrix-tz-chip font-mono" title={tzChip.title}>
                  {tzChip.hasGlobe && <Globe size={10} aria-hidden="true" />}
                  <span>{tzChip.text}</span>
                </span>
              )}
            </div>
            {todayMatrix.isPerfect ? (
              <span className="perfect-day-pill ss-tabular">★ 5/5</span>
            ) : (
              <span className="lb-matrix-progress ss-tabular">{todayMatrix.loggedCount}/5</span>
            )}
          </div>

          <div
            className="lb-matrix-grid"
            role="group"
            aria-label={
              isHistoricalSnapshot
                ? `${entry.display_name}'s prayers on ${asOfWeekdayShort}`
                : `${entry.display_name}'s prayers today`
            }
          >
            {todayMatrix.cells.map((cell) => {
              if (!cell.log) {
                const stateClass = MATRIX_STATE_CLASS[cell.state];
                const slotDescriptor =
                  cell.state === 'open'
                    ? cell.windowEndLabel
                      ? `open now until ${cell.windowEndLabel}`
                      : 'open now'
                    : cell.state === 'missed'
                      ? 'missed'
                      : cell.state === 'upcoming'
                        ? 'upcoming'
                        : 'not logged';
                return (
                  <div
                    key={cell.prayer}
                    className={`mcell ${stateClass}`}
                    aria-label={`${entry.display_name} ${cell.label} ${slotDescriptor}`}
                    title={`${entry.display_name} · ${cell.label} (${slotDescriptor})`}
                  >
                    <span className="mcell-prayer">
                      <span className="mcell-prayer-full">{cell.label}</span>
                      <span className="mcell-prayer-short" aria-hidden="true">
                        {cell.shortLabel}
                      </span>
                    </span>
                    <span className="mcell-sub ss-tabular">{cell.subText}</span>
                    <span className="mcell-time ss-tabular" aria-hidden={!cell.timeText}>
                      {cell.timeText ?? '\u00A0'}
                    </span>
                  </div>
                );
              }

              const statusLabel = getTimingStatusMeta(cell.log.timing_status).label;
              const stateClass = MATRIX_STATE_CLASS[cell.state];
              const log = cell.log;

              return (
                <button
                  key={cell.prayer}
                  type="button"
                  className={`mcell interactive ${stateClass}`}
                  onClick={() => onSelectLog(log)}
                  aria-label={`Inspect ${entry.display_name}'s ${cell.label} log (${statusLabel})`}
                  title={`${entry.display_name} · ${cell.label} (${statusLabel}${cell.timeText ? ` · ${cell.timeText}` : ''})`}
                >
                  <span className="mcell-prayer">
                    <span className="mcell-prayer-full">{cell.label}</span>
                    <span className="mcell-prayer-short" aria-hidden="true">
                      {cell.shortLabel}
                    </span>
                  </span>
                  <span className="mcell-sub ss-tabular">{cell.subText}</span>
                  <span className="mcell-time ss-tabular">{cell.timeText}</span>
                </button>
              );
            })}
          </div>
        </div>
      )}

      {stripMode === 'unconfigured_location' && (
        <div className="lb-matrix-section">
          <p className="lb-matrix-unconfigured">Prayer location not configured</p>
        </div>
      )}

      {stripMode === 'monthly_points' && (
        <div className="lb-matrix-section">
          <div className="lb-matrix-head">
            <div className="lb-matrix-context ss-tabular">
              <span>{shortMonthLabel} points</span>
            </div>
            <span className="lb-matrix-progress ss-tabular">
              {entry.prayers_logged > 0
                ? `${Math.round((entry.on_time_count / entry.prayers_logged) * 100)}% on-time`
                : 'No logs'}
            </span>
          </div>

          <div
            className="lb-matrix-grid"
            role="group"
            aria-label={`${entry.display_name}'s ${fullMonthLabel} points per prayer`}
          >
            {PRAYER_NAMES.map((prayer) => {
              const pts = entry.per_prayer_points?.[prayer] ?? 0;
              return (
                <div
                  key={prayer}
                  className="mcell st-month-pts"
                  title={`${entry.display_name} · ${PRAYER_LABELS[prayer]} in ${fullMonthLabel}: ${pts.toLocaleString()} pts`}
                >
                  <span className="mcell-prayer">
                    <span className="mcell-prayer-full">{PRAYER_LABELS[prayer]}</span>
                    <span className="mcell-prayer-short" aria-hidden="true">
                      {PRAYER_SHORT_LABELS[prayer]}
                    </span>
                  </span>
                  <span className="mcell-sub ss-tabular">{pts.toLocaleString()}</span>
                  <span className="mcell-time">pts</span>
                </div>
              );
            })}
          </div>
        </div>
      )}
    </article>
  );
};
