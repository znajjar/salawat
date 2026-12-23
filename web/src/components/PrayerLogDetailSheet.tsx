import React from 'react';
import { Globe, Sparkles } from 'lucide-react';
import { SheetModal, UserAvatar } from './ui';
import {
  computeWindowBarMetrics,
  formatElapsedMinutes,
  formatLogDayHeading,
  formatMinutesDuration,
  formatRelativeLoggedAt,
  formatShortTimezoneLabel,
  formatTimestampWithOptionalDate,
  getTimingStatusMeta,
  isDifferentTimezone,
  resolveValidTimezone,
} from '../lib/prayerLogFormat';
import { formatTimeInTimezone } from '../lib/prayerTime';
import { formatMultiplierPct } from '../lib/scoring';
import {
  PRAYER_LABELS,
  PRAYER_NAMES,
  type GroupPrayerLogItem,
  type PrayerName,
  type PrayerScoringRule,
} from '../types/api';
import '../screens/SocialSettings.css';

export interface PrayerLogDetailSheetProps {
  item: GroupPrayerLogItem | null;
  groupName: string;
  groupTimezone: string;
  viewerTimezone: string;
  currentUserId: string | null;
  use24Hour: boolean;
  nowMs: number;
  scoringRule: PrayerScoringRule | null;
  /** Optional sibling logs from the member's same prayer day (e.g. Leaderboard today_prayers) for interactive 5-prayer pills. */
  dayPrayers?: readonly GroupPrayerLogItem[];
  onSelectLog?: (item: GroupPrayerLogItem) => void;
  onClose: () => void;
}

export const PrayerLogDetailSheet: React.FC<PrayerLogDetailSheetProps> = ({
  item,
  groupName,
  groupTimezone,
  viewerTimezone,
  currentUserId,
  use24Hour,
  nowMs,
  scoringRule,
  dayPrayers,
  onSelectLog,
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
  const shortViewerTz = formatShortTimezoneLabel(viewerTimezone) || viewerTimezone;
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

  const dayPrayersByName =
    dayPrayers && dayPrayers.length > 0
      ? new Map<PrayerName, GroupPrayerLogItem>(
          dayPrayers
            .filter((p) => p.user_id === item.user_id && p.prayer_date === item.prayer_date)
            .map((p) => [p.prayer, p])
        )
      : null;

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
            <span
              className="font-mono ss-tabular"
              style={{ color: 'var(--color-on-surface-variant)' }}
            >
              {windowStartFormatted} – {windowEndFormatted}
            </span>
          </div>

          <div
            className="log-window-track"
            role="img"
            aria-label={`Prayer window from ${windowStartFormatted} to ${windowEndFormatted}, prayed ${statusMeta.label.toLowerCase()}`}
          >
            {bar.gracePercent > 0 && (
              <div className="log-window-grace" style={{ width: `${bar.gracePercent}%` }} />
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
            <span className="log-detail-k">
              Logged At{isRemoteTz ? ` (${shortViewerTz})` : ''}
            </span>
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
              Shown in{' '}
              <strong>
                {item.display_name}&apos;s local timezone ({effectiveMemberTz})
              </strong>
              . Equivalent in your timezone ({viewerTimezone}):{' '}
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

          {dayPrayersByName ? (
            <div className="log-day-pills" role="group" aria-label="Prayers logged this day">
              {PRAYER_NAMES.map((prayer) => {
                const pl = dayPrayersByName.get(prayer) ?? null;
                const isCurrent = prayer === item.prayer;

                if (!pl) {
                  return (
                    <div key={prayer} className="log-day-pill st-empty ss-tabular">
                      <span className="log-day-pill-name">{PRAYER_LABELS[prayer]}</span>
                      <span className="log-day-pill-sub">—</span>
                    </div>
                  );
                }

                const stateCls =
                  pl.timing_status === 'on_time'
                    ? 'st-ontime'
                    : pl.timing_status === 'late'
                      ? 'st-late'
                      : 'st-laterday';
                const subText =
                  pl.timing_status === 'on_time'
                    ? `+${pl.points.toLocaleString()}`
                    : pl.timing_status === 'late'
                      ? 'Late'
                      : 'Later';

                if (onSelectLog) {
                  return (
                    <button
                      key={prayer}
                      type="button"
                      className={`log-day-pill interactive ${stateCls} ${isCurrent ? 'current' : ''} ss-tabular`}
                      aria-current={isCurrent ? 'true' : undefined}
                      onClick={() => onSelectLog(pl)}
                    >
                      <span className="log-day-pill-name">{PRAYER_LABELS[prayer]}</span>
                      <span className="log-day-pill-sub">{subText}</span>
                    </button>
                  );
                }

                return (
                  <div
                    key={prayer}
                    className={`log-day-pill ${stateCls} ${isCurrent ? 'current' : ''} ss-tabular`}
                  >
                    <span className="log-day-pill-name">{PRAYER_LABELS[prayer]}</span>
                    <span className="log-day-pill-sub">{subText}</span>
                  </div>
                );
              })}
            </div>
          ) : (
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
          )}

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
