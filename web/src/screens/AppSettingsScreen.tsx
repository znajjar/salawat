import React, { useEffect, useMemo, useState } from 'react';
import {
  Check,
  CheckCircle2,
  Download,
  ExternalLink,
  Eye,
  LogOut,
  MapPin,
  Pencil,
  Smartphone,
  Sparkles,
  Tablet,
  X,
} from 'lucide-react';
import {
  LocationEditor,
  ReminderSettingsCard,
  SpectatorAlertsCard,
  ThemeModeSelector,
  TimeFormatSelector,
  UserAvatar,
  parseCoordinateInput,
} from '../components/ui';
import {
  DEFAULT_CITY,
  WORLD_CITIES,
  getDeviceTimezone,
  suggestedMethodForCountry,
} from '../lib/worldCities';
import { useApp } from '../state/AppContext';
import type { CalculationMethod, Madhab } from '../types/api';
import './SocialSettings.css';

function validateCoordinates(lat: number | null, lon: number | null, tz: string): string | null {
  if (lat === null || lat < -90 || lat > 90) {
    return 'Latitude must be a valid number between -90 and 90.';
  }
  if (lon === null || lon < -180 || lon > 180) {
    return 'Longitude must be a valid number between -180 and 180.';
  }
  if (!tz.trim()) {
    return 'Please choose an IANA timezone.';
  }
  return null;
}

