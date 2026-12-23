import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  AlertCircle,
  ArrowLeft,
  ArrowUpDown,
  Check,
  ChevronDown,
  Filter,
  Globe,
  RefreshCw,
  ScrollText,
  Sparkles,
  Users,
  Zap,
} from 'lucide-react';
import { LeaderboardMonthDock } from '../components/LeaderboardMonthDock';
import { SegmentedControl, SheetModal, UserAvatar } from '../components/ui';
import {
  computeWindowBarMetrics,
  formatElapsedMinutes,
  formatLogDayHeading,
  formatMinutesDuration,
  formatPrayedTimingLine,
  formatRelativeLoggedAt,
  formatShortCalendarDate,
  formatShortTimezoneLabel,
  formatTimestampWithOptionalDate,
  getTimingStatusMeta,
  groupLogsForTimeline,
  isDifferentTimezone,
  resolveValidTimezone,
} from '../lib/prayerLogFormat';
import { formatMonthHeading, formatTimeInTimezone } from '../lib/prayerTime';
import { formatMultiplierPct, getRuleForPrayer, normalizeScoringConfig } from '../lib/scoring';
import { getDeviceTimezone } from '../lib/worldCities';
import { useApp } from '../state/AppContext';
import {
  PRAYER_LABELS,
  PRAYER_NAMES,
  type GroupMemberDto,
  type GroupPrayerLogItem,
  type GroupPrayerLogsResponse,
  type GroupPrayerLogsSort,
  type PrayerLogTimingStatus,
  type PrayerName,
} from '../types/api';
import './SocialSettings.css';

const PAGE_LIMIT = 50;

const SORT_OPTIONS: ReadonlyArray<{ value: GroupPrayerLogsSort; label: string }> = [
  { value: 'recent', label: 'Logged Recently' },
  { value: 'prayer_time', label: 'Prayer Time' },
];

export interface GroupPrayerLogViewProps {
  onBack: () => void;
}

