import React, { useEffect } from 'react';
import {
  CheckCircle2,
  ChevronRight,
  Moon,
  RefreshCw,
  Settings,
  Sun,
  Trophy,
  WifiOff,
} from 'lucide-react';
import { useApp, type MainTab } from '../../state/AppContext';
import { UserAvatar } from './UserAvatar';

interface NavItemDef {
  tab: MainTab;
  label: string;
  shortcut: string;
  Icon: React.ComponentType<{ size?: number }>;
}

const NAV_ITEMS: readonly NavItemDef[] = [
  { tab: 'today', label: 'Today', shortcut: '1', Icon: CheckCircle2 },
  { tab: 'leaderboard', label: 'Leaderboard', shortcut: '2', Icon: Trophy },
  { tab: 'settings', label: 'Settings', shortcut: '3', Icon: Settings },
];

export interface AppShellProps {
  children: React.ReactNode;
}

export const AppShell: React.FC<AppShellProps> = ({ children }) => {
  const {
    activeGroup,
    currentUser,
    activeTab,
    selectTab,
    leaveActiveGroupView,
    openAvatarStudio,
    resolvedTheme,
    setThemeMode,
    isOnline,
    isOfflineData,
    swNeedRefresh,
    applySwUpdate,
    dismissSwUpdate,
  } = useApp();

  // Keyboard shortcuts (1/2/3) for iPad Magic Keyboard & Desktop
  useEffect(() => {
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
      if (e.key === '1') selectTab('today');
      else if (e.key === '2') selectTab('leaderboard');
      else if (e.key === '3') selectTab('settings');
    };

    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [selectTab]);

  const toggleQuickTheme = () => {
    setThemeMode(resolvedTheme === 'dark' ? 'light' : 'dark');
  };

  return (
    <div className="app-shell">
      {/* iPad & Desktop Sidebar / Rail */}
      <aside className="app-sidebar" aria-label="Primary navigation">
        <div className="sidebar-brand">
          <img
            src="/icons/icon-192.png"
            alt="Salawat"
            width={38}
            height={38}
            style={{ borderRadius: 10, flexShrink: 0 }}
          />
          <div className="sidebar-brand-text">
            <span
              style={{
                fontWeight: 800,
                fontSize: 18,
                color: 'var(--color-primary)',
                lineHeight: 1.1,
              }}
            >
              Salawat
            </span>
            <span style={{ fontSize: 11.5, color: 'var(--color-on-surface-variant)' }}>
              Prayer Tracker
            </span>
          </div>
        </div>

        {activeGroup && (
          <button
            type="button"
            className="sidebar-group-card"
            onClick={leaveActiveGroupView}
            title="Switch Group"
          >
            <div style={{ minWidth: 0, flex: 1 }}>
              <div style={{ fontSize: 11, color: 'var(--color-on-surface-variant)' }}>
                Active Group
              </div>
              <div className="truncate" style={{ fontWeight: 700, fontSize: 14 }}>
                {activeGroup.name}
              </div>
            </div>
            <ChevronRight size={16} style={{ color: 'var(--color-on-surface-variant)', flexShrink: 0 }} />
          </button>
        )}

        <nav className="sidebar-nav">
          {NAV_ITEMS.map(({ tab, label, shortcut, Icon }) => {
            const active = activeTab === tab;
            return (
              <button
                key={tab}
                type="button"
                className="sidebar-nav-btn"
                aria-current={active ? 'page' : undefined}
                title={label}
                onClick={() => selectTab(tab)}
              >
                <Icon size={21} />
                <span className="sidebar-nav-label">{label}</span>
                <span className="sidebar-kbd" aria-hidden="true">
                  {shortcut}
                </span>
              </button>
            );
          })}
        </nav>

        <div className="sidebar-footer">
          <button
            type="button"
            className="sidebar-nav-btn"
            onClick={toggleQuickTheme}
            title={`Switch to ${resolvedTheme === 'dark' ? 'Light' : 'Dark'} mode`}
          >
            {resolvedTheme === 'dark' ? <Sun size={19} /> : <Moon size={19} />}
            <span className="sidebar-nav-label">
              {resolvedTheme === 'dark' ? 'Light Mode' : 'Dark Mode'}
            </span>
          </button>

          {currentUser && (
            <div
              style={{
                display: 'flex',
                alignItems: 'center',
                gap: 10,
                padding: '6px 4px',
              }}
            >
              <UserAvatar
                displayName={currentUser.display_name}
                avatarUrl={currentUser.avatar_url}
                size={38}
                showEditBadge
                borderVariant="primary"
                onClick={openAvatarStudio}
              />
              <div className="sidebar-profile-meta">
                <span className="truncate" style={{ fontWeight: 600, fontSize: 13.5 }}>
                  {currentUser.display_name}
                </span>
                {currentUser.email && (
                  <span
                    className="truncate"
                    style={{ fontSize: 11.5, color: 'var(--color-on-surface-variant)' }}
                  >
                    {currentUser.email}
                  </span>
                )}
              </div>
            </div>
          )}
        </div>
      </aside>

      {/* Main Content Region */}
      <div className="app-main-wrap">
        <main className="app-content">
          {swNeedRefresh && (
            <div className="status-banner status-banner-update" role="status">
              <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                <RefreshCw size={16} />
                <span>A new version of Salawat is available.</span>
              </div>
              <div style={{ display: 'flex', gap: 6 }}>
                <button
                  type="button"
                  className="btn btn-primary btn-sm btn-pill"
                  onClick={() => void applySwUpdate()}
                >
                  Reload
                </button>
                <button
                  type="button"
                  className="btn btn-ghost btn-sm"
                  onClick={dismissSwUpdate}
                >
                  Later
                </button>
              </div>
            </div>
          )}

          {(!isOnline || isOfflineData) && (
            <div className="status-banner status-banner-offline" role="status">
              <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                <WifiOff size={16} />
                <span>
                  {!isOnline
                    ? 'You are offline — viewing cached prayer data.'
                    : 'Showing cached data — pull or tap refresh to sync.'}
                </span>
              </div>
            </div>
          )}

          {children}
        </main>
      </div>

      {/* iPhone Compact Frosted Bottom Tab Bar */}
      <nav className="app-tabbar" aria-label="Bottom navigation">
        {NAV_ITEMS.map(({ tab, label, Icon }) => {
          const active = activeTab === tab;
          return (
            <button
              key={tab}
              type="button"
              className="app-tabbar-btn"
              aria-current={active ? 'page' : undefined}
              onClick={() => selectTab(tab)}
            >
              <span className="app-tabbar-indicator">
                <Icon size={21} />
              </span>
              <span>{label}</span>
            </button>
          );
        })}
      </nav>
    </div>
  );
};
