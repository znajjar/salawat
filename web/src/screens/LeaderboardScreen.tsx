import React, { useEffect, useMemo, useState } from 'react';
import {
  ArrowLeftRight,
  ChevronLeft,
  ChevronRight,
  Crown,
  Globe,
  Plus,
  RefreshCw,
  Settings,
  Trophy,
  UserPlus,
  Users,
} from 'lucide-react';
import { CreateGroupModal } from '../components/CreateGroupModal';
import { GroupSwitcherSheet } from '../components/GroupSwitcherSheet';
import { UserAvatar } from '../components/ui';
import { formatMonthHeading, getCurrentMonthInTimezone } from '../lib/prayerTime';
import { getDeviceTimezone } from '../lib/worldCities';
import { useApp } from '../state/AppContext';
import { PRAYER_LABELS, PRAYER_NAMES, type LeaderboardEntryDto } from '../types/api';
import { GroupSettingsView } from './GroupSettingsView';
import './SocialSettings.css';

function monthDiff(fromMonth: string, toMonth: string): number {
  const [fy, fm] = fromMonth.split('-').map(Number);
  const [ty, tm] = toMonth.split('-').map(Number);
  if (!fy || !fm || !ty || !tm) return 0;
  return (ty - fy) * 12 + (tm - fm);
}

