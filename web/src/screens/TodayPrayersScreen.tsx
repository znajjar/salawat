import React, { useEffect, useMemo, useState } from 'react';
import {
  ArrowLeftRight,
  Calendar,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  Clock,
  MapPin,
  RefreshCw,
  Trash2,
  Trophy,
} from 'lucide-react';
import { SheetModal, UserAvatar } from '../components/ui';
import {
  buildPrayedAtIso,
  formatDateHeading,
  formatTimeInTimezone,
  getActivePrayerWindow,
  getTimePartsInTimezone,
  getTodayInTimezone,
} from '../lib/prayerTime';
import { formatCurveLabel, previewPoints } from '../lib/scoring';
import { getCalculationMethodMeta, getMadhabMeta } from '../lib/worldCities';
import { useApp } from '../state/AppContext';
import { PRAYER_LABELS, type PrayerScheduleItemDto } from '../types/api';
import './TodayPrayersScreen.css';

const HOURS = Array.from({ length: 24 }, (_, i) => i);
const MINUTES = Array.from({ length: 60 }, (_, i) => i);

function pad2(n: number): string {
  return String(n).padStart(2, '0');
}

export const TodayPrayersScreen: React.FC = () => {
  const {
    activeGroup,
    currentUser,
    selectedDate,
    schedule,
    leaderboard,
    isLoading,
    changeDate,
    setDate,
    refreshSchedule,
    logPrayerNow,
    logPrayerAtLocalTime,
    deletePrayerLog,
    leaveActiveGroupView,
    openAvatarStudio,
    selectTab,
  } = useApp();

  const [pickerTarget, setPickerTarget] = useState<PrayerScheduleItemDto | null>(null);
  const [nowMs, setNowMs] = useState<number>(() => Date.now());

  // Live 30s ticker for active prayer window & countdown
  useEffect(() => {
    const tick = () => setNowMs(Date.now());
    const id = window.setInterval(tick, 30_000);
    const onVis = () => {
      if (!document.hidden) tick();
    };
    document.addEventListener('visibilitychange', onVis);
    return () => {
      window.clearInterval(id);
      document.removeEventListener('visibilitychange', onVis);
    };
  }, []);

  // Keyboard shortcuts [ / ] for previous / next day
  useEffect(() => {
    if (pickerTarget) return;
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
      if (e.key === '[') changeDate(-1);
      else if (e.key === ']') changeDate(1);
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [changeDate, pickerTarget]);

  const effectiveTz = schedule?.timezone || activeGroup?.my_location.timezone || 'UTC';
  const todayInTz = useMemo(() => getTodayInTimezone(effectiveTz, new Date(nowMs)), [effectiveTz, nowMs]);
  const isToday = selectedDate === todayInTz;

  const totalPointsToday = useMemo(
    () => schedule?.prayers.reduce((acc, p) => acc + (p.log?.points ?? 0), 0) ?? 0,
    [schedule]
  );
  const maxDailyPoints = useMemo(
    () => schedule?.prayers.reduce((acc, p) => acc + p.rule.max_points, 0) ?? 0,
    [schedule]
  );
  const completedCount = useMemo(
    () => schedule?.prayers.filter((p) => p.log !== null).length ?? 0,
    [schedule]
  );

  const activeWindow = useMemo(() => {
    if (!schedule || !isToday) {
      return {
        active: null,
        next: null,
        remainingMs: null,
        elapsedProgress: null,
        remainingLabel: null,
      };
    }
    return getActivePrayerWindow(schedule.prayers, nowMs);
  }, [isToday, nowMs, schedule]);

  if (!activeGroup) return null;

  const methodMeta = getCalculationMethodMeta(activeGroup.my_location.calculation_method);
  const madhabMeta = getMadhabMeta(activeGroup.my_location.madhab);
  const topThree = leaderboard?.entries.slice(0, 3) ?? [];

  // Score ring geometry
  const ringRadius = 34;
  const ringCircumference = 2 * Math.PI * ringRadius;
  const ringOffset = ringCircumference * (1 - completedCount / 5);

  return (
    <div className="today-root">
      {/* Screen Header */}
      <header className="today-header">
        <div style={{ minWidth: 0, flex: 1 }}>
          <h1 className="today-header-title truncate">{activeGroup.name}</h1>
          <button
            type="button"
            className="btn btn-ghost today-switch-group-btn"
            onClick={leaveActiveGroupView}
          >
            <ArrowLeftRight size={14} />
            Switch Group
          </button>
        </div>

        <div style={{ display: 'flex', alignItems: 'center', gap: 6, flexShrink: 0 }}>
          <button
            type="button"
            className="icon-btn"
            onClick={() => void refreshSchedule()}
            disabled={isLoading}
            aria-label="Refresh schedule"
            title="Refresh schedule"
          >
            <RefreshCw size={20} className={isLoading ? 'icon-spinning' : ''} />
          </button>
          {currentUser && (
            <UserAvatar
              displayName={currentUser.display_name}
              avatarUrl={currentUser.avatar_url}
              size={42}
              showEditBadge
              borderVariant="primary"
              onClick={openAvatarStudio}
            />
          )}
        </div>
      </header>

      <div className="today-layout">
        {/* Primary Column */}
        <div className="today-primary">
          {/* Date Switcher Card */}
          <div className="card date-switcher">
            <button
              type="button"
              className="btn btn-ghost btn-sm"
              onClick={() => changeDate(-1)}
              aria-label="Previous day"
            >
              <ChevronLeft size={18} />
              Prev
            </button>

            <div className="date-switcher-center">
              <div style={{ fontWeight: 700, fontSize: 16 }}>
                {formatDateHeading(selectedDate)}
              </div>
              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'center',
                  flexWrap: 'wrap',
                  gap: 6,
                }}
              >
                <span
                  className={isToday ? 'text-primary' : 'text-muted'}
                  style={{ fontSize: 12.5, fontWeight: isToday ? 600 : 400 }}
                >
                  {isToday ? `Today (${effectiveTz})` : effectiveTz}
                </span>
                {!isToday && (
                  <button
                    type="button"
                    className="btn btn-tonal btn-pill"
                    onClick={() => setDate(todayInTz)}
                    style={{ minHeight: 26, padding: '0 10px', fontSize: 12 }}
                  >
                    Jump to Today
                  </button>
                )}
              </div>
            </div>

            <button
              type="button"
              className="btn btn-ghost btn-sm"
              onClick={() => changeDate(1)}
              aria-label="Next day"
            >
              Next
              <ChevronRight size={18} />
            </button>
          </div>

          {/* Compact Daily Summary Banner (<1024px) */}
          <section className="card-primary today-compact-summary" aria-label="Daily score summary">
            <div
              style={{
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                gap: 12,
              }}
            >
              <div>
                <div style={{ fontSize: 13, fontWeight: 600, opacity: 0.85 }}>Daily Score</div>
                <div
                  style={{
                    fontSize: 28,
                    fontWeight: 800,
                    lineHeight: 1.15,
                    letterSpacing: '-0.02em',
                  }}
                >
                  {totalPointsToday} pts
                </div>
              </div>
              <div style={{ textAlign: 'right' }}>
                <div style={{ fontSize: 17, fontWeight: 700 }}>{completedCount} / 5 logged</div>
                {isToday && activeWindow.active && activeWindow.remainingLabel && (
                  <div style={{ fontSize: 12.5, fontWeight: 600, opacity: 0.9, marginTop: 2 }}>
                    {PRAYER_LABELS[activeWindow.active.prayer]} • {activeWindow.remainingLabel} left
                  </div>
                )}
                {isToday && !activeWindow.active && activeWindow.next && activeWindow.remainingLabel && (
                  <div style={{ fontSize: 12.5, fontWeight: 600, opacity: 0.9, marginTop: 2 }}>
                    Next: {PRAYER_LABELS[activeWindow.next.prayer]} in {activeWindow.remainingLabel}
                  </div>
                )}
              </div>
            </div>

            <div className="today-progress-segments" aria-hidden="true">
              {Array.from({ length: 5 }, (_, idx) => (
                <div
                  key={idx}
                  className={`today-progress-seg ${idx < completedCount ? 'filled' : ''}`}
                />
              ))}
            </div>
          </section>

          {/* Prayer Schedule List */}
          {!schedule ? (
            <div
              className="card"
              style={{
                display: 'flex',
                alignItems: 'center',
                gap: 12,
                padding: 20,
              }}
            >
              <span className="spinner spinner-sm" aria-hidden="true" />
              <span className="text-muted">Loading prayer schedule…</span>
            </div>
          ) : (
            <div className="prayer-list">
              {schedule.prayers.map((item) => {
                const isActive = isToday && activeWindow.active?.prayer === item.prayer;
                return (
                  <PrayerCard
                    key={item.prayer}
                    item={item}
                    timezone={effectiveTz}
                    isToday={isToday}
                    isActive={isActive}
                    remainingLabel={isActive ? activeWindow.remainingLabel : null}
                    elapsedProgress={isActive ? activeWindow.elapsedProgress : null}
                    isLoading={isLoading}
                    onPrayedNow={() => void logPrayerNow(item.prayer)}
                    onPickTime={() => setPickerTarget(item)}
                    onDeleteLog={(logId) => void deletePrayerLog(logId)}
                  />
                );
              })}
            </div>
          )}
        </div>

        {/* Sticky Companion Rail (iPad Landscape & Desktop >= 1024px) */}
        <aside className="today-rail" aria-label="Today overview">
          {/* Score Ring Card */}
          <div className="card score-ring-card">
            <svg width={84} height={84} viewBox="0 0 84 84" aria-hidden="true" style={{ flexShrink: 0 }}>
              <circle
                cx={42}
                cy={42}
                r={ringRadius}
                fill="none"
                stroke="var(--color-surface-variant)"
                strokeWidth={7}
              />
              <circle
                cx={42}
                cy={42}
                r={ringRadius}
                fill="none"
                stroke="var(--color-primary)"
                strokeWidth={7}
                strokeLinecap="round"
                strokeDasharray={ringCircumference}
                strokeDashoffset={ringOffset}
                transform="rotate(-90 42 42)"
                style={{ transition: 'stroke-dashoffset 0.35s var(--ease-ios)' }}
              />
              <text
                x="42"
                y="46"
                textAnchor="middle"
                fill="var(--color-on-surface)"
                fontSize="16"
                fontWeight="800"
              >
                {completedCount}/5
              </text>
            </svg>

            <div style={{ minWidth: 0 }}>
              <div className="field-label">Daily Score</div>
              <div
                style={{
                  fontSize: 28,
                  fontWeight: 800,
                  color: 'var(--color-primary)',
                  lineHeight: 1.15,
                }}
              >
                {totalPointsToday} pts
              </div>
              {maxDailyPoints > 0 && (
                <div className="field-hint">Up to {maxDailyPoints} pts today</div>
              )}
            </div>
          </div>

          {/* Current / Next Prayer Spotlight Card */}
          <div className="card" style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
            <div style={{ display: 'flex', alignItems: 'center', gap: 7, fontWeight: 700, fontSize: 14 }}>
              <Clock size={16} className="text-primary" />
              <span>
                {!isToday
                  ? 'Selected Date'
                  : activeWindow.active
                    ? 'Active Prayer Window'
                    : activeWindow.next
                      ? 'Next Prayer'
                      : 'All Windows Passed'}
              </span>
            </div>

            {!isToday ? (
              <>
                <div style={{ fontSize: 14, color: 'var(--color-on-surface-variant)' }}>
                  Viewing {formatDateHeading(selectedDate)}.
                </div>
                <button
                  type="button"
                  className="btn btn-tonal btn-sm btn-pill btn-full"
                  onClick={() => setDate(todayInTz)}
                >
                  <Calendar size={15} />
                  Jump to Today
                </button>
              </>
            ) : activeWindow.active ? (
              <>
                <div
                  style={{
                    display: 'flex',
                    alignItems: 'baseline',
                    justifyContent: 'space-between',
                    gap: 8,
                  }}
                >
                  <span style={{ fontSize: 21, fontWeight: 800 }}>
                    {PRAYER_LABELS[activeWindow.active.prayer]}
                  </span>
                  {activeWindow.remainingLabel && (
                    <span className="badge badge-primary">
                      {activeWindow.remainingLabel} left
                    </span>
                  )}
                </div>

                <div className="font-mono field-hint">
                  {formatTimeInTimezone(activeWindow.active.window_start, effectiveTz)} –{' '}
                  {formatTimeInTimezone(activeWindow.active.window_end, effectiveTz)}
                </div>

                {activeWindow.elapsedProgress !== null && (
                  <div className="prayer-window-bar">
                    <div
                      className="prayer-window-bar-fill"
                      style={{ width: `${Math.round(activeWindow.elapsedProgress * 100)}%` }}
                    />
                  </div>
                )}

                {activeWindow.active.log ? (
                  <div
                    style={{
                      display: 'flex',
                      alignItems: 'center',
                      gap: 6,
                      fontSize: 13.5,
                      fontWeight: 600,
                      color: 'var(--color-primary)',
                    }}
                  >
                    <CheckCircle2 size={16} />
                    Logged (+{activeWindow.active.log.points} pts)
                  </div>
                ) : (
                  <button
                    type="button"
                    className="btn btn-primary btn-sm btn-pill btn-full"
                    disabled={isLoading}
                    onClick={() => void logPrayerNow(activeWindow.active!.prayer)}
                  >
                    Prayed {PRAYER_LABELS[activeWindow.active.prayer]} Now
                  </button>
                )}
              </>
            ) : activeWindow.next ? (
              <>
                <div
                  style={{
                    display: 'flex',
                    alignItems: 'baseline',
                    justifyContent: 'space-between',
                    gap: 8,
                  }}
                >
                  <span style={{ fontSize: 20, fontWeight: 800 }}>
                    {PRAYER_LABELS[activeWindow.next.prayer]}
                  </span>
                  {activeWindow.remainingLabel && (
                    <span className="badge badge-secondary">
                      in {activeWindow.remainingLabel}
                    </span>
                  )}
                </div>
                <div className="font-mono field-hint">
                  Starts at {formatTimeInTimezone(activeWindow.next.window_start, effectiveTz)}
                </div>
              </>
            ) : (
              <p className="field-hint" style={{ margin: 0 }}>
                All prayer windows for this day have elapsed. You can still log any missed prayer
                times.
              </p>
            )}
          </div>

          {/* Month Top 3 Mini-Leaderboard */}
          {topThree.length > 0 && (
            <div className="card" style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
              <div style={{ display: 'flex', alignItems: 'center', gap: 7, fontWeight: 700, fontSize: 14 }}>
                <Trophy size={16} style={{ color: 'var(--color-secondary)' }} />
                <span>Month Top 3</span>
              </div>

              <div style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
                {topThree.map((entry) => (
                  <div key={entry.user_id} className="mini-lb-row">
                    <span
                      className={`badge ${entry.rank === 1 ? 'badge-secondary' : 'badge-primary'}`}
                      style={{ minWidth: 32, justifyContent: 'center', fontSize: 12 }}
                    >
                      #{entry.rank}
                    </span>
                    <UserAvatar
                      displayName={entry.display_name}
                      avatarUrl={entry.avatar_url}
                      size={32}
                      borderVariant={entry.user_id === currentUser?.id ? 'primary' : 'default'}
                    />
                    <span className="truncate" style={{ flex: 1, fontSize: 13.5, fontWeight: 600 }}>
                      {entry.display_name}
                    </span>
                    <span
                      style={{
                        fontSize: 13.5,
                        fontWeight: 700,
                        color: 'var(--color-primary)',
                        flexShrink: 0,
                      }}
                    >
                      {entry.total_points}
                    </span>
                  </div>
                ))}
              </div>

              <button
                type="button"
                className="btn btn-ghost btn-sm btn-full"
                onClick={() => selectTab('leaderboard')}
              >
                View Full Leaderboard
              </button>
            </div>
          )}

          {/* My Prayer Schedule Meta Card */}
          <div className="card" style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
            <div
              style={{
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                gap: 8,
              }}
            >
              <div style={{ display: 'flex', alignItems: 'center', gap: 7, fontWeight: 700, fontSize: 14 }}>
                <MapPin size={16} className="text-primary" />
                <span>My Prayer Times</span>
              </div>
              <span className="badge badge-primary" style={{ fontSize: 11.5 }}>
                {activeGroup.my_location.uses_group_default ? 'Group Default' : 'Personal'}
              </span>
            </div>

            <div className="font-mono" style={{ fontSize: 13, fontWeight: 600 }}>
              {effectiveTz}
            </div>
            <div className="field-hint">
              {methodMeta.label} · {madhabMeta.label}
            </div>

            <button
              type="button"
              className="btn btn-secondary btn-sm btn-pill btn-full"
              onClick={() => selectTab('settings')}
            >
              Change Location
            </button>
          </div>
        </aside>
      </div>

      {/* Honor-system Earlier / Edit Time Picker Sheet */}
      {pickerTarget && (
        <PrayerTimePickerSheet
          item={pickerTarget}
          prayerDate={selectedDate}
          timezone={effectiveTz}
          latePoints={schedule?.late_points ?? activeGroup.scoring_config.late_points}
          isToday={isToday}
          isLoading={isLoading}
          onClose={() => setPickerTarget(null)}
          onConfirm={async (hour, minute) => {
            const ok = await logPrayerAtLocalTime(pickerTarget.prayer, hour, minute);
            if (ok) setPickerTarget(null);
          }}
        />
      )}
    </div>
  );
};

