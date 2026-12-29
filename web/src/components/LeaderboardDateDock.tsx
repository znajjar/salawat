import React from 'react';
import {
  ChevronLeft,
  ChevronRight,
  ChevronsLeft,
  ChevronsRight,
  RotateCcw,
} from 'lucide-react';
import {
  canStepLeaderboardNextDay,
  canStepLeaderboardNextMonth,
  formatWeekdayShortMonthDay,
} from '../lib/prayerTime';

export interface LeaderboardDateDockProps {
  selectedDate: string;
  todayDate: string;
  isMonthComplete: boolean;
  onChangeDay: (deltaDays: number) => void;
  onChangeMonth: (deltaMonths: number) => void;
  onJumpToLatest: () => void;
}

function formatCompactYearDate(dateStr: string): string {
  const [y, m, d] = dateStr.split('-').map(Number);
  if (!y || !m || !d) return dateStr;
  return new Intl.DateTimeFormat('en-US', {
    timeZone: 'UTC',
    month: 'short',
    day: 'numeric',
    year: 'numeric',
  }).format(new Date(Date.UTC(y, m - 1, d, 12, 0, 0)));
}

export const LeaderboardDateDock: React.FC<LeaderboardDateDockProps> = ({
  selectedDate,
  todayDate,
  isMonthComplete,
  onChangeDay,
  onChangeMonth,
  onJumpToLatest,
}) => {
  const canNextDay = canStepLeaderboardNextDay(selectedDate, todayDate);
  const canNextMonth = canStepLeaderboardNextMonth(selectedDate, todayDate);
  const isPastDate = selectedDate < todayDate;
  const includeYear = selectedDate.slice(0, 4) !== todayDate.slice(0, 4);
  const dateLabel = includeYear
    ? formatCompactYearDate(selectedDate)
    : formatWeekdayShortMonthDay(selectedDate, false);
  const fullDateTitle = formatWeekdayShortMonthDay(selectedDate, includeYear);

  return (
    <div className="lb-month-dock">
      <nav className="lb-date-bar" aria-label="Leaderboard date and month selector">
        <div className="lb-step-group">
          <button
            type="button"
            className="lb-step-btn lb-step-month"
            onClick={() => onChangeMonth(-1)}
            aria-label="Previous month"
            title="Previous month (Shift+[)"
          >
            <ChevronsLeft size={18} strokeWidth={1.9} aria-hidden="true" />
          </button>
          <button
            type="button"
            className="lb-step-btn lb-step-day"
            onClick={() => onChangeDay(-1)}
            aria-label="Previous day"
            title="Previous day ([)"
          >
            <ChevronLeft size={22} strokeWidth={2.1} aria-hidden="true" />
          </button>
        </div>

        <div className="lb-date-center">
          <div className="lb-date-label truncate" title={fullDateTitle}>
            {dateLabel}
          </div>
          <div className="lb-date-meta">
            {!isPastDate ? (
              <span className="lb-date-live-tag">
                <span className="lb-live-dot" aria-hidden="true" />
                Today · Live
              </span>
            ) : (
              <>
                {isMonthComplete && (
                  <span className="badge badge-secondary lb-final-badge">Final</span>
                )}
                <button
                  type="button"
                  className="lb-latest-chip"
                  onClick={onJumpToLatest}
                  aria-label="Jump to latest standings"
                  title="Jump to latest (Today)"
                >
                  <RotateCcw size={10} aria-hidden="true" />
                  Latest
                </button>
              </>
            )}
          </div>
        </div>

        <div className="lb-step-group">
          <button
            type="button"
            className="lb-step-btn lb-step-day"
            onClick={() => onChangeDay(1)}
            disabled={!canNextDay}
            aria-label="Next day"
            title={canNextDay ? 'Next day (])' : 'Already on latest day'}
          >
            <ChevronRight size={22} strokeWidth={2.1} aria-hidden="true" />
          </button>
          <button
            type="button"
            className="lb-step-btn lb-step-month"
            onClick={() => onChangeMonth(1)}
            disabled={!canNextMonth}
            aria-label="Next month"
            title={canNextMonth ? 'Next month (Shift+])' : 'Already in current month'}
          >
            <ChevronsRight size={18} strokeWidth={1.9} aria-hidden="true" />
          </button>
        </div>
      </nav>
    </div>
  );
};