export const LeaderboardScreen: React.FC = () => {
  const {
    groups,
    activeGroup,
    currentUser,
    myLocation,
    selectedMonth,
    leaderboard,
    pendingInviteCode,
    showGroupSettings,
    isLoading,
    openGroup,
    createGroup,
    joinInviteInput,
    changeMonth,
    refreshLeaderboard,
    openGroupSettings,
    closeGroupSettings,
  } = useApp();

  const [switcherOpen, setSwitcherOpen] = useState(false);
  const [createOpen, setCreateOpen] = useState(false);
  const [emptyInviteInput, setEmptyInviteInput] = useState(pendingInviteCode ?? '');

  useEffect(() => {
    if (pendingInviteCode) {
      setEmptyInviteInput(pendingInviteCode);
    }
  }, [pendingInviteCode]);

  const groupTimezone = leaderboard?.timezone || activeGroup?.timezone || getDeviceTimezone();
  const currentMonth = useMemo(
    () => getCurrentMonthInTimezone(groupTimezone),
    [groupTimezone]
  );
  const isViewingCurrentMonth = selectedMonth === currentMonth;

  // Keyboard shortcuts [ and ] for iPad Magic Keyboard & Desktop
  useEffect(() => {
    if (showGroupSettings || switcherOpen || createOpen || !activeGroup) return;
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
  }, [activeGroup, changeMonth, createOpen, showGroupSettings, switcherOpen]);

  const winner = useMemo(() => {
    if (!leaderboard || !leaderboard.winner_user_id) return null;
    return leaderboard.entries.find((e) => e.user_id === leaderboard.winner_user_id) ?? null;
  }, [leaderboard]);

  const monthStats = useMemo(() => {
    if (!leaderboard) return null;
    const totalPrayers = leaderboard.entries.reduce((sum, e) => sum + e.prayers_logged, 0);
    const totalOnTime = leaderboard.entries.reduce((sum, e) => sum + e.on_time_count, 0);
    const activeMembers = leaderboard.entries.filter((e) => e.prayers_logged > 0).length;
    const onTimeRate = totalPrayers > 0 ? Math.round((totalOnTime / totalPrayers) * 100) : null;
    return {
      totalPrayers,
      activeMembers,
      totalMembers: leaderboard.entries.length,
      onTimeRate,
    };
  }, [leaderboard]);

  const handleJumpToThisMonth = () => {
    const delta = monthDiff(selectedMonth, currentMonth);
    if (delta !== 0) {
      changeMonth(delta);
    }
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

  return (
    <div className="ss-screen">
      {/* Screen Header with Switch Group & Group Settings controls */}
      <header className="lb-header">
        <div className="lb-header-top">
          <div style={{ minWidth: 0, flex: 1 }}>
            <h1 className="ss-title truncate">
              {activeGroup?.name ?? groups[0]?.name ?? 'Leaderboard'}
            </h1>
            <p className="ss-subtitle">Monthly Leaderboard</p>
          </div>

          <div className="lb-header-actions-desktop">
            <button
              type="button"
              className="btn btn-tonal btn-sm btn-pill"
              onClick={() => setSwitcherOpen(true)}
              disabled={isLoading}
            >
              <ArrowLeftRight size={15} />
              Switch Group
            </button>
            <button
              type="button"
              className="btn btn-secondary btn-sm btn-pill"
              onClick={openGroupSettings}
              disabled={!activeGroup}
              aria-label="Group Settings"
            >
              <Settings size={15} />
              Group Settings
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

          <div className="lb-header-refresh-mobile">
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
        </div>

        <div className="lb-header-actions-mobile">
          <button
            type="button"
            className="btn btn-tonal btn-sm btn-pill"
            style={{ flex: 1 }}
            onClick={() => setSwitcherOpen(true)}
            disabled={isLoading}
          >
            <ArrowLeftRight size={15} />
            Switch Group
          </button>
          <button
            type="button"
            className="btn btn-secondary btn-sm btn-pill"
            style={{ flex: 1 }}
            onClick={openGroupSettings}
            disabled={!activeGroup}
          >
            <Settings size={15} />
            Group Settings
          </button>
        </div>
      </header>

      {/* Month Switcher */}
      <div className="card lb-month-bar">
        <button
          type="button"
          className="btn btn-ghost"
          onClick={() => changeMonth(-1)}
          aria-label="Previous month"
        >
          <ChevronLeft size={18} />
          <span>Prev</span>
        </button>

        <div className="lb-month-center">
          <span className="lb-month-label">{formatMonthHeading(selectedMonth)}</span>
          <div className="lb-month-meta">
            {leaderboard?.is_month_complete && (
              <span className="badge badge-secondary" style={{ fontSize: 11.5, padding: '2px 8px' }}>
                Final
              </span>
            )}
            {!isViewingCurrentMonth && (
              <button
                type="button"
                className="lb-this-month-btn"
                onClick={handleJumpToThisMonth}
              >
                This Month
              </button>
            )}
          </div>
        </div>

        <button
          type="button"
          className="btn btn-ghost"
          onClick={() => changeMonth(1)}
          aria-label="Next month"
        >
          <span>Next</span>
          <ChevronRight size={18} />
        </button>
      </div>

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
          {/* Left / Top Spotlight + Month Summary Rail */}
          <div className="lb-spotlight-col">
            {winner && (
              <div className="card-secondary lb-winner-card">
                <UserAvatar
                  displayName={winner.display_name}
                  avatarUrl={winner.avatar_url}
                  size={56}
                  borderVariant="secondary"
                />
                <div style={{ minWidth: 0, flex: 1 }}>
                  <div className="lb-winner-eyebrow">
                    {leaderboard.is_month_complete ? (
                      <Trophy size={14} aria-hidden="true" />
                    ) : (
                      <Crown size={14} aria-hidden="true" />
                    )}
                    <span>
                      {leaderboard.is_month_complete ? 'Month Winner' : 'Current Leader'}
                    </span>
                  </div>
                  <div className="lb-winner-name ss-tabular">
                    {winner.display_name} — {winner.total_points} pts
                  </div>
                  <div className="lb-winner-sub ss-tabular">
                    {winner.on_time_count} on-time · {winner.prayers_logged} logged
                  </div>
                </div>
              </div>
            )}

            {monthStats && (
              <div className="card settings-card-stack">
                <div
                  style={{
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'space-between',
                    gap: 8,
                  }}
                >
                  <span style={{ fontWeight: 700, fontSize: 15 }}>Month Overview</span>
                  <span
                    className="field-hint"
                    style={{ display: 'inline-flex', alignItems: 'center', gap: 4 }}
                  >
                    <Users size={13} aria-hidden="true" />
                    {monthStats.totalMembers}{' '}
                    {monthStats.totalMembers === 1 ? 'member' : 'members'}
                  </span>
                </div>

                <div className="lb-stats-grid">
                  <div className="lb-stat-tile">
                    <span className="lb-stat-label">Group Prayers</span>
                    <span className="lb-stat-value ss-tabular">{monthStats.totalPrayers}</span>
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
                    <span className="field-hint">logged this month</span>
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
                  <span>Tip: press</span>
                  <kbd className="sidebar-kbd" style={{ display: 'inline-flex' }}>
                    [
                  </kbd>
                  <span>/</span>
                  <kbd className="sidebar-kbd" style={{ display: 'inline-flex' }}>
                    ]
                  </kbd>
                  <span>to switch months</span>
                </div>
              </div>
            )}
          </div>

          {/* Right / Main Rankings List */}
          <div className="lb-rankings-col">
            {leaderboard.entries.length === 0 ? (
              <div
                className="card"
                style={{
                  textAlign: 'center',
                  padding: '28px 16px',
                  color: 'var(--color-on-surface-variant)',
                }}
              >
                No members in this group yet.
              </div>
            ) : (
              leaderboard.entries.map((entry) => (
                <LeaderboardRow
                  key={entry.user_id}
                  entry={entry}
                  isMe={entry.user_id === currentUser?.id}
                />
              ))
            )}
          </div>
        </div>
      )}

      {/* Switch Group Modal / Sheet */}
      <GroupSwitcherSheet
        open={switcherOpen}
        groups={groups}
        activeGroupId={activeGroup?.id ?? null}
        pendingInviteCode={pendingInviteCode}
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
    </div>
  );
};

