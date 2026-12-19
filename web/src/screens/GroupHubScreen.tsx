import React, { useEffect, useState } from 'react';
import { ChevronRight, LogOut, Plus, Settings, UserPlus, Users } from 'lucide-react';
import {
  InstallBanner,
  LocationEditor,
  SheetModal,
  ThemeModal,
  UserAvatar,
  parseCoordinateInput,
} from '../components/ui';
import {
  DEFAULT_CITY,
  getCalculationMethodMeta,
  suggestedMethodForCountry,
} from '../lib/worldCities';
import { useApp } from '../state/AppContext';
import type { CalculationMethod, Madhab } from '../types/api';
import './EntryScreens.css';

export const GroupHubScreen: React.FC = () => {
  const {
    currentUser,
    groups,
    pendingInviteCode,
    isLoading,
    themeMode,
    resolvedTheme,
    setThemeMode,
    openGroup,
    joinInviteInput,
    createGroup,
    openAvatarStudio,
    openInstallGuide,
    showToast,
    signOut,
  } = useApp();

  const [inviteInput, setInviteInput] = useState(pendingInviteCode ?? '');
  const [createOpen, setCreateOpen] = useState(false);
  const [themeOpen, setThemeOpen] = useState(false);

  useEffect(() => {
    if (pendingInviteCode) {
      setInviteInput(pendingInviteCode);
    }
  }, [pendingInviteCode]);

  const handleJoinSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!inviteInput.trim()) return;
    await joinInviteInput(inviteInput);
  };

  return (
    <div className="entry-page">
      <div className="hub-wrapper">
        {/* Header */}
        <header className="hub-header">
          <div className="hub-user">
            <UserAvatar
              displayName={currentUser?.display_name ?? ''}
              avatarUrl={currentUser?.avatar_url}
              size={52}
              showEditBadge
              borderVariant="primary"
              onClick={openAvatarStudio}
            />
            <div style={{ minWidth: 0 }}>
              <h1
                className="truncate"
                style={{ margin: 0, fontSize: 22, fontWeight: 800, lineHeight: 1.2 }}
              >
                Salaam, {currentUser?.display_name ?? ''}
              </h1>
              {currentUser?.email && (
                <div className="field-hint truncate">{currentUser.email}</div>
              )}
            </div>
          </div>

          <div className="hub-header-actions">
            <button
              type="button"
              className="icon-btn"
              onClick={() => setThemeOpen(true)}
              aria-label="App settings"
              title="Appearance"
            >
              <Settings size={20} />
            </button>
            <button
              type="button"
              className="btn btn-ghost btn-sm"
              onClick={() => void signOut()}
            >
              <LogOut size={16} />
              Sign Out
            </button>
          </div>
        </header>

        <InstallBanner onOpenGuide={openInstallGuide} onNotify={showToast} />

        <div className="hub-grid">
          {/* Left column: Join a Group */}
          <div className="hub-left-col">
            <section className="card">
              <form
                onSubmit={handleJoinSubmit}
                style={{ display: 'flex', flexDirection: 'column', gap: 12 }}
              >
                <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                  <UserPlus size={19} className="text-primary" />
                  <h2 style={{ margin: 0, fontSize: 18, fontWeight: 700 }}>Join a Group</h2>
                </div>

                <label className="field">
                  <span className="field-label">Invite Link or Code</span>
                  <input
                    type="text"
                    className="input"
                    value={inviteInput}
                    onChange={(e) => setInviteInput(e.target.value)}
                    placeholder="Paste invite link or code"
                    autoCapitalize="characters"
                    autoCorrect="off"
                    spellCheck={false}
                  />
                </label>

                <button
                  type="submit"
                  className="btn btn-primary btn-full btn-pill"
                  disabled={!inviteInput.trim() || isLoading}
                >
                  {isLoading ? <span className="spinner spinner-sm" /> : null}
                  Join Group
                </button>
              </form>
            </section>
          </div>

          {/* Right column: Your Groups */}
          <section style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
            <div className="hub-section-header">
              <h2 style={{ margin: 0, fontSize: 19, fontWeight: 700 }}>Your Groups</h2>
              <button
                type="button"
                className="btn btn-primary btn-pill"
                onClick={() => setCreateOpen(true)}
              >
                <Plus size={17} />
                New Group
              </button>
            </div>

            {groups.length === 0 ? (
              <div
                className="card"
                style={{
                  display: 'flex',
                  flexDirection: 'column',
                  alignItems: 'flex-start',
                  gap: 8,
                }}
              >
                <div style={{ display: 'flex', alignItems: 'center', gap: 8, fontWeight: 700 }}>
                  <Users size={18} className="text-primary" />
                  <span>No groups yet</span>
                </div>
                <p
                  style={{
                    margin: 0,
                    fontSize: 14.5,
                    color: 'var(--color-on-surface-variant)',
                  }}
                >
                  Start a new group to invite your siblings, or paste an invite link to join.
                </p>
              </div>
            ) : (
              <div className="hub-groups-list">
                {groups.map((group) => {
                  const methodMeta = getCalculationMethodMeta(group.calculation_method);
                  const memberLabel =
                    group.member_count === 1 ? '1 member' : `${group.member_count} members`;
                  return (
                    <button
                      key={group.id}
                      type="button"
                      className="hub-group-card"
                      onClick={() => void openGroup(group.id)}
                      disabled={isLoading}
                    >
                      <div style={{ minWidth: 0, flex: 1 }}>
                        <div
                          className="truncate"
                          style={{ fontWeight: 700, fontSize: 16.5, marginBottom: 4 }}
                        >
                          {group.name}
                        </div>
                        <div
                          style={{
                            fontSize: 13,
                            color: 'var(--color-on-surface-variant)',
                            lineHeight: 1.4,
                          }}
                        >
                          {memberLabel} • {methodMeta.label} •{' '}
                          <span className="font-mono">{group.timezone}</span>
                        </div>
                      </div>
                      <div style={{ display: 'flex', alignItems: 'center', gap: 6, flexShrink: 0 }}>
                        <span
                          className={`badge ${
                            group.role === 'admin' ? 'badge-primary' : 'badge-secondary'
                          }`}
                        >
                          {group.role === 'admin' ? 'Admin' : 'Member'}
                        </span>
                        <ChevronRight size={18} className="text-muted" />
                      </div>
                    </button>
                  );
                })}
              </div>
            )}
          </section>
        </div>
      </div>

      <CreateGroupModal
        open={createOpen}
        isLoading={isLoading}
        onClose={() => setCreateOpen(false)}
        onCreate={async (payload) => {
          const ok = await createGroup(payload);
          if (ok) setCreateOpen(false);
        }}
      />

      <ThemeModal
        open={themeOpen}
        themeMode={themeMode}
        resolvedTheme={resolvedTheme}
        onThemeModeChanged={setThemeMode}
        onClose={() => setThemeOpen(false)}
      />
    </div>
  );
};

