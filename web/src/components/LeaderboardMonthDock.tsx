import React, { useMemo } from 'react';
import { ChevronLeft, ChevronRight } from 'lucide-react';
import { formatMonthHeading, getCurrentMonthInTimezone } from '../lib/prayerTime';

function monthDiff(fromMonth: string, toMonth: string): number {
  const [fy, fm] = fromMonth.split('-').map(Number);
  const [ty, tm] = toMonth.split('-').map(Number);
  if (!fy || !fm || !ty || !tm) return 0;
  return (ty - fy) * 12 + (tm - fm);
}

export interface LeaderboardMonthDockProps {
  selectedMonth: string;
  groupTimezone: string;
  isMonthComplete: boolean;
  onChangeMonth: (deltaMonths: number) => void;
}

export const LeaderboardMonthDock: React.FC<LeaderboardMonthDockProps> = ({
  selectedMonth,
  groupTimezone,
  isMonthComplete,
  onChangeMonth,
}) => {
  const currentMonth = useMemo(
    () => getCurrentMonthInTimezone(groupTimezone),
    [groupTimezone]
  );
  const isViewingCurrentMonth = selectedMonth >= currentMonth;

  const handleJumpToThisMonth = () => {
    const delta = monthDiff(selectedMonth, currentMonth);
    if (delta !== 0) {
      onChangeMonth(delta);
    }
  };

  return (
    <div className="lb-month-dock">
      <nav className="lb-month-bar" aria-label="Month selector">
        <button
          type="button"
          className="lb-month-nav-btn"
          onClick={() => onChangeMonth(-1)}
          aria-label="Previous month"
          title="Previous month ([)"
        >
          <ChevronLeft size={22} strokeWidth={2.1} aria-hidden="true" />
        </button>

        <div className="lb-month-center">
          <div className="lb-month-label truncate">{formatMonthHeading(selectedMonth)}</div>
          {(isMonthComplete || !isViewingCurrentMonth) && (
            <div className="lb-month-meta">
              {isMonthComplete && (
                <span className="badge badge-secondary lb-final-badge">Final</span>
              )}
              {!isViewingCurrentMonth && (
                <button
                  type="button"
                  className="btn btn-tonal btn-pill lb-this-month-btn"
                  onClick={handleJumpToThisMonth}
                >
                  This Month
                </button>
              )}
            </div>
          )}
        </div>

        <button
          type="button"
          className="lb-month-nav-btn"
          onClick={() => onChangeMonth(1)}
          disabled={isViewingCurrentMonth}
          aria-label="Next month"
          title={isViewingCurrentMonth ? 'Already in current month' : 'Next month (])'}
        >
          <ChevronRight size={22} strokeWidth={2.1} aria-hidden="true" />
        </button>
      </nav>
    </div>
  );
};