export const GroupPrayerLogView: React.FC<GroupPrayerLogViewProps> = ({ onBack }) => {
  const {
    api,
    activeGroup,
    currentUser,
    myLocation,
    selectedMonth,
    leaderboard,
    resolvedTimeFormat,
    changeMonth,
  } = useApp();

  const use24Hour = resolvedTimeFormat === '24h';
  const deviceTz = useMemo(() => getDeviceTimezone(), []);

  // Filter & sort state (defaults: all members/prayers/statuses, sort = recent)
  const [memberFilter, setMemberFilter] = useState<string | null>(null);
  const [prayerFilter, setPrayerFilter] = useState<PrayerName | null>(null);
  const [statusFilter, setStatusFilter] = useState<PrayerLogTimingStatus | null>(null);
  const [sort, setSort] = useState<GroupPrayerLogsSort>('recent');

  // Data, pagination, loading & error state
  const [responseMeta, setResponseMeta] = useState<Omit<GroupPrayerLogsResponse, 'items'> | null>(
    null
  );
  const [items, setItems] = useState<GroupPrayerLogItem[]>([]);
  const [isInitialLoading, setIsInitialLoading] = useState(true);
  const [isRefreshing, setIsRefreshing] = useState(false);
  const [isLoadingMore, setIsLoadingMore] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [loadMoreError, setLoadMoreError] = useState<string | null>(null);

  // Modals
  const [selectedLog, setSelectedLog] = useState<GroupPrayerLogItem | null>(null);
  const [memberPickerOpen, setMemberPickerOpen] = useState(false);

  // Live relative-time ticker (updates every 60s)
  const [nowMs, setNowMs] = useState<number>(() => Date.now());
  useEffect(() => {
    const id = window.setInterval(() => setNowMs(Date.now()), 60_000);
    return () => window.clearInterval(id);
  }, []);

  // Sequence counter to discard stale out-of-order responses
  const requestSeqRef = useRef(0);

  const activeGroupId = activeGroup?.id ?? null;

  // Reset filters & selection when active group changes
  useEffect(() => {
    setMemberFilter(null);
    setPrayerFilter(null);
    setStatusFilter(null);
    setSort('recent');
    setSelectedLog(null);
    setMemberPickerOpen(false);
    setResponseMeta(null);
    setItems([]);
  }, [activeGroupId]);

  // Clear open log detail modal when month switches
  useEffect(() => {
    setSelectedLog(null);
  }, [selectedMonth]);

  // If the currently filtered member is no longer in the group, reset member filter
  useEffect(() => {
    if (!activeGroup || !memberFilter) return;
    const stillMember = activeGroup.members.some((m) => m.user_id === memberFilter);
    if (!stillMember) {
      setMemberFilter(null);
    }
  }, [activeGroup, memberFilter]);

  const effectiveGroupTimezone =
    responseMeta?.timezone || leaderboard?.timezone || activeGroup?.timezone || deviceTz;

  const viewerTimezone =
    myLocation?.timezone || currentUser?.location?.timezone || effectiveGroupTimezone || deviceTz;

  const hasActiveFilters =
    memberFilter !== null || prayerFilter !== null || statusFilter !== null;

  const clearFilters = useCallback(() => {
    setMemberFilter(null);
    setPrayerFilter(null);
    setStatusFilter(null);
  }, []);

  const fetchLogs = useCallback(
    async (opts: { mode: 'initial' | 'refresh' | 'more'; cursor?: string | null }) => {
      if (!activeGroupId) return;
      const seq = ++requestSeqRef.current;

      if (opts.mode === 'initial') {
        setIsInitialLoading(true);
        setErrorMessage(null);
        setLoadMoreError(null);
        setResponseMeta(null);
        setItems([]);
      } else if (opts.mode === 'refresh') {
        setIsRefreshing(true);
        setErrorMessage(null);
        setLoadMoreError(null);
      } else {
        setIsLoadingMore(true);
        setLoadMoreError(null);
      }

      try {
        const res = await api.getGroupLeaderboardLogs(activeGroupId, {
          month: selectedMonth,
          user_id: memberFilter ?? undefined,
          prayer: prayerFilter ?? undefined,
          status: statusFilter ?? undefined,
          sort,
          limit: PAGE_LIMIT,
          cursor: opts.mode === 'more' ? (opts.cursor ?? undefined) : undefined,
        });

        if (seq !== requestSeqRef.current) return;

        const { items: nextItems, ...meta } = res;
        setResponseMeta(meta);
        setNowMs(Date.now());

        if (opts.mode === 'more') {
          setItems((prev) => {
            const seen = new Set(prev.map((i) => i.id));
            const appended = nextItems.filter((i) => !seen.has(i.id));
            return [...prev, ...appended];
          });
        } else {
          setItems(nextItems);
        }
      } catch (err) {
        if (seq !== requestSeqRef.current) return;
        const msg = err instanceof Error ? err.message : 'Failed to load prayer log.';
        if (opts.mode === 'more') {
          setLoadMoreError(msg);
        } else {
          setErrorMessage(msg);
        }
      } finally {
        if (seq === requestSeqRef.current) {
          setIsInitialLoading(false);
          setIsRefreshing(false);
          setIsLoadingMore(false);
        }
      }
    },
    [activeGroupId, api, memberFilter, prayerFilter, selectedMonth, sort, statusFilter]
  );

  // Automatically fetch page 1 when group, month, filters, or sort change
  useEffect(() => {
    if (!activeGroupId) return;
    void fetchLogs({ mode: 'initial' });
  }, [activeGroupId, fetchLogs]);

  // Keyboard shortcuts [ and ] for iPad Magic Keyboard & Desktop (matching LeaderboardScreen)
  useEffect(() => {
    if (!activeGroup || selectedLog !== null || memberPickerOpen) return;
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
      if (e.key === '[') {
        e.preventDefault();
        changeMonth(-1);
      } else if (e.key === ']') {
        e.preventDefault();
        changeMonth(1);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [activeGroup, changeMonth, memberPickerOpen, selectedLog]);

  // Ordered member list for filter sidebar & mobile picker (current user first, then group order)
  const orderedMembers = useMemo<GroupMemberDto[]>(() => {
    if (!activeGroup) return [];
    const members = [...activeGroup.members];
    if (!currentUser) return members;
    members.sort((a, b) => {
      if (a.user_id === currentUser.id) return -1;
      if (b.user_id === currentUser.id) return 1;
      return a.display_name.localeCompare(b.display_name);
    });
    return members;
  }, [activeGroup, currentUser]);

  // Monthly per-member prayer counts from synchronized leaderboard (when on same group & month)
  const memberMonthlyCounts = useMemo(() => {
    if (
      !activeGroup ||
      !leaderboard ||
      leaderboard.group_id !== activeGroup.id ||
      leaderboard.month !== selectedMonth
    ) {
      return null;
    }
    const map = new Map<string, number>();
    let total = 0;
    for (const entry of leaderboard.entries) {
      map.set(entry.user_id, entry.prayers_logged);
      total += entry.prayers_logged;
    }
    return { byUser: map, total };
  }, [activeGroup, leaderboard, selectedMonth]);

  const activeMemberObj = useMemo(
    () => (memberFilter ? orderedMembers.find((m) => m.user_id === memberFilter) ?? null : null),
    [memberFilter, orderedMembers]
  );

  const normalizedScoring = useMemo(
    () => (activeGroup ? normalizeScoringConfig(activeGroup.scoring_config) : null),
    [activeGroup]
  );

  const dayGroups = useMemo(
    () => groupLogsForTimeline(items, sort, viewerTimezone),
    [items, sort, viewerTimezone]
  );

  if (!activeGroup) return null;

  const isMetaCurrent =
    responseMeta !== null &&
    responseMeta.group_id === activeGroup.id &&
    responseMeta.month === selectedMonth &&
    responseMeta.sort === sort;
  const summary =
    !isInitialLoading && !errorMessage && isMetaCurrent ? responseMeta.summary : null;
  const isMonthComplete = isMetaCurrent
    ? responseMeta.is_month_complete
    : leaderboard?.group_id === activeGroup.id && leaderboard.month === selectedMonth
      ? leaderboard.is_month_complete
      : false;
  const monthLabel = formatMonthHeading(selectedMonth);
  const onTimeRate =
    summary && summary.total_logs > 0
      ? Math.round((summary.on_time_count / summary.total_logs) * 100)
      : null;

  const handleRefresh = () => {
    void fetchLogs({ mode: 'refresh' });
  };

  const handleLoadMore = () => {
    if (
      !isMetaCurrent ||
      !responseMeta?.has_more ||
      !responseMeta.next_cursor ||
      isLoadingMore ||
      isRefreshing ||
      isInitialLoading
    ) {
      return;
    }
    void fetchLogs({ mode: 'more', cursor: responseMeta.next_cursor });
  };

  const toggleStatusFilter = (target: PrayerLogTimingStatus) => {
    setStatusFilter((prev) => (prev === target ? null : target));
  };

  const toggleSort = () => {
    setSort((prev) => (prev === 'recent' ? 'prayer_time' : 'recent'));
  };

  return (
    <div className="ss-screen">
      {/* Sub-view Back Bar + Header (same in-tab idiom as GroupSettingsView) */}
      <div className="gs-back-row">
        <button
          type="button"
          className="btn btn-ghost btn-sm"
          onClick={onBack}
          style={{ paddingLeft: 4 }}
        >
          <ArrowLeft size={17} aria-hidden="true" />
          Back to Leaderboard
        </button>
      </div>

      <header className="ss-header">
        <div style={{ minWidth: 0 }}>
          <h1 className="ss-title">Group Prayer Log</h1>
          <p className="ss-subtitle truncate">{activeGroup.name}</p>
        </div>
        <div className="lb-header-actions">
          <button
            type="button"
            className="icon-btn"
            onClick={handleRefresh}
            disabled={isInitialLoading || isRefreshing}
            aria-label="Refresh prayer log"
            title="Refresh prayer log"
          >
            <RefreshCw
              size={20}
              className={isInitialLoading || isRefreshing ? 'ss-spin' : ''}
              aria-hidden="true"
            />
          </button>
        </div>
      </header>

      {/* Main Responsive Layout (Desktop 320px sticky left rail + 1fr Timeline Feed) */}
      <div className="lb-layout">
        {/* Desktop / iPad Landscape Sticky Left Rail (>=1024px) */}
        <aside className="lb-spotlight-col log-desktop-rail" aria-label="Log summary and filters">
          {/* Log Summary Card */}
          <section className="card log-summary-card">
            <div className="log-summary-head">
              <span className="log-summary-title">Log Summary</span>
              <span className="badge log-badge-muted ss-tabular">{monthLabel}</span>
            </div>

            <div className="lb-stats-grid">
              <div className="lb-stat-tile">
                <span className="lb-stat-label">Matching Logs</span>
                <span className="lb-stat-value ss-tabular">
                  {summary ? summary.total_logs.toLocaleString() : '—'}
                </span>
                <span className="field-hint ss-tabular">
                  {onTimeRate !== null ? `${onTimeRate}% on-time` : 'no logs yet'}
                </span>
              </div>
              <div className="lb-stat-tile">
                <span className="lb-stat-label">Prayer Points</span>
                <span
                  className="lb-stat-value ss-tabular"
                  style={{ color: 'var(--color-primary)' }}
                >
                  {summary ? summary.total_prayer_points.toLocaleString() : '—'}
                </span>
                <span
                  className="field-hint ss-tabular"
                  title={
                    summary && summary.day_completion_bonus_points > 0
                      ? `Includes +${summary.day_completion_bonus_points.toLocaleString()} day-completion bonus pts`
                      : undefined
                  }
                >
                  {summary
                    ? `${summary.completed_days_count} perfect 5/5 ${summary.completed_days_count === 1 ? 'day' : 'days'}`
                    : '—'}
                </span>
              </div>
            </div>

            <div className="log-summary-footer">
              <span className="log-summary-tz">
                <Globe size={13} aria-hidden="true" style={{ flexShrink: 0 }} />
                <span className="font-mono truncate">{effectiveGroupTimezone}</span>
              </span>
              <span className="log-kbd-compact">
                <kbd className="sidebar-kbd" style={{ display: 'inline-flex' }}>
                  [
                </kbd>
                <kbd className="sidebar-kbd" style={{ display: 'inline-flex' }}>
                  ]
                </kbd>
                <span>month</span>
              </span>
            </div>
          </section>

          {/* Inline Participant / Prayer / Timing Status / Sort Panel */}
          <section className="card log-filter-panel">
            <div className="log-filter-section">
              <div className="log-filter-head">
                <span>Participant</span>
                {hasActiveFilters && (
                  <button
                    type="button"
                    className="log-clear-btn"
                    onClick={clearFilters}
                  >
                    Reset all
                  </button>
                )}
              </div>

              <div className="log-member-list" role="radiogroup" aria-label="Filter by participant">
                <button
                  type="button"
                  role="radio"
                  aria-checked={memberFilter === null}
                  className={`log-member-item ${memberFilter === null ? 'selected' : ''}`}
                  onClick={() => setMemberFilter(null)}
                >
                  <span className="log-member-left">
                    <span className="log-all-members-icon" aria-hidden="true">
                      <Users size={13} />
                    </span>
                    <span className="truncate">All Members</span>
                  </span>
                  {memberMonthlyCounts && (
                    <span className="log-member-count ss-tabular">
                      {memberMonthlyCounts.total}
                    </span>
                  )}
                </button>

                {orderedMembers.map((member) => {
                  const isMe = member.user_id === currentUser?.id;
                  const isSelected = memberFilter === member.user_id;
                  const isRemote = isDifferentTimezone(member.timezone, viewerTimezone);
                  const count = memberMonthlyCounts?.byUser.get(member.user_id);

                  return (
                    <button
                      key={member.user_id}
                      type="button"
                      role="radio"
                      aria-checked={isSelected}
                      className={`log-member-item ${isSelected ? 'selected' : ''}`}
                      onClick={() => setMemberFilter(member.user_id)}
                    >
                      <span className="log-member-left">
                        <UserAvatar
                          displayName={member.display_name}
                          avatarUrl={member.avatar_url}
                          size={24}
                          borderVariant={isMe ? 'primary' : 'default'}
                        />
                        <span className="truncate">
                          {member.display_name}
                          {isMe ? ' (You)' : ''}
                        </span>
                        {isRemote && member.timezone && (
                          <span className="log-member-tz-tag font-mono">
                            {formatShortTimezoneLabel(member.timezone)}
                          </span>
                        )}
                      </span>
                      {count !== undefined && (
                        <span className="log-member-count ss-tabular">{count}</span>
                      )}
                    </button>
                  );
                })}
              </div>
            </div>

            <div className="log-filter-section">
              <div className="log-filter-head">
                <span>Prayer</span>
              </div>
              <div className="log-chip-wrap" role="group" aria-label="Filter by prayer">
                <button
                  type="button"
                  aria-pressed={prayerFilter === null}
                  className={`log-fchip ${prayerFilter === null ? 'active' : ''}`}
                  onClick={() => setPrayerFilter(null)}
                >
                  All
                </button>
                {PRAYER_NAMES.map((prayer) => (
                  <button
                    key={prayer}
                    type="button"
                    aria-pressed={prayerFilter === prayer}
                    className={`log-fchip ${prayerFilter === prayer ? 'active' : ''}`}
                    onClick={() => setPrayerFilter(prayer)}
                  >
                    {PRAYER_LABELS[prayer]}
                  </button>
                ))}
              </div>
            </div>

            <div className="log-filter-section">
              <div className="log-filter-head">
                <span>Timing Status</span>
              </div>
              <div className="log-chip-wrap" role="group" aria-label="Filter by timing status">
                <button
                  type="button"
                  aria-pressed={statusFilter === null}
                  className={`log-fchip ${statusFilter === null ? 'active' : ''}`}
                  onClick={() => setStatusFilter(null)}
                >
                  All
                </button>
                <button
                  type="button"
                  aria-pressed={statusFilter === 'on_time'}
                  className={`log-fchip ${statusFilter === 'on_time' ? 'active' : ''}`}
                  onClick={() => setStatusFilter('on_time')}
                >
                  On Time
                </button>
                <button
                  type="button"
                  aria-pressed={statusFilter === 'late'}
                  className={`log-fchip ${statusFilter === 'late' ? 'active-amber' : ''}`}
                  onClick={() => setStatusFilter('late')}
                >
                  Late
                </button>
                <button
                  type="button"
                  aria-pressed={statusFilter === 'later_day'}
                  className={`log-fchip ${statusFilter === 'later_day' ? 'active-error' : ''}`}
                  onClick={() => setStatusFilter('later_day')}
                >
                  Later Day
                </button>
              </div>
            </div>

            <div className="log-filter-section">
              <div className="log-filter-head">
                <span>Sort Order</span>
              </div>
              <div className="log-sort-segmented">
                <SegmentedControl
                  options={SORT_OPTIONS}
                  value={sort}
                  onChange={setSort}
                  ariaLabel="Sort prayer logs"
                />
              </div>
            </div>
          </section>
        </aside>

        {/* Right / Main Timeline Feed Column */}
        <div className="lb-rankings-col">
          {/* Compact Horizontal Filter Strip (iPhone & iPad Portrait <1024px) */}
          <div className="log-mobile-filters">
            <div className="log-h-scroll" role="group" aria-label="Participant, sort and status filters">
              <button
                type="button"
                className={`log-fchip ${activeMemberObj ? 'active' : ''}`}
                onClick={() => setMemberPickerOpen(true)}
                aria-haspopup="dialog"
                aria-expanded={memberPickerOpen}
              >
                {activeMemberObj ? (
                  <UserAvatar
                    displayName={activeMemberObj.display_name}
                    avatarUrl={activeMemberObj.avatar_url}
                    size={18}
                    borderVariant="primary"
                  />
                ) : (
                  <Users size={14} aria-hidden="true" />
                )}
                <span>{activeMemberObj ? activeMemberObj.display_name : 'Member'}</span>
                <ChevronDown size={13} aria-hidden="true" />
              </button>

              <button
                type="button"
                className="log-fchip"
                onClick={toggleSort}
                title="Toggle sort order"
                aria-label={`Sort by ${sort === 'recent' ? 'Logged Recently' : 'Prayer Time'}, click to toggle`}
              >
                <ArrowUpDown size={13} aria-hidden="true" />
                <span>{sort === 'recent' ? 'Recent' : 'Prayer Time'}</span>
              </button>

              <span className="log-filter-sep" aria-hidden="true" />

              <button
                type="button"
                aria-pressed={statusFilter === 'on_time'}
                className={`log-fchip ${statusFilter === 'on_time' ? 'active' : ''}`}
                onClick={() => toggleStatusFilter('on_time')}
              >
                On Time
              </button>
              <button
                type="button"
                aria-pressed={statusFilter === 'late'}
                className={`log-fchip ${statusFilter === 'late' ? 'active-amber' : ''}`}
                onClick={() => toggleStatusFilter('late')}
              >
                Late
              </button>
              <button
                type="button"
                aria-pressed={statusFilter === 'later_day'}
                className={`log-fchip ${statusFilter === 'later_day' ? 'active-error' : ''}`}
                onClick={() => toggleStatusFilter('later_day')}
              >
                Later Day
              </button>
            </div>

            <div className="log-h-scroll" role="group" aria-label="Filter by prayer">
              <button
                type="button"
                aria-pressed={prayerFilter === null}
                className={`log-fchip ${prayerFilter === null ? 'active' : ''}`}
                onClick={() => setPrayerFilter(null)}
              >
                All
              </button>
              {PRAYER_NAMES.map((prayer) => (
                <button
                  key={prayer}
                  type="button"
                  aria-pressed={prayerFilter === prayer}
                  className={`log-fchip ${prayerFilter === prayer ? 'active' : ''}`}
                  onClick={() => setPrayerFilter(prayer)}
                >
                  {PRAYER_LABELS[prayer]}
                </button>
              ))}
            </div>
          </div>

          {/* Live Filtered Count Banner */}
          {!isInitialLoading && !errorMessage && summary && (summary.total_logs > 0 || hasActiveFilters) && (
            <div className="log-count-banner ss-tabular">
              <span className="log-count-text">
                {responseMeta?.has_more && items.length < summary.total_logs ? (
                  <>
                    Showing <strong>{items.length}</strong> of{' '}
                    <strong>{summary.total_logs.toLocaleString()}</strong> logs
                  </>
                ) : (
                  <>
                    Showing <strong>{summary.total_logs.toLocaleString()}</strong>{' '}
                    {summary.total_logs === 1 ? 'log' : 'logs'}
                  </>
                )}{' '}
                · <strong>{summary.on_time_count.toLocaleString()}</strong> on-time ·{' '}
                <strong>{summary.total_prayer_points.toLocaleString()}</strong> pts
              </span>
              {hasActiveFilters && (
                <button
                  type="button"
                  className="log-clear-btn"
                  onClick={clearFilters}
                >
                  Clear filters
                </button>
              )}
            </div>
          )}

          {/* Error Banner with Retry */}
          {errorMessage && (
            <div className="card log-error-card" role="alert">
              <div className="log-error-body">
                <AlertCircle size={20} className="text-error" aria-hidden="true" style={{ flexShrink: 0 }} />
                <div style={{ minWidth: 0, flex: 1 }}>
                  <div className="log-error-title">Couldn&apos;t load prayer log</div>
                  <div className="log-error-sub">{errorMessage}</div>
                </div>
              </div>
              <button
                type="button"
                className="btn btn-secondary btn-sm btn-pill"
                onClick={() => void fetchLogs({ mode: 'initial' })}
              >
                Retry
              </button>
            </div>
          )}

          {/* Initial Loading State */}
          {isInitialLoading && !errorMessage && (
            <div className="card log-loading-card">
              <span className="spinner spinner-sm" aria-hidden="true" />
              <span>Loading prayer log...</span>
            </div>
          )}

          {/* Empty States (Distinct: 0 logs in month vs 0 matching filters) */}
          {!isInitialLoading && !errorMessage && items.length === 0 && (
            <div className="card log-empty-card">
              <div className="log-empty-icon" aria-hidden="true">
                {hasActiveFilters ? <Filter size={22} /> : <ScrollText size={22} />}
              </div>
              {hasActiveFilters ? (
                <>
                  <h2 className="log-empty-title">No logs match these filters</h2>
                  <p className="log-empty-desc">
                    Try adjusting your participant, prayer, or timing status filters in {monthLabel}.
                  </p>
                  <button
                    type="button"
                    className="btn btn-tonal btn-pill"
                    onClick={clearFilters}
                  >
                    Clear filters
                  </button>
                </>
              ) : (
                <>
                  <h2 className="log-empty-title">No prayers logged yet</h2>
                  <p className="log-empty-desc">
                    No prayers logged in {monthLabel} yet.
                  </p>
                </>
              )}
            </div>
          )}

          {/* Day-Grouped Timeline Feed */}
          {!isInitialLoading && !errorMessage && dayGroups.length > 0 && (
            <div className="log-feed">
              {dayGroups.map((group) => {
                const dayHeading = formatLogDayHeading(
                  group.date,
                  viewerTimezone,
                  new Date(nowMs)
                );

                return (
                  <section
                    key={group.date}
                    className="log-day-group"
                    aria-label={dayHeading}
                  >
                    <div className="log-day-header">
                      <span className="log-day-title">{dayHeading}</span>
                      <span className="log-day-pill ss-tabular">
                        {sort === 'recent' ? (
                          <span>{group.items.length} logged</span>
                        ) : (
                          <>
                            <span>
                              {group.items.length}{' '}
                              {group.items.length === 1 ? 'prayer' : 'prayers'}
                            </span>
                            {group.perfectMemberCount > 0 && (
                              <span className="log-day-perfect">
                                · ★ {group.perfectMemberCount} perfect{' '}
                                {group.perfectMemberCount === 1 ? 'day' : 'days'}
                              </span>
                            )}
                          </>
                        )}
                      </span>
                    </div>

                    <div className="log-list">
                      {group.items.map((item) => {
                        const isMe = item.user_id === currentUser?.id;
                        const statusMeta = getTimingStatusMeta(item.timing_status);
                        const isRemoteTz = isDifferentTimezone(
                          item.member_timezone,
                          viewerTimezone
                        );
                        const showCrossDateTag = sort === 'recent' && item.prayer_date !== group.date;
                        const timingLine = formatPrayedTimingLine(
                          item,
                          effectiveGroupTimezone,
                          use24Hour
                        );
                        const relativeLogged = formatRelativeLoggedAt(
                          item.logged_at,
                          nowMs,
                          viewerTimezone
                        );
                        const showPerfectPill = group.perfectBadgeItemIds.has(item.id);
                        const rule = normalizedScoring
                          ? getRuleForPrayer(normalizedScoring, item.prayer)
                          : null;
                        const graceMinutes =
                          item.in_grace_period &&
                          rule &&
                          (rule.curve.type === 'linear' || rule.curve.type === 'power') &&
                          rule.grace_minutes > 0
                            ? rule.grace_minutes
                            : null;

                        return (
                          <button
                            key={item.id}
                            type="button"
                            className={`log-card ${isMe ? 'lb-entry-me' : ''}`}
                            onClick={() => setSelectedLog(item)}
                          >
                            <UserAvatar
                              displayName={item.display_name}
                              avatarUrl={item.avatar_url}
                              size={34}
                              borderVariant={isMe ? 'primary' : 'default'}
                            />

                            <div className="log-card-body">
                              <div className="log-card-row1">
                                <div className="log-who-what">
                                  <span className="log-member-name">{item.display_name}</span>
                                  {isMe && <span className="log-you-tag">You</span>}
                                  <span className="log-prayer-dot" aria-hidden="true">
                                    ·
                                  </span>
                                  <span className="log-prayer-name">
                                    {PRAYER_LABELS[item.prayer]}
                                  </span>
                                  {showCrossDateTag && (
                                    <span
                                      className="log-prayer-date-tag ss-tabular"
                                      title={`Prayer date: ${item.prayer_date}`}
                                    >
                                      {formatShortCalendarDate(item.prayer_date)}
                                    </span>
                                  )}
                                </div>

                                <div className="log-points-wrap ss-tabular">
                                  {item.multiplier_pct > 100 && (
                                    <span className="log-mult-chip">
                                      <Zap size={10} aria-hidden="true" />
                                      {formatMultiplierPct(item.multiplier_pct)}
                                    </span>
                                  )}
                                  <span
                                    className={`log-pts ${item.points === 0 ? 'zero' : ''}`}
                                  >
                                    {item.points > 0
                                      ? `+${item.points.toLocaleString()}`
                                      : '0'}{' '}
                                    pts
                                  </span>
                                </div>
                              </div>

                              <div className="log-card-row2">
                                <div className="log-time-line ss-tabular">
                                  <span className={`log-prayed-time ${statusMeta.timeClass}`}>
                                    {timingLine}
                                  </span>
                                  {isRemoteTz && item.member_timezone && (
                                    <span
                                      className="log-tz-pill font-mono"
                                      title={item.member_timezone}
                                    >
                                      <Globe size={10} aria-hidden="true" />
                                      {formatShortTimezoneLabel(item.member_timezone)}
                                    </span>
                                  )}
                                </div>

                                <span className={`badge log-status-badge ${statusMeta.badgeClass}`}>
                                  {statusMeta.label}
                                </span>
                              </div>

                              <div className="log-card-row3">
                                <div className="log-meta-left">
                                  <span>Logged {relativeLogged}</span>
                                  {item.in_grace_period && (
                                    <span className="log-grace-pill">
                                      · {graceMinutes ? `${graceMinutes}m grace` : 'In grace'}
                                    </span>
                                  )}
                                </div>

                                {showPerfectPill && (
                                  <span className="log-perfect-pill ss-tabular">
                                    <Sparkles size={10} aria-hidden="true" />
                                    5/5 day
                                    {item.day_completion_bonus > 0
                                      ? ` +${item.day_completion_bonus}`
                                      : ''}
                                  </span>
                                )}
                              </div>
                            </div>
                          </button>
                        );
                      })}
                    </div>
                  </section>
                );
              })}

              {/* Load More Error Banner */}
              {loadMoreError && (
                <div className="card log-error-card" role="alert">
                  <div className="log-error-body">
                    <AlertCircle size={18} className="text-error" aria-hidden="true" style={{ flexShrink: 0 }} />
                    <span className="log-error-sub">{loadMoreError}</span>
                  </div>
                  <button
                    type="button"
                    className="btn btn-secondary btn-sm btn-pill"
                    onClick={handleLoadMore}
                    disabled={isLoadingMore}
                  >
                    Retry
                  </button>
                </div>
              )}

              {/* Cursor Pagination Button */}
              {isMetaCurrent && responseMeta?.has_more && responseMeta.next_cursor && (
                <div className="log-load-more-wrap">
                  <button
                    type="button"
                    className="btn btn-secondary btn-pill"
                    onClick={handleLoadMore}
                    disabled={isLoadingMore || isRefreshing || isInitialLoading}
                  >
                    {isLoadingMore ? (
                      <>
                        <span className="spinner spinner-sm" aria-hidden="true" />
                        Loading earlier logs...
                      </>
                    ) : (
                      'Load earlier logs'
                    )}
                  </button>
                </div>
              )}
            </div>
          )}
        </div>
      </div>

      {/* Shared Floating Bottom Month Selector */}
      <LeaderboardMonthDock
        selectedMonth={selectedMonth}
        groupTimezone={effectiveGroupTimezone}
        isMonthComplete={isMonthComplete}
        onChangeMonth={changeMonth}
      />

      {/* Mobile Member Filter Picker SheetModal */}
      <SheetModal
        open={memberPickerOpen}
        onClose={() => setMemberPickerOpen(false)}
        title="Filter by Member"
        subtitle={activeGroup.name}
      >
        <div className="log-picker-list" role="radiogroup" aria-label="Choose a group member">
          <button
            type="button"
            role="radio"
            aria-checked={memberFilter === null}
            className={`log-picker-item ${memberFilter === null ? 'selected' : ''}`}
            onClick={() => {
              setMemberFilter(null);
              setMemberPickerOpen(false);
            }}
          >
            <span className="log-member-left">
              <span className="log-all-members-icon log-all-members-icon-lg" aria-hidden="true">
                <Users size={17} />
              </span>
              <span className="log-picker-text">
                <span className="log-picker-name">All Members</span>
                <span className="log-picker-sub">Show prayers from everyone</span>
              </span>
            </span>
            <span className="log-picker-right ss-tabular">
              {memberMonthlyCounts && <span>{memberMonthlyCounts.total}</span>}
              {memberFilter === null && <Check size={16} aria-hidden="true" />}
            </span>
          </button>

          {orderedMembers.map((member) => {
            const isMe = member.user_id === currentUser?.id;
            const isSelected = memberFilter === member.user_id;
            const count = memberMonthlyCounts?.byUser.get(member.user_id);

            return (
              <button
                key={member.user_id}
                type="button"
                role="radio"
                aria-checked={isSelected}
                className={`log-picker-item ${isSelected ? 'selected' : ''}`}
                onClick={() => {
                  setMemberFilter(member.user_id);
                  setMemberPickerOpen(false);
                }}
              >
                <span className="log-member-left">
                  <UserAvatar
                    displayName={member.display_name}
                    avatarUrl={member.avatar_url}
                    size={34}
                    borderVariant={isMe ? 'primary' : 'default'}
                  />
                  <span className="log-picker-text">
                    <span className="log-picker-name">
                      {member.display_name}
                      {isMe ? ' (You)' : ''}
                    </span>
                    <span className="log-picker-sub font-mono">
                      {member.timezone || effectiveGroupTimezone}
                    </span>
                  </span>
                </span>
                <span className="log-picker-right ss-tabular">
                  {count !== undefined && <span>{count}</span>}
                  {isSelected && <Check size={16} aria-hidden="true" />}
                </span>
              </button>
            );
          })}
        </div>
      </SheetModal>

      {/* Log Detail SheetModal */}
      <LogDetailSheetModal
        item={selectedLog}
        groupName={activeGroup.name}
        groupTimezone={effectiveGroupTimezone}
        viewerTimezone={viewerTimezone}
        currentUserId={currentUser?.id ?? null}
        use24Hour={use24Hour}
        nowMs={nowMs}
        scoringRule={
          selectedLog && normalizedScoring
            ? getRuleForPrayer(normalizedScoring, selectedLog.prayer)
            : null
        }
        onClose={() => setSelectedLog(null)}
      />
    </div>
  );
};

interface LogDetailSheetModalProps {
  item: GroupPrayerLogItem | null;
  groupName: string;
  groupTimezone: string;
  viewerTimezone: string;
  currentUserId: string | null;
  use24Hour: boolean;
  nowMs: number;
  scoringRule: ReturnType<typeof getRuleForPrayer> | null;
  onClose: () => void;
}

const LogDetailSheetModal: React.FC<LogDetailSheetModalProps> = ({
  item,
  groupName,
  groupTimezone,
  viewerTimezone,
  currentUserId,
  use24Hour,
  nowMs,
  scoringRule,
  onClose,
}) => {
  if (!item) {
    return (
      <SheetModal open={false} onClose={onClose} title="Prayer Log">
        {null}
      </SheetModal>
    );
  }

  const isMe = item.user_id === currentUserId;
  const effectiveMemberTz = resolveValidTimezone(item.member_timezone, groupTimezone);
  const shortMemberTz = formatShortTimezoneLabel(effectiveMemberTz) || effectiveMemberTz;
  const isRemoteTz = isDifferentTimezone(effectiveMemberTz, viewerTimezone);
  const statusMeta = getTimingStatusMeta(item.timing_status);

  const windowStartFormatted = formatTimeInTimezone(
    item.window_start,
    effectiveMemberTz,
    use24Hour
  );
  const windowEndFormatted = formatTimeInTimezone(
    item.window_end,
    effectiveMemberTz,
    use24Hour
  );

  const prayedInMemberTz = formatTimestampWithOptionalDate(
    item.prayed_at,
    effectiveMemberTz,
    item.prayer_date,
    use24Hour
  );
  const prayedInViewerTz = formatTimestampWithOptionalDate(
    item.prayed_at,
    viewerTimezone,
    item.prayer_date,
    use24Hour
  );
  const loggedInViewerTz = formatTimestampWithOptionalDate(
    item.logged_at,
    viewerTimezone,
    item.prayer_date,
    use24Hour
  );
  const relativeLogged = formatRelativeLoggedAt(item.logged_at, nowMs, viewerTimezone);

  const bar = computeWindowBarMetrics(item, scoringRule);
  const onTimeCount = Math.max(0, Math.min(5, item.day_on_time_count));
  const loggedCount = Math.max(onTimeCount, Math.min(5, item.day_logged_count));

  let basePointsNote: string;
  if (item.timing_status === 'later_day') {
    basePointsNote = 'Made up after prayer day ended';
  } else if (item.timing_status === 'late') {
    basePointsNote = 'Prayed after window closed';
  } else if (item.in_grace_period) {
    basePointsNote = bar.graceMinutes
      ? `Within ${bar.graceMinutes}m grace period`
      : 'Within grace period';
  } else {
    basePointsNote = `${formatElapsedMinutes(item.elapsed_minutes)} into window`;
  }

  return (
    <SheetModal
      open={true}
      onClose={onClose}
      title={`${PRAYER_LABELS[item.prayer]} Prayer Log`}
      subtitle={formatLogDayHeading(item.prayer_date, viewerTimezone, new Date(nowMs))}
    >
      <div className="log-detail-stack">
        {/* Participant Hero */}
        <div className="log-detail-hero">
          <div className="log-detail-who">
            <UserAvatar
              displayName={item.display_name}
              avatarUrl={item.avatar_url}
              size={44}
              borderVariant={isMe ? 'primary' : 'default'}
            />
            <div style={{ minWidth: 0 }}>
              <div className="log-detail-name-row">
                <span className="log-detail-name">{item.display_name}</span>
                {isMe && <span className="log-you-tag">You</span>}
              </div>
              <div className="log-detail-tz">
                <Globe size={12} aria-hidden="true" />
                <span className="font-mono">{effectiveMemberTz}</span>
              </div>
            </div>
          </div>
          <span className={`badge ${statusMeta.badgeClass}`}>{statusMeta.label}</span>
        </div>

        {/* Visual Prayer Window Progress Bar */}
        <div className="log-detail-window-card">
          <div className="log-detail-window-head">
            <span style={{ fontWeight: 700 }}>Prayer Window</span>
            <span className="font-mono ss-tabular" style={{ color: 'var(--color-on-surface-variant)' }}>
              {windowStartFormatted} – {windowEndFormatted}
            </span>
          </div>

          <div
            className="log-window-track"
            role="img"
            aria-label={`Prayer window from ${windowStartFormatted} to ${windowEndFormatted}, prayed ${statusMeta.label.toLowerCase()}`}
          >
            {bar.gracePercent > 0 && (
              <div
                className="log-window-grace"
                style={{ width: `${bar.gracePercent}%` }}
              />
            )}
            <div
              className={`log-window-pin ${statusMeta.pinClass}`}
              style={{ left: `${bar.pinPercent}%` }}
            />
          </div>

          <div className="log-window-labels ss-tabular">
            <span>Start {windowStartFormatted}</span>
            {bar.graceMinutes !== null && (
              <span
                style={{
                  color: item.in_grace_period
                    ? 'var(--color-primary)'
                    : 'var(--color-on-surface-variant)',
                  fontWeight: item.in_grace_period ? 700 : 500,
                }}
              >
                {bar.graceMinutes}m grace
              </span>
            )}
            <span>End {windowEndFormatted}</span>
          </div>
        </div>

        {/* Exact Timestamps Grid */}
        <div className="log-detail-grid">
          <div className="log-detail-kv">
            <span className="log-detail-k">Prayed At ({shortMemberTz})</span>
            <span className="log-detail-v ss-tabular">{prayedInMemberTz}</span>
            <span className="log-detail-v-sub ss-tabular">
              {item.timing_status === 'on_time'
                ? `${formatElapsedMinutes(item.elapsed_minutes)} · ${item.in_grace_period ? 'In grace' : 'On time'}`
                : item.timing_status === 'late'
                  ? item.minutes_late != null && item.minutes_late > 0
                    ? `+${formatMinutesDuration(item.minutes_late)} after window`
                    : 'After window closed'
                  : 'After prayer day ended'}
            </span>
          </div>

          <div className="log-detail-kv">
            <span className="log-detail-k">Logged At</span>
            <span className="log-detail-v ss-tabular">{loggedInViewerTz}</span>
            <span className="log-detail-v-sub ss-tabular">
              {item.is_backdated
                ? `Logged ${formatMinutesDuration(item.logged_delay_minutes)} later`
                : `${relativeLogged} · Live`}
            </span>
          </div>
        </div>

        {/* Viewer Timezone Equivalent Notice (only when member timezone differs) */}
        {isRemoteTz && (
          <div className="log-detail-tz-note">
            <Globe size={14} aria-hidden="true" style={{ flexShrink: 0 }} />
            <span>
              Shown in <strong>{item.display_name}&apos;s local timezone ({effectiveMemberTz})</strong>.
              Equivalent in your timezone ({viewerTimezone}):{' '}
              <strong className="ss-tabular">{prayedInViewerTz}</strong>.
            </span>
          </div>
        )}

        {/* Scoring Breakdown */}
        <div className="log-score-breakdown ss-tabular">
          <div className="log-score-breakdown-title">Scoring Breakdown ({groupName})</div>
          <div className="log-score-line">
            <span className="text-muted">Base points ({basePointsNote})</span>
            <span style={{ fontWeight: 700 }}>{item.base_points.toLocaleString()} pts</span>
          </div>
          <div className="log-score-line">
            <span className="text-muted">Weekly streak multiplier</span>
            <span
              style={{
                fontWeight: 700,
                color:
                  !item.is_late && item.multiplier_pct > 100
                    ? 'var(--color-secondary)'
                    : 'inherit',
              }}
            >
              {!item.is_late ? formatMultiplierPct(item.multiplier_pct) : 'Not applied (late)'}
            </span>
          </div>
          <div className="log-score-line total">
            <span>Points Earned</span>
            <span>{item.points > 0 ? `+${item.points.toLocaleString()}` : '0'} pts</span>
          </div>
        </div>

        {/* Day Progress */}
        <div className="log-day-progress-card">
          <div className="log-day-progress-head">
            <span style={{ fontWeight: 700, fontSize: 13 }}>
              {item.display_name}&apos;s Day Progress ({loggedCount}/5 prayers logged)
            </span>
            {item.day_is_completed ? (
              <span className="log-perfect-pill ss-tabular">
                <Sparkles size={10} aria-hidden="true" />
                Perfect Day
                {item.day_completion_bonus > 0 ? ` +${item.day_completion_bonus}` : ''}
              </span>
            ) : item.day_is_preserved ? (
              <span className="badge badge-secondary" style={{ fontSize: 11, padding: '2px 8px' }}>
                Streak Preserved
              </span>
            ) : null}
          </div>

          <div
            className="log-day-segments"
            role="img"
            aria-label={`${onTimeCount} on-time and ${loggedCount} of 5 prayers logged`}
          >
            {[0, 1, 2, 3, 4].map((idx) => {
              let segClass = 'empty';
              if (idx < onTimeCount) segClass = 'ontime';
              else if (idx < loggedCount) segClass = 'late';
              return <span key={idx} className={`log-day-segment ${segClass}`} />;
            })}
          </div>

          <div className="log-detail-v-sub ss-tabular">
            {onTimeCount} on-time · {loggedCount}/5 logged
            {item.day_is_completed && item.day_completion_bonus > 0
              ? ` · +${item.day_completion_bonus} day bonus earned`
              : ''}
          </div>
        </div>
      </div>
    </SheetModal>
  );
};