interface PrayerCardProps {
  item: PrayerScheduleItemDto;
  timezone: string;
  isToday: boolean;
  isActive: boolean;
  remainingLabel: string | null;
  elapsedProgress: number | null;
  isLoading: boolean;
  onPrayedNow: () => void;
  onPickTime: () => void;
  onDeleteLog: (logId: string) => void;
}

const PrayerCard: React.FC<PrayerCardProps> = ({
  item,
  timezone,
  isToday,
  isActive,
  remainingLabel,
  elapsedProgress,
  isLoading,
  onPrayedNow,
  onPickTime,
  onDeleteLog,
}) => {
  const startLocal = formatTimeInTimezone(item.window_start, timezone);
  const endLocal = formatTimeInTimezone(item.window_end, timezone);
  const log = item.log;
  const label = PRAYER_LABELS[item.prayer];

  const classes = [
    'prayer-card',
    log ? 'prayer-card-logged' : '',
    isActive ? 'prayer-card-active' : '',
  ]
    .filter(Boolean)
    .join(' ');

  return (
    <article className={classes}>
      <div className="prayer-card-top">
        <div style={{ minWidth: 0, flex: 1 }}>
          <div className="prayer-name-row">
            <h2 className="prayer-name">{label}</h2>
            {isActive && remainingLabel && (
              <span className="prayer-active-pill">
                <span className="prayer-active-dot" aria-hidden="true" />
                Active now • {remainingLabel} left
              </span>
            )}
          </div>

          <div
            style={{
              fontSize: 14.5,
              color: 'var(--color-on-surface-variant)',
              marginTop: 4,
            }}
          >
            Window:{' '}
            <span className="font-mono" style={{ fontWeight: 600 }}>
              {startLocal} – {endLocal}
            </span>
          </div>

          <div className="field-hint" style={{ marginTop: 2 }}>
            {item.rule.max_points}→{item.rule.min_points} pts • {item.rule.grace_minutes}m grace •{' '}
            {formatCurveLabel(item.rule.curve)}
          </div>
        </div>

        {log && (
          <span className={`badge ${log.is_late ? 'badge-secondary' : 'badge-primary'}`}>
            +{log.points} pts
          </span>
        )}
      </div>

      {isActive && elapsedProgress !== null && (
        <div className="prayer-window-bar" aria-hidden="true">
          <div
            className="prayer-window-bar-fill"
            style={{ width: `${Math.round(elapsedProgress * 100)}%` }}
          />
        </div>
      )}

      {log ? (
        <div className="prayer-logged-row">
          <div
            style={{
              fontSize: 14.5,
              fontWeight: 600,
              color: log.is_late ? 'var(--color-secondary)' : 'var(--color-primary)',
            }}
          >
            {log.is_late
              ? `Logged at ${formatTimeInTimezone(log.prayed_at, timezone)} (Late)`
              : `Prayed at ${formatTimeInTimezone(log.prayed_at, timezone)}`}
          </div>

          <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
            <button
              type="button"
              className="btn btn-secondary btn-sm btn-pill"
              onClick={onPickTime}
              disabled={isLoading}
            >
              Edit Time
            </button>
            <button
              type="button"
              className="icon-btn"
              onClick={() => onDeleteLog(log.id)}
              disabled={isLoading}
              aria-label={`Remove ${label} log`}
              title="Remove log"
              style={{ color: 'var(--color-on-surface-variant)' }}
            >
              <Trash2 size={18} />
            </button>
          </div>
        </div>
      ) : (
        <div className="prayer-actions-row">
          {isToday && (
            <button
              type="button"
              className="btn btn-primary btn-pill"
              style={{ flex: 1 }}
              disabled={isLoading}
              onClick={onPrayedNow}
            >
              Prayed Now
            </button>
          )}
          <button
            type="button"
            className="btn btn-secondary btn-pill"
            style={{ flex: 1 }}
            disabled={isLoading}
            onClick={onPickTime}
          >
            {isToday ? 'Earlier Time' : 'Log Time'}
          </button>
        </div>
      )}
    </article>
  );
};

