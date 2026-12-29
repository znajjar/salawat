import React, { useEffect, useMemo } from 'react';
import {
  CheckCircle2,
  Download,
  Moon,
  RefreshCw,
  Settings,
  Smartphone,
  Sun,
  Trophy,
  WifiOff,
} from 'lucide-react';
import { resolveVisibleNavTabs } from '../../lib/spectatorMode';
import { useApp, type MainTab } from '../../state/AppContext';
import { InstallBanner } from './InstallBanner';
import { UserAvatar } from './UserAvatar';

interface NavItemDef {
  tab: MainTab;
  label: string;
  Icon: React.ComponentType<{ size?: number }>;
}

const ALL_NAV_ITEMS: Record<MainTab, NavItemDef> = {
  today: { tab: 'today', label: 'Today', Icon: CheckCircle2 },
  leaderboard: { tab: 'leaderboard', label: 'Leaderboard', Icon: Trophy },
  settings: { tab: 'settings', label: 'Settings', Icon: Settings },
};

export interface AppShellProps {
  children: React.ReactNode;
}

export const AppShell: React.FC<AppShellProps> = ({ children }) => {
  const {
    currentUser,
    isPureSpectator,
    activeTab,
    selectTab,
    openAvatarStudio,
    resolvedTheme,
    setThemeMode,
    isOnline,
    isOfflineData,
    swNeedRefresh,
    applySwUpdate,
    dismissSwUpdate,
    pwaStatus,
    openInstallGuide,
    triggerInstallApp,
    showToast,
  } = useApp();

  const navItems = useMemo(
    () =>
      resolveVisibleNavTabs(isPureSpectator).map((tab, idx) => ({
        ...ALL_NAV_ITEMS[tab],
        shortcut: String(idx + 1),
      })),
    [isPureSpectator]
  );

  // Keyboard shortcuts (1/2/3 or 1/2 for pure spectators) for iPad Magic Keyboard & Desktop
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
      const match = navItems.find((item) => item.shortcut === e.key);
      if (match) {
        selectTab(match.tab);
      }
    };

    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [navItems, selectTab]);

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
              {isPureSpectator ? 'Spectator View' : 'Prayer Tracker'}
            </span>
          </div>
        </div>

        <nav className="sidebar-nav">
          {navItems.map(({ tab, label, shortcut, Icon }) => {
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
          {pwaStatus.canInstall && (
            <button
              type="button"
              className="sidebar-nav-btn sidebar-install-btn"
              onClick={() => void triggerInstallApp()}
              title={
                pwaStatus.hasNativePrompt
                  ? 'Install Salawat app'
                  : 'Add Salawat to Home Screen'
              }
              aria-label={
                pwaStatus.hasNativePrompt
                  ? 'Install Salawat app'
                  : 'Add Salawat to Home Screen'
              }
            >
              {pwaStatus.hasNativePrompt ? (
                <Download size={19} aria-hidden="true" />
              ) : (
                <Smartphone size={19} aria-hidden="true" />
              )}
              <span className="sidebar-nav-label">Install App</span>
            </button>
          )}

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

          {activeTab !== 'settings' && (
            <InstallBanner
              onOpenGuide={openInstallGuide}
              onNotify={showToast}
              compactCopy={isPureSpectator}
            />
          )}

          {children}
        </main>
      </div>

      {/* iPhone Compact Frosted Bottom Tab Bar */}
      <nav className="app-tabbar" aria-label="Bottom navigation">
        {navItems.map(({ tab, label, Icon }) => {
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