interface CreateGroupModalProps {
  open: boolean;
  isLoading: boolean;
  onClose: () => void;
  onCreate: (payload: {
    name: string;
    latitude: number;
    longitude: number;
    timezone: string;
    calculation_method: CalculationMethod;
    madhab: Madhab;
  }) => Promise<void>;
}

const CreateGroupModal: React.FC<CreateGroupModalProps> = ({
  open,
  isLoading,
  onClose,
  onCreate,
}) => {
  const [name, setName] = useState('');
  const [latText, setLatText] = useState(DEFAULT_CITY.latitude.toFixed(4));
  const [lonText, setLonText] = useState(DEFAULT_CITY.longitude.toFixed(4));
  const [timezone, setTimezone] = useState(DEFAULT_CITY.timezone);
  const [method, setMethod] = useState<CalculationMethod>(() =>
    suggestedMethodForCountry(DEFAULT_CITY.country)
  );
  const [madhab, setMadhab] = useState<Madhab>('shafi');

  const parsedLat = parseCoordinateInput(latText);
  const parsedLon = parseCoordinateInput(lonText);
  const isValid =
    name.trim().length > 0 &&
    parsedLat !== null &&
    parsedLat >= -90 &&
    parsedLat <= 90 &&
    parsedLon !== null &&
    parsedLon >= -180 &&
    parsedLon <= 180 &&
    timezone.trim().length > 0;

  const handleCreate = async () => {
    if (!isValid || parsedLat === null || parsedLon === null) return;
    await onCreate({
      name: name.trim(),
      latitude: parsedLat,
      longitude: parsedLon,
      timezone: timezone.trim(),
      calculation_method: method,
      madhab,
    });
  };

  return (
    <SheetModal
      open={open}
      onClose={onClose}
      title="Start New Group"
      subtitle="Default group location (each participant can set their own city later)"
      size="lg"
      footer={
        <>
          <button type="button" className="btn btn-ghost" onClick={onClose} disabled={isLoading}>
            Cancel
          </button>
          <button
            type="button"
            className="btn btn-primary btn-pill"
            onClick={() => void handleCreate()}
            disabled={!isValid || isLoading}
          >
            {isLoading ? <span className="spinner spinner-sm" /> : null}
            Create
          </button>
        </>
      }
    >
      <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
        <label className="field">
          <span className="field-label">Group Name</span>
          <input
            type="text"
            className="input"
            value={name}
            onChange={(e) => setName(e.target.value)}
            placeholder="Family Salawat"
            autoFocus
          />
        </label>

        <LocationEditor
          latText={latText}
          lonText={lonText}
          timezone={timezone}
          method={method}
          madhab={madhab}
          onLatChange={setLatText}
          onLonChange={setLonText}
          onTimezoneChange={setTimezone}
          onMethodChange={setMethod}
          onMadhabChange={setMadhab}
          showGeolocation
        />
      </div>
    </SheetModal>
  );
};