interface PrayerTimePickerSheetProps {
  item: PrayerScheduleItemDto;
  prayerDate: string;
  timezone: string;
  latePoints: number;
  isToday: boolean;
  isLoading: boolean;
  onClose: () => void;
  onConfirm: (hour: number, minute: number) => Promise<void>;
}

const PrayerTimePickerSheet: React.FC<PrayerTimePickerSheetProps> = ({
  item,
  prayerDate,
  timezone,
  latePoints,
  isToday,
  isLoading,
  onClose,
  onConfirm,
}) => {
  const initial = useMemo(
    () => getTimePartsInTimezone(item.log?.prayed_at ?? item.window_start, timezone),
    [item.log?.prayed_at, item.window_start, timezone]
  );

  const [hour, setHour] = useState<number>(initial.hour);
  const [minute, setMinute] = useState<number>(initial.minute);

  useEffect(() => {
    setHour(initial.hour);
    setMinute(initial.minute);
  }, [initial.hour, initial.minute]);

  const startLocal = formatTimeInTimezone(item.window_start, timezone);
  const endLocal = formatTimeInTimezone(item.window_end, timezone);
  const label = PRAYER_LABELS[item.prayer];

  const adjustMinutes = (delta: number) => {
    const total = (((hour * 60 + minute + delta) % 1440) + 1440) % 1440;
    setHour(Math.floor(total / 60));
    setMinute(total % 60);
  };

  const setToWindowStart = () => {
    const startParts = getTimePartsInTimezone(item.window_start, timezone);
    setHour(startParts.hour);
    setMinute(startParts.minute);
  };

  const setToNow = () => {
    const nowParts = getTimePartsInTimezone(new Date().toISOString(), timezone);
    setHour(nowParts.hour);
    setMinute(nowParts.minute);
  };

  // Live score estimate for the selected time
  const estimate = useMemo(() => {
    const candidateIso = buildPrayedAtIso({
      prayerDate,
      hour,
      minute,
      timezone,
      windowStartIso: item.window_start,
      windowEndIso: item.window_end,
    });
    const candidateMs = Date.parse(candidateIso);
    const startMs = Date.parse(item.window_start);
    const endMs = Date.parse(item.window_end);
    if (Number.isNaN(candidateMs) || Number.isNaN(startMs) || Number.isNaN(endMs)) {
      return null;
    }
    if (candidateMs < startMs) {
      return { kind: 'early' as const, label: 'Before window starts' };
    }
    if (candidateMs > endMs) {
      return { kind: 'late' as const, label: `Late · +${latePoints} pts` };
    }
    const windowMin = Math.max(1, Math.round((endMs - startMs) / 60000));
    const elapsedMin = Math.max(0, Math.round((candidateMs - startMs) / 60000));
    const pts = previewPoints(item.rule, windowMin, elapsedMin);
    return { kind: 'ontime' as const, label: `Estimated: +${pts} pts` };
  }, [hour, item.rule, item.window_end, item.window_start, latePoints, minute, prayerDate, timezone]);

  return (
    <SheetModal
      open
      onClose={onClose}
      title={`When did you pray ${label}?`}
      subtitle={`Window: ${startLocal} – ${endLocal} • ${timezone}`}
      footer={
        <>
          <button type="button" className="btn btn-ghost" onClick={onClose} disabled={isLoading}>
            Cancel
          </button>
          <button
            type="button"
            className="btn btn-primary btn-pill"
            disabled={isLoading}
            onClick={() => void onConfirm(hour, minute)}
          >
            {isLoading ? <span className="spinner spinner-sm" /> : null}
            Save
          </button>
        </>
      }
    >
      <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
        <div className="time-picker-display">
          <div className="time-picker-readout" aria-live="polite">
            {pad2(hour)}:{pad2(minute)}
          </div>
          {estimate && (
            <span
              className={`badge ${
                estimate.kind === 'ontime'
                  ? 'badge-primary'
                  : estimate.kind === 'late'
                    ? 'badge-secondary'
                    : ''
              }`}
              style={
                estimate.kind === 'early'
                  ? {
                      background: 'var(--color-error-container)',
                      color: 'var(--color-on-error-container)',
                    }
                  : undefined
              }
            >
              {estimate.label}
            </span>
          )}
        </div>

        <div className="time-picker-selects">
          <label className="field">
            <span className="field-label">Hour (24h)</span>
            <select
              className="select font-mono"
              value={hour}
              onChange={(e) => setHour(Number(e.target.value))}
              aria-label="Hour"
            >
              {HOURS.map((h) => (
                <option key={h} value={h}>
                  {pad2(h)}
                </option>
              ))}
            </select>
          </label>

          <span className="time-picker-colon" aria-hidden="true">
            :
          </span>

          <label className="field">
            <span className="field-label">Minute</span>
            <select
              className="select font-mono"
              value={minute}
              onChange={(e) => setMinute(Number(e.target.value))}
              aria-label="Minute"
            >
              {MINUTES.map((m) => (
                <option key={m} value={m}>
                  {pad2(m)}
                </option>
              ))}
            </select>
          </label>
        </div>

        <div className="time-quick-pills">
          <button
            type="button"
            className="chip"
            onClick={() => adjustMinutes(-5)}
          >
            -5m
          </button>
          <button
            type="button"
            className="chip"
            onClick={() => adjustMinutes(5)}
          >
            +5m
          </button>
          <button
            type="button"
            className="chip"
            onClick={setToWindowStart}
          >
            Window Start ({startLocal})
          </button>
          {isToday && (
            <button
              type="button"
              className="chip"
              onClick={setToNow}
            >
              Now
            </button>
          )}
        </div>

        <div className="field-hint" style={{ textAlign: 'center' }}>
          Timezone: <span className="font-mono">{timezone}</span>
        </div>
      </div>
    </SheetModal>
  );
};