interface LeaderboardRowProps {
  entry: LeaderboardEntryDto;
  isMe: boolean;
}

const LeaderboardRow: React.FC<LeaderboardRowProps> = ({ entry, isMe }) => {
  const isFirstWithPoints = entry.rank === 1 && entry.total_points > 0;

  return (
    <article className={`card lb-entry-card ${isMe ? 'lb-entry-me' : ''}`}>
      <div className="lb-entry-top">
        <div className="lb-entry-identity">
          <span
            className={`lb-rank-pill ss-tabular ${
              isFirstWithPoints ? 'lb-rank-first' : 'badge-solid'
            }`}
            aria-label={`Rank ${entry.rank}`}
          >
            {isFirstWithPoints && <Crown size={13} aria-hidden="true" />}
            #{entry.rank}
          </span>

          <UserAvatar
            displayName={entry.display_name}
            avatarUrl={entry.avatar_url}
            size={42}
            borderVariant={isMe ? 'primary' : isFirstWithPoints ? 'secondary' : 'default'}
          />

          <div style={{ minWidth: 0, flex: 1 }}>
            <div className="lb-entry-name-row">
              <span className="lb-entry-name">
                {entry.display_name}
                {isMe ? ' (You)' : ''}
              </span>
              {entry.role === 'admin' && <span className="lb-role-tag">Admin</span>}
            </div>
            <div className="lb-entry-sub ss-tabular">
              {entry.prayers_logged} logged • {entry.on_time_count} on-time • {entry.late_count}{' '}
              late
            </div>
          </div>
        </div>

        <span className="lb-entry-points ss-tabular">{entry.total_points} pts</span>
      </div>

      <div className="lb-prayer-pills">
        {PRAYER_NAMES.map((prayer) => {
          const pts = entry.per_prayer_points?.[prayer] ?? 0;
          return (
            <span key={prayer} className="lb-prayer-pill ss-tabular">
              <span>{PRAYER_LABELS[prayer]}:</span>
              <span className="lb-prayer-pill-pts">{pts}</span>
            </span>
          );
        })}
      </div>
    </article>
  );
};