export const AppSettingsScreen: React.FC = () => {
  const {
    serverConfig,
    currentUser,
    isPureSpectator,
    myLocation,
    isLoading,
    themeMode,
    resolvedTheme,
    timeFormatMode,
    resolvedTimeFormat,
    platform,
    pwaStatus,
    remindersEnabled,
    reminderMinutesBeforeEnd,
    ishaBedtimeEnabled,
    ishaBedtime,
    devicePushSubscribed,
    notificationPermission,
    savingReminders,
    sendingTestReminder,
    spectatorAlertGroups,
    savingSpectatorAlerts,
    sendingTestSpectatorAlert,
    setThemeMode,
    setTimeFormatMode,
    toggleReminders,
    updateReminderMinutes,
    updateIshaBedtime,
    sendTestReminder,
    updateSpectatorGroupAlert,
    sendTestSpectatorAlert,
    saveMyLocation,
    saveDisplayName,
    openAvatarStudio,
    enablePersonalTracking,
    signOut,
    openInstallGuide,
    triggerInstallApp,
  } = useApp();

  const fallbackCity = useMemo(() => {
    const devTz = getDeviceTimezone().toLowerCase();
    return WORLD_CITIES.find((c) => c.timezone.toLowerCase() === devTz) ?? DEFAULT_CITY;
  }, []);

  // --- My Prayer Location draft ---
  const [myLatText, setMyLatText] = useState(
    myLocation ? myLocation.latitude.toFixed(4) : fallbackCity.latitude.toFixed(4)
  );
  const [myLonText, setMyLonText] = useState(
    myLocation ? myLocation.longitude.toFixed(4) : fallbackCity.longitude.toFixed(4)
  );
  const [myTz, setMyTz] = useState(myLocation ? myLocation.timezone : fallbackCity.timezone);
  const [myMethod, setMyMethod] = useState<CalculationMethod>(
    myLocation ? myLocation.calculation_method : suggestedMethodForCountry(fallbackCity.country)
  );
  const [myMadhab, setMyMadhab] = useState<Madhab>(myLocation ? myLocation.madhab : 'shafi');
  const [myLocError, setMyLocError] = useState<string | null>(null);

  // --- Inline Display Name editor ---
  const [editingName, setEditingName] = useState(false);
  const [nameDraft, setNameDraft] = useState('');

  // Sync draft when personal location updates from server
  useEffect(() => {
    if (!myLocation) return;
    setMyLatText(myLocation.latitude.toFixed(4));
    setMyLonText(myLocation.longitude.toFixed(4));
    setMyTz(myLocation.timezone);
    setMyMethod(myLocation.calculation_method);
    setMyMadhab(myLocation.madhab);
    setMyLocError(null);
  }, [myLocation]);

  const handleSaveMyLocation = async () => {
    const lat = parseCoordinateInput(myLatText);
    const lon = parseCoordinateInput(myLonText);
    const err = validateCoordinates(lat, lon, myTz);
    if (err) {
      setMyLocError(err);
      return;
    }
    setMyLocError(null);
    await saveMyLocation({
      latitude: lat!,
      longitude: lon!,
      timezone: myTz.trim(),
      calculation_method: myMethod,
      madhab: myMadhab,
    });
  };

  const handleStartEditName = () => {
    setNameDraft(currentUser?.display_name ?? '');
    setEditingName(true);
  };

  const handleSaveName = async (e: React.FormEvent) => {
    e.preventDefault();
    const ok = await saveDisplayName(nameDraft);
    if (ok) {
      setEditingName(false);
    }
  };

  const handleInstallAction = async () => {
    await triggerInstallApp();
  };

  const installTitle = platform.isIPad
    ? 'Install on iPad'
    : platform.isIPhone
      ? 'Install on iPhone'
      : 'Install Salawat';

  const accountUrl = useMemo(() => {
    const raw = serverConfig?.auth?.endpoints.account_url?.trim() || '';
    if (/^https?:\/\//i.test(raw)) {
      return raw;
    }
    return null;
  }, [serverConfig?.auth?.endpoints.account_url]);

  const use24Hour = resolvedTimeFormat === '24h';

  const accountAndDisplayColumn = (
    <div className="app-settings-col">
      {/* Account */}
      <section className="card settings-card-stack">
        <div
          style={{
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            gap: 8,
          }}
        >
          <h2 className="ss-section-title">Account</h2>
          {isPureSpectator && (
            <span className="badge badge-spectator" style={{ fontSize: 12 }}>
              <Eye size={13} aria-hidden="true" />
              Spectator
            </span>
          )}
        </div>

        {currentUser && (
          <div className="account-header">
            <UserAvatar
              displayName={currentUser.display_name}
              avatarUrl={currentUser.avatar_url}
              size={56}
              showEditBadge
              borderVariant="primary"
              onClick={openAvatarStudio}
            />
            <div className="account-info">
              {editingName ? (
                <form className="inline-name-editor" onSubmit={(e) => void handleSaveName(e)}>
                  <input
                    type="text"
                    className="input"
                    value={nameDraft}
                    onChange={(e) => setNameDraft(e.target.value)}
                    placeholder="Your display name"
                    autoFocus
                    aria-label="Display name"
                  />
                  <button
                    type="submit"
                    className="btn btn-primary btn-sm"
                    disabled={isLoading || !nameDraft.trim()}
                  >
                    <Check size={15} />
                    Save
                  </button>
                  <button
                    type="button"
                    className="btn btn-ghost btn-sm"
                    onClick={() => setEditingName(false)}
                    disabled={isLoading}
                  >
                    <X size={15} />
                    Cancel
                  </button>
                </form>
              ) : (
                <>
                  <div
                    style={{ display: 'flex', alignItems: 'center', gap: 6, flexWrap: 'wrap' }}
                  >
                    <span style={{ fontWeight: 700, fontSize: 16 }}>
                      {currentUser.display_name}
                    </span>
                    <button
                      type="button"
                      className="btn btn-ghost btn-sm"
                      onClick={handleStartEditName}
                      style={{ minHeight: 32, padding: '0 8px', fontSize: 13 }}
                    >
                      <Pencil size={13} />
                      Edit Name
                    </button>
                  </div>
                  {currentUser.email && (
                    <span className="field-hint truncate">{currentUser.email}</span>
                  )}
                </>
              )}
            </div>

            {!editingName && (
              <button
                type="button"
                className="btn btn-tonal btn-sm"
                onClick={openAvatarStudio}
              >
                <Sparkles size={15} />
                Edit Avatar
              </button>
            )}
          </div>
        )}

        <hr className="ss-divider" />

        {accountUrl && (
          <a
            href={accountUrl}
            target="_blank"
            rel="noopener noreferrer"
            className="btn btn-tonal btn-full"
          >
            <ExternalLink size={16} />
            Manage Account
          </a>
        )}

        <button
          type="button"
          className="btn btn-secondary btn-full"
          onClick={() => void signOut()}
        >
          <LogOut size={17} />
          Sign Out
        </button>
      </section>

      {/* Spectator Participant Prayer Alerts (pure spectators see it prominently right below Account) */}
      {isPureSpectator && spectatorAlertGroups.length > 0 && (
        <SpectatorAlertsCard
          groups={spectatorAlertGroups}
          use24Hour={use24Hour}
          devicePushSubscribed={devicePushSubscribed}
          notificationPermission={notificationPermission}
          platform={platform}
          isSaving={savingSpectatorAlerts}
          isSendingTest={sendingTestSpectatorAlert}
          onUpdateGroup={updateSpectatorGroupAlert}
          onSendTest={sendTestSpectatorAlert}
          onOpenInstallGuide={openInstallGuide}
        />
      )}

      {/* Appearance & Time Format */}
      <section className="card settings-card-stack">
        <h2 className="ss-section-title">Appearance &amp; Time</h2>
        <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
          <span className="field-label">Theme</span>
          <ThemeModeSelector
            value={themeMode}
            resolvedTheme={resolvedTheme}
            onChange={setThemeMode}
          />
        </div>
        <hr className="ss-divider" />
        <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
          <span className="field-label">Time Format</span>
          <TimeFormatSelector
            value={timeFormatMode}
            resolvedTimeFormat={resolvedTimeFormat}
            onChange={setTimeFormatMode}
          />
        </div>
      </section>

      {/* Install App (hidden when already in standalone PWA mode) */}
      {!pwaStatus.isStandalone && (
        <section className="card settings-card-stack">
          <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
            <img
              src="/icons/icon-192.png"
              alt=""
              width={42}
              height={42}
              style={{ borderRadius: 10, flexShrink: 0 }}
            />
            <div style={{ minWidth: 0 }}>
              <h2
                className="ss-section-title"
                style={{ display: 'flex', alignItems: 'center', gap: 6 }}
              >
                {platform.isIPad ? (
                  <Tablet size={17} className="text-primary" aria-hidden="true" />
                ) : platform.isIPhone ? (
                  <Smartphone size={17} className="text-primary" aria-hidden="true" />
                ) : (
                  <Download size={17} className="text-primary" aria-hidden="true" />
                )}
                {installTitle}
              </h2>
              <p className="field-hint" style={{ margin: '2px 0 0' }}>
                {isPureSpectator
                  ? 'Launch full-screen from your Home Screen for quick, one-tap family updates.'
                  : 'Launch full-screen from your Home Screen with instant startup and offline cached prayer schedules.'}
              </p>
            </div>
          </div>

          <button
            type="button"
            className="btn btn-tonal btn-full"
            onClick={() => void handleInstallAction()}
          >
            <Download size={17} />
            {pwaStatus.hasNativePrompt ? 'Install Salawat' : 'View Install Steps'}
          </button>
        </section>
      )}

      {/* Optional opt-in card for pure spectators who later want to log their own prayers */}
      {isPureSpectator && (
        <section className="card-subtle settings-card-stack">
          <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
            <CheckCircle2 size={18} className="text-primary" aria-hidden="true" />
            <h2 className="ss-section-title" style={{ fontSize: 16 }}>
              Want to track your own prayers too?
            </h2>
          </div>
          <p className="field-hint" style={{ margin: 0, lineHeight: 1.45 }}>
            Enable personal prayer tracking to set your prayer location, log your five daily
            prayers, and turn on reminders. Your spectator groups stay unchanged.
          </p>
          <button
            type="button"
            className="btn btn-secondary btn-full"
            onClick={enablePersonalTracking}
          >
            Enable Prayer Tracking
          </button>
        </section>
      )}
    </div>
  );

  return (
    <div className="ss-screen">
      <header className="ss-header">
        <div style={{ minWidth: 0 }}>
          <h1 className="ss-title">Settings</h1>
          <p className="ss-subtitle">
            {isPureSpectator
              ? spectatorAlertGroups.length > 0
                ? 'Participant alerts, account & display preferences'
                : 'Account & display preferences'
              : 'Prayer location, reminders, display & account'}
          </p>
        </div>
      </header>

      {isPureSpectator ? (
        <div className="app-settings-single">{accountAndDisplayColumn}</div>
      ) : (
        <div className="app-settings-grid">
          {/* Column 1: Prayer Location & Reminders */}
          <div className="app-settings-col">
            {/* 1. My Prayer Location & Times */}
            <section className="card settings-card-stack">
              <div
                style={{
                  display: 'flex',
                  alignItems: 'flex-start',
                  justifyContent: 'space-between',
                  flexWrap: 'wrap',
                  gap: 8,
                }}
              >
                <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                  <MapPin size={18} className="text-primary" aria-hidden="true" />
                  <h2 className="ss-section-title">My Prayer Location &amp; Times</h2>
                </div>
                <span
                  className={`badge ${myLocation ? 'badge-primary' : 'badge-secondary'}`}
                  style={{ fontSize: 12 }}
                >
                  {myLocation ? myLocation.timezone : 'Not set'}
                </span>
              </div>

              <p className="field-hint" style={{ margin: 0 }}>
                Used to compute your daily prayer windows and reminders across the app.
              </p>

              <LocationEditor
                latText={myLatText}
                lonText={myLonText}
                timezone={myTz}
                method={myMethod}
                madhab={myMadhab}
                onLatChange={(v) => {
                  setMyLatText(v);
                  setMyLocError(null);
                }}
                onLonChange={(v) => {
                  setMyLonText(v);
                  setMyLocError(null);
                }}
                onTimezoneChange={(v) => {
                  setMyTz(v);
                  setMyLocError(null);
                }}
                onMethodChange={setMyMethod}
                onMadhabChange={setMyMadhab}
                showGeolocation
              />

              {myLocError && (
                <p className="field-hint text-error" role="alert" style={{ margin: 0 }}>
                  {myLocError}
                </p>
              )}

              <button
                type="button"
                className="btn btn-primary btn-full"
                onClick={() => void handleSaveMyLocation()}
                disabled={isLoading}
              >
                Save My Location
              </button>
            </section>

            {/* 2. Prayer Reminders */}
            <ReminderSettingsCard
              enabled={remindersEnabled}
              minutesBeforeEnd={reminderMinutesBeforeEnd}
              ishaBedtimeEnabled={ishaBedtimeEnabled}
              ishaBedtime={ishaBedtime}
              use24Hour={use24Hour}
              devicePushSubscribed={devicePushSubscribed}
              notificationPermission={notificationPermission}
              platform={platform}
              isSaving={savingReminders}
              isSendingTest={sendingTestReminder}
              onToggle={toggleReminders}
              onChangeMinutes={updateReminderMinutes}
              onUpdateIshaBedtime={updateIshaBedtime}
              onSendTest={sendTestReminder}
              onOpenInstallGuide={openInstallGuide}
            />

            {/* 3. Participant Prayer Alerts (shown when this user also spectates one or more groups) */}
            {spectatorAlertGroups.length > 0 && (
              <SpectatorAlertsCard
                groups={spectatorAlertGroups}
                use24Hour={use24Hour}
                devicePushSubscribed={devicePushSubscribed}
                notificationPermission={notificationPermission}
                platform={platform}
                isSaving={savingSpectatorAlerts}
                isSendingTest={sendingTestSpectatorAlert}
                onUpdateGroup={updateSpectatorGroupAlert}
                onSendTest={sendTestSpectatorAlert}
                onOpenInstallGuide={openInstallGuide}
              />
            )}
          </div>

          {/* Column 2: Account, Appearance & Install */}
          {accountAndDisplayColumn}
        </div>
      )}
    </div>
  );
};
