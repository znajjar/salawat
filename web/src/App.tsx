import React from 'react';
import { X } from 'lucide-react';
import { AppShell, InstallGuideModal } from './components/ui';
import { AppProvider, useApp } from './state/AppContext';
import { AuthCallbackScreen } from './screens/AuthCallbackScreen';
import { AvatarStudioScreen } from './screens/AvatarStudioScreen';
import { GroupHubScreen } from './screens/GroupHubScreen';
import { GroupSettingsScreen } from './screens/GroupSettingsScreen';
import { JoinInviteScreen } from './screens/JoinInviteScreen';
import { LeaderboardScreen } from './screens/LeaderboardScreen';
import { SignInScreen } from './screens/SignInScreen';
import { TodayPrayersScreen } from './screens/TodayPrayersScreen';

const SalawatRouter: React.FC = () => {
  const {
    isAuthCallbackRoute,
    routeJoinCode,
    isBootstrapping,
    currentUser,
    activeGroup,
    showAvatarStudio,
    activeTab,
    toast,
    dismissToast,
    installGuideOpen,
    closeInstallGuide,
    showToast,
  } = useApp();

  const showingShell =
    !isAuthCallbackRoute &&
    !routeJoinCode &&
    !isBootstrapping &&
    Boolean(currentUser) &&
    Boolean(activeGroup) &&
    !showAvatarStudio;

  let content: React.ReactNode;
  if (isAuthCallbackRoute) {
    content = <AuthCallbackScreen />;
  } else if (routeJoinCode) {
    content = <JoinInviteScreen code={routeJoinCode} />;
  } else if (isBootstrapping) {
    content = (
      <div
        style={{
          minHeight: '100dvh',
          display: 'flex',
          flexDirection: 'column',
          alignItems: 'center',
          justifyContent: 'center',
          gap: 14,
          padding: 24,
        }}
      >
        <img
          src="/icons/icon-192.png"
          alt="Salawat"
          width={68}
          height={68}
          style={{ borderRadius: 16, boxShadow: 'var(--shadow-md)' }}
        />
        <span className="spinner" aria-label="Loading Salawat" />
      </div>
    );
  } else if (!currentUser) {
    content = <SignInScreen />;
  } else if (showAvatarStudio) {
    content = <AvatarStudioScreen />;
  } else if (!activeGroup) {
    content = <GroupHubScreen />;
  } else {
    content = (
      <AppShell>
        {activeTab === 'today' && <TodayPrayersScreen />}
        {activeTab === 'leaderboard' && <LeaderboardScreen />}
        {activeTab === 'settings' && <GroupSettingsScreen />}
      </AppShell>
    );
  }

  return (
    <>
      {content}

      <InstallGuideModal
        open={installGuideOpen}
        onClose={closeInstallGuide}
        onNotify={(msg) => showToast(msg)}
      />

      {toast && (
        <div
          className={`toast-container ${showingShell ? '' : 'toast-no-tabbar'}`}
          role="status"
          aria-live="polite"
        >
          <div className={`toast ${toast.kind === 'error' ? 'toast-error' : ''}`}>
            <span style={{ flex: 1 }}>{toast.message}</span>
            <button
              type="button"
              onClick={dismissToast}
              aria-label="Dismiss message"
              style={{
                border: 'none',
                background: 'transparent',
                color: 'inherit',
                padding: 4,
                display: 'inline-flex',
                alignItems: 'center',
                justifyContent: 'center',
              }}
            >
              <X size={16} />
            </button>
          </div>
        </div>
      )}
    </>
  );
};

export const App: React.FC = () => (
  <AppProvider>
    <SalawatRouter />
  </AppProvider>
);
