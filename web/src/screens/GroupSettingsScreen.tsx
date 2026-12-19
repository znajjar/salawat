import React, { useEffect, useId, useMemo, useState } from 'react';
import {
  ArrowLeftRight,
  Check,
  Copy,
  Download,
  LogOut,
  MapPin,
  Pencil,
  Plus,
  Share2,
  ShieldCheck,
  SlidersHorizontal,
  Smartphone,
  Sparkles,
  Tablet,
  Trash2,
  UserMinus,
  UserPlus,
  Users,
  X,
} from 'lucide-react';
import {
  LocationEditor,
  ReminderSettingsCard,
  SegmentedControl,
  SheetModal,
  ThemeModeSelector,
  UserAvatar,
  parseCoordinateInput,
} from '../components/ui';
import {
  buildLeaveConfirmationCopy,
  canKickMember,
} from '../lib/groupActions';
import {
  copyToClipboard,
  shareOrCopy,
  subscribeNativeInstallPrompt,
  triggerNativeInstallPrompt,
} from '../lib/platform';
import {
  CURVE_KINDS,
  CURVE_KIND_LABELS,
  buildPreviewCheckpoints,
  defaultStepsForRule,
  formatCurveLabel,
  formatScoringPreviewLine,
  getCurveKind,
  getRuleForPrayer,
  previewPoints,
  setRuleForPrayer,
  type CurveKind,
} from '../lib/scoring';
import { useApp } from '../state/AppContext';
import {
  PRAYER_LABELS,
  PRAYER_NAMES,
  type CalculationMethod,
  type DecayCurve,
  type GroupMemberDto,
  type GroupScoringConfig,
  type Madhab,
  type PrayerName,
  type PrayerScoringRule,
} from '../types/api';
import './SocialSettings.css';

type SettingsSection = 'group' | 'admin' | 'app';

interface SectionDef {
  id: SettingsSection;
  label: string;
  subtitle: string;
  Icon: React.ComponentType<{ size?: number }>;
}

const ALL_SECTIONS: readonly SectionDef[] = [
  { id: 'group', label: 'Group', subtitle: 'Location, members & rules', Icon: Users },
  { id: 'admin', label: 'Admin', subtitle: 'Invites, scoring & defaults', Icon: ShieldCheck },
  { id: 'app', label: 'App', subtitle: 'Reminders, theme & account', Icon: SlidersHorizontal },
];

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

function validateScoringConfig(config: GroupScoringConfig): string | null {
  if (!Number.isInteger(config.late_points) || config.late_points < 0) {
    return 'Late points must be a whole number of 0 or more.';
  }
  for (const prayer of PRAYER_NAMES) {
    const label = PRAYER_LABELS[prayer];
    const rule = config[prayer];
    if (!Number.isInteger(rule.max_points) || rule.max_points < 0) {
      return `${label}: Max points must be 0 or more.`;
    }
    if (!Number.isInteger(rule.min_points) || rule.min_points < 0) {
      return `${label}: Min points must be 0 or more.`;
    }
    if (rule.max_points < rule.min_points) {
      return `${label}: Max points (${rule.max_points}) must be greater than or equal to Min points (${rule.min_points}).`;
    }
    if (!Number.isInteger(rule.grace_minutes) || rule.grace_minutes < 0) {
      return `${label}: Grace minutes must be 0 or more.`;
    }
    if (rule.curve.type === 'power') {
      if (
        !Number.isFinite(rule.curve.exponent) ||
        rule.curve.exponent <= 0 ||
        rule.curve.exponent > 20
      ) {
        return `${label}: Power exponent must be greater than 0 and at most 20.`;
      }
    }
    if (rule.curve.type === 'stepped') {
      if (rule.curve.steps.length === 0) {
        return `${label}: Stepped curve requires at least one tier.`;
      }
      for (const step of rule.curve.steps) {
        if (!Number.isInteger(step.within_minutes) || step.within_minutes < 0) {
          return `${label}: Every step's minutes must be 0 or more.`;
        }
        if (!Number.isInteger(step.points) || step.points < 0) {
          return `${label}: Every step's points must be 0 or more.`;
        }
      }
    }
  }
  return null;
}

function formatExpiry(iso: string | null): string | null {
  if (!iso) return null;
  const ms = Date.parse(iso);
  if (Number.isNaN(ms)) return iso;
  return new Intl.DateTimeFormat('en-US', {
    month: 'short',
    day: 'numeric',
    year: 'numeric',
    hour: 'numeric',
    minute: '2-digit',
  }).format(new Date(ms));
}

export const GroupSettingsScreen: React.FC = () => {
  const {
    activeGroup,
    currentUser,
    latestInvite,
    isLoading,
    themeMode,
    resolvedTheme,
    platform,
    remindersEnabled,
    reminderMinutesBeforeEnd,
    devicePushSubscribed,
    notificationPermission,
    savingReminders,
    sendingTestReminder,
    setThemeMode,
    toggleReminders,
    updateReminderMinutes,
    sendTestReminder,
    generateInvite,
    saveMyLocation,
    resetMyLocation,
    saveGroupDetails,
    saveScoringConfig,
    saveDisplayName,
    openAvatarStudio,
    leaveActiveGroupView,
    leaveGroup,
    kickMember,
    signOut,
    openInstallGuide,
    showToast,
  } = useApp();

  const isAdmin = activeGroup?.my_role === 'admin';
  const visibleSections = useMemo(
    () => (isAdmin ? ALL_SECTIONS : ALL_SECTIONS.filter((s) => s.id !== 'admin')),
    [isAdmin]
  );

  const [selectedSection, setSelectedSection] = useState<SettingsSection>('group');
  const activeSection: SettingsSection = visibleSections.some((s) => s.id === selectedSection)
    ? selectedSection
    : 'group';

  const [selectedPrayer, setSelectedPrayer] = useState<PrayerName>('fajr');

  // --- My Prayer Location draft ---
  const [myLatText, setMyLatText] = useState('');
  const [myLonText, setMyLonText] = useState('');
  const [myTz, setMyTz] = useState('');
  const [myMethod, setMyMethod] = useState<CalculationMethod>('muslim_world_league');
  const [myMadhab, setMyMadhab] = useState<Madhab>('shafi');
  const [myLocError, setMyLocError] = useState<string | null>(null);

  // --- Admin Group Defaults draft ---
  const [groupName, setGroupName] = useState('');
  const [groupLatText, setGroupLatText] = useState('');
  const [groupLonText, setGroupLonText] = useState('');
  const [groupTz, setGroupTz] = useState('');
  const [groupMethod, setGroupMethod] = useState<CalculationMethod>('muslim_world_league');
  const [groupMadhab, setGroupMadhab] = useState<Madhab>('shafi');
  const [groupDefError, setGroupDefError] = useState<string | null>(null);

  // --- Admin Scoring draft ---
  const [scoringDraft, setScoringDraft] = useState<GroupScoringConfig | null>(null);
  const [scoringError, setScoringError] = useState<string | null>(null);
  const [exponentInputError, setExponentInputError] = useState<string | null>(null);

  // --- Inline Display Name editor ---
  const [editingName, setEditingName] = useState(false);
  const [nameDraft, setNameDraft] = useState('');

  // --- Leave Group & Kick Member confirmation modals ---
  const [leaveConfirmOpen, setLeaveConfirmOpen] = useState(false);
  const [kickTarget, setKickTarget] = useState<GroupMemberDto | null>(null);

  // --- Chromium native install availability ---
  const [canNativeInstall, setCanNativeInstall] = useState(false);
  useEffect(() => subscribeNativeInstallPrompt(setCanNativeInstall), []);

  // Sync participant's own location draft when group or my_location changes
  useEffect(() => {
    if (!activeGroup) return;
    setMyLatText(activeGroup.my_location.latitude.toFixed(4));
    setMyLonText(activeGroup.my_location.longitude.toFixed(4));
    setMyTz(activeGroup.my_location.timezone);
    setMyMethod(activeGroup.my_location.calculation_method);
    setMyMadhab(activeGroup.my_location.madhab);
    setMyLocError(null);
  }, [activeGroup?.id, activeGroup?.my_location]);

  // Sync admin group defaults draft when group details change
  useEffect(() => {
    if (!activeGroup) return;
    setGroupName(activeGroup.name);
    setGroupLatText(activeGroup.latitude.toFixed(4));
    setGroupLonText(activeGroup.longitude.toFixed(4));
    setGroupTz(activeGroup.timezone);
    setGroupMethod(activeGroup.calculation_method);
    setGroupMadhab(activeGroup.madhab);
    setGroupDefError(null);
  }, [
    activeGroup?.id,
    activeGroup?.name,
    activeGroup?.latitude,
    activeGroup?.longitude,
    activeGroup?.timezone,
    activeGroup?.calculation_method,
    activeGroup?.madhab,
  ]);

  // Sync scoring draft when group or server scoring_config changes
  useEffect(() => {
    if (!activeGroup) return;
    setScoringDraft(activeGroup.scoring_config);
    setScoringError(null);
    setExponentInputError(null);
  }, [activeGroup?.id, activeGroup?.scoring_config]);

  // Reset selected section if switching groups
  useEffect(() => {
    setSelectedSection('group');
  }, [activeGroup?.id]);

  const hasScoringChanges = useMemo(() => {
    if (!activeGroup || !scoringDraft) return false;
    return JSON.stringify(scoringDraft) !== JSON.stringify(activeGroup.scoring_config);
  }, [activeGroup, scoringDraft]);

  if (!activeGroup) return null;

  const effectiveScoring = scoringDraft ?? activeGroup.scoring_config;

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

  const handleSaveGroupDefaults = async () => {
    if (!groupName.trim()) {
      setGroupDefError('Group name cannot be empty.');
      return;
    }
    const lat = parseCoordinateInput(groupLatText);
    const lon = parseCoordinateInput(groupLonText);
    const err = validateCoordinates(lat, lon, groupTz);
    if (err) {
      setGroupDefError(err);
      return;
    }
    setGroupDefError(null);
    await saveGroupDetails({
      name: groupName.trim(),
      latitude: lat!,
      longitude: lon!,
      timezone: groupTz.trim(),
      calculation_method: groupMethod,
      madhab: groupMadhab,
    });
  };

  const handleSaveScoring = async () => {
    if (exponentInputError) {
      setScoringError(exponentInputError);
      return;
    }
    const err = validateScoringConfig(effectiveScoring);
    if (err) {
      setScoringError(err);
      return;
    }
    setScoringError(null);
    await saveScoringConfig(effectiveScoring);
  };

  const handleShareInvite = async () => {
    if (!latestInvite) return;
    const result = await shareOrCopy({
      title: `Join "${activeGroup.name}" on Salawat`,
      text: `Join our Salawat group "${activeGroup.name}"!\nInvite code: ${latestInvite.code}`,
      url: latestInvite.web_link,
    });
    if (result === 'copied') {
      showToast('Invite copied to clipboard');
    } else if (result === 'failed') {
      showToast('Could not share invite', 'error');
    }
  };

  const handleCopyWebLink = async () => {
    if (!latestInvite) return;
    const ok = await copyToClipboard(latestInvite.web_link);
    showToast(ok ? 'Web link copied' : 'Could not copy link', ok ? 'info' : 'error');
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
    if (canNativeInstall) {
      const outcome = await triggerNativeInstallPrompt();
      if (outcome === 'accepted') {
        showToast('Salawat is being installed');
      }
      return;
    }
    openInstallGuide();
  };

  const segmentedOptions = visibleSections.map((s) => ({
    value: s.id,
    label: s.label,
  }));

  const installTitle = platform.isIPad
    ? 'Install on iPad'
    : platform.isIPhone
      ? 'Install on iPhone'
      : 'Install Salawat';

  return (
    <div className="ss-screen">
      {/* Header */}
      <header className="ss-header">
        <div style={{ minWidth: 0 }}>
          <h1 className="ss-title">Settings</h1>
          <p className="ss-subtitle truncate">{activeGroup.name}</p>
        </div>
        <span className={`badge ${isAdmin ? 'badge-primary' : 'badge-secondary'}`}>
          {isAdmin ? 'Admin' : 'Member'}
        </span>
      </header>

      {/* Compact (< 900px) Segmented Sub-Tabs */}
      <div className="settings-compact-nav">
        <SegmentedControl
          options={segmentedOptions}
          value={activeSection}
          onChange={setSelectedSection}
          ariaLabel="Settings sections"
        />
      </div>

      {/* Responsive Split-Pane (iPad/Desktop >= 900px) + Content */}
      <div className="settings-split">
        <nav className="card settings-split-nav" aria-label="Settings sections">
          {visibleSections.map(({ id, label, subtitle, Icon }) => {
            const active = activeSection === id;
            return (
              <button
                key={id}
                type="button"
                className="settings-nav-item"
                aria-current={active ? 'true' : undefined}
                onClick={() => setSelectedSection(id)}
              >
                <span className="settings-nav-icon" aria-hidden="true">
                  <Icon size={18} />
                </span>
                <span style={{ minWidth: 0, flex: 1 }}>
                  <span style={{ display: 'block', fontWeight: 700, fontSize: 14.5 }}>
                    {label}
                  </span>
                  <span
                    className="truncate"
                    style={{
                      display: 'block',
                      fontSize: 12,
                      opacity: active ? 0.85 : 1,
                      color: active ? 'inherit' : 'var(--color-on-surface-variant)',
                    }}
                  >
                    {subtitle}
                  </span>
                </span>
              </button>
            );
          })}
        </nav>

        <div className="settings-split-pane">
          {/* ================= GROUP SECTION ================= */}
          {activeSection === 'group' && (
            <>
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
                    className={`badge ${
                      activeGroup.my_location.uses_group_default
                        ? 'badge-secondary'
                        : 'badge-primary'
                    }`}
                    style={{ fontSize: 12 }}
                  >
                    {activeGroup.my_location.uses_group_default
                      ? `Group Default (${activeGroup.my_location.timezone})`
                      : `Personal (${activeGroup.my_location.timezone})`}
                  </span>
                </div>

                <p className="field-hint" style={{ margin: 0 }}>
                  {activeGroup.my_location.uses_group_default
                    ? `Using group default (${activeGroup.my_location.timezone}). Pick your own city if you live elsewhere.`
                    : `Using your personal location (${activeGroup.my_location.timezone}).`}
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

                <div className="settings-btn-row">
                  <button
                    type="button"
                    className="btn btn-primary"
                    onClick={() => void handleSaveMyLocation()}
                    disabled={isLoading}
                  >
                    Save My Location
                  </button>
                  {!activeGroup.my_location.uses_group_default && (
                    <button
                      type="button"
                      className="btn btn-secondary"
                      onClick={() => void resetMyLocation()}
                      disabled={isLoading}
                    >
                      Use Default
                    </button>
                  )}
                </div>
              </section>

              {/* 2. Members List */}
              <section className="card settings-card-stack">
                <h2 className="ss-section-title">Members ({activeGroup.members.length})</h2>
                <div className="member-list">
                  {activeGroup.members.map((member) => {
                    const isMe = member.user_id === currentUser?.id;
                    const kickable = canKickMember(activeGroup, currentUser?.id, member);
                    return (
                      <div key={member.user_id} className="member-row">
                        <div className="member-row-main">
                          <UserAvatar
                            displayName={member.display_name}
                            avatarUrl={member.avatar_url}
                            size={40}
                            borderVariant={isMe ? 'primary' : 'default'}
                          />
                          <div style={{ minWidth: 0, flex: 1 }}>
                            <div style={{ fontWeight: 600, fontSize: 15 }}>
                              {member.display_name}
                              {isMe ? ' (You)' : ''}
                            </div>
                            <div className="member-meta">
                              <span>{member.email || 'No email'}</span>
                              <span aria-hidden="true">•</span>
                              <span className="font-mono">
                                {member.timezone}
                                {member.has_custom_location ? ' (Custom)' : ''}
                              </span>
                            </div>
                          </div>
                        </div>

                        <div className="member-row-actions">
                          <span
                            style={{
                              fontSize: 12.5,
                              fontWeight: 700,
                              color: 'var(--color-primary)',
                              whiteSpace: 'nowrap',
                              flexShrink: 0,
                            }}
                          >
                            {member.role === 'admin' ? 'Admin (Competing)' : 'Member'}
                          </span>
                          {kickable && (
                            <button
                              type="button"
                              className="btn btn-danger-ghost btn-sm"
                              style={{ minHeight: 34, padding: '0 10px', fontSize: 13 }}
                              disabled={isLoading}
                              aria-label={`Kick ${member.display_name}`}
                              onClick={() => setKickTarget(member)}
                            >
                              <UserMinus size={14} />
                              Kick
                            </button>
                          )}
                        </div>
                      </div>
                    );
                  })}
                </div>
              </section>

              {/* 3. Read-only Scoring Rules (non-admin only) */}
              {!isAdmin && (
                <section className="card settings-card-stack">
                  <h2 className="ss-section-title">Scoring Rules</h2>
                  <div className="chip-row" role="tablist" aria-label="Select prayer rule">
                    {PRAYER_NAMES.map((p) => (
                      <button
                        key={p}
                        type="button"
                        role="tab"
                        aria-selected={selectedPrayer === p}
                        className={`chip ${selectedPrayer === p ? 'chip-selected' : ''}`}
                        onClick={() => setSelectedPrayer(p)}
                      >
                        {PRAYER_LABELS[p]}
                      </button>
                    ))}
                  </div>

                  <ReadOnlyScoringSummary
                    prayer={selectedPrayer}
                    rule={getRuleForPrayer(activeGroup.scoring_config, selectedPrayer)}
                    latePoints={activeGroup.scoring_config.late_points}
                  />
                </section>
              )}

              {/* 4. Switch Group & Leave Group */}
              <div className="settings-btn-row">
                <button
                  type="button"
                  className="btn btn-secondary"
                  onClick={leaveActiveGroupView}
                  disabled={isLoading}
                >
                  <ArrowLeftRight size={17} />
                  Switch Group
                </button>
                <button
                  type="button"
                  className="btn btn-danger-outline"
                  onClick={() => setLeaveConfirmOpen(true)}
                  disabled={isLoading}
                >
                  <LogOut size={17} />
                  Leave Group
                </button>
              </div>
            </>
          )}

          {/* ================= ADMIN SECTION ================= */}
          {activeSection === 'admin' && isAdmin && (
            <>
              {/* 1. Invite Siblings */}
              <section className="card settings-card-stack">
                <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                  <UserPlus size={18} className="text-primary" aria-hidden="true" />
                  <h2 className="ss-section-title">Invite Siblings</h2>
                </div>
                <p className="field-hint" style={{ margin: 0 }}>
                  Create an invite link to add other devices to &ldquo;{activeGroup.name}&rdquo;.
                </p>

                <button
                  type="button"
                  className="btn btn-primary btn-full"
                  onClick={() => void generateInvite()}
                  disabled={isLoading}
                >
                  Generate Invite Link
                </button>

                {latestInvite && (
                  <div className="invite-box">
                    <div
                      style={{
                        display: 'flex',
                        alignItems: 'baseline',
                        justifyContent: 'space-between',
                        flexWrap: 'wrap',
                        gap: 8,
                      }}
                    >
                      <div>
                        <span className="field-label" style={{ display: 'block' }}>
                          Invite Code
                        </span>
                        <span className="invite-code-display">{latestInvite.code}</span>
                      </div>
                      {(latestInvite.expires_at || latestInvite.max_uses != null) && (
                        <span className="field-hint">
                          {[
                            latestInvite.expires_at
                              ? `Expires ${formatExpiry(latestInvite.expires_at)}`
                              : null,
                            latestInvite.max_uses != null
                              ? `Max ${latestInvite.max_uses} uses`
                              : null,
                          ]
                            .filter(Boolean)
                            .join(' · ')}
                        </span>
                      )}
                    </div>

                    <hr className="ss-divider" />

                    <div className="invite-link-line">
                      <strong>Web Link:</strong>{' '}
                      <span className="font-mono">{latestInvite.web_link}</span>
                    </div>
                    <div className="invite-link-line">
                      <strong>App Deep Link:</strong>{' '}
                      <span className="font-mono">{latestInvite.app_link}</span>
                    </div>

                    <div className="settings-btn-row" style={{ marginTop: 4 }}>
                      <button
                        type="button"
                        className="btn btn-primary"
                        onClick={() => void handleShareInvite()}
                      >
                        <Share2 size={17} />
                        Share Link
                      </button>
                      <button
                        type="button"
                        className="btn btn-secondary"
                        onClick={() => void handleCopyWebLink()}
                      >
                        <Copy size={17} />
                        Copy Web Link
                      </button>
                    </div>
                  </div>
                )}
              </section>

              {/* 2. Scoring Configuration */}
              <section className="card settings-card-stack">
                <div
                  style={{
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'space-between',
                    flexWrap: 'wrap',
                    gap: 8,
                  }}
                >
                  <h2 className="ss-section-title">Scoring Configuration</h2>
                  {hasScoringChanges && (
                    <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                      <span className="badge badge-secondary" style={{ fontSize: 11.5 }}>
                        Unsaved changes
                      </span>
                      <button
                        type="button"
                        className="btn btn-ghost btn-sm"
                        style={{ minHeight: 30, padding: '0 8px', fontSize: 12.5 }}
                        onClick={() => {
                          setScoringDraft(activeGroup.scoring_config);
                          setScoringError(null);
                        }}
                      >
                        Discard
                      </button>
                    </div>
                  )}
                </div>

                <div className="chip-row" role="tablist" aria-label="Select prayer to configure">
                  {PRAYER_NAMES.map((p) => (
                    <button
                      key={p}
                      type="button"
                      role="tab"
                      aria-selected={selectedPrayer === p}
                      className={`chip ${selectedPrayer === p ? 'chip-selected' : ''}`}
                      onClick={() => setSelectedPrayer(p)}
                    >
                      {PRAYER_LABELS[p]}
                    </button>
                  ))}
                </div>

                <PrayerScoringEditor
                  prayer={selectedPrayer}
                  rule={getRuleForPrayer(effectiveScoring, selectedPrayer)}
                  latePoints={effectiveScoring.late_points}
                  onRuleChange={(updatedRule) => {
                    setScoringDraft(setRuleForPrayer(effectiveScoring, selectedPrayer, updatedRule));
                    setScoringError(null);
                  }}
                  onLatePointsChange={(latePoints) => {
                    setScoringDraft({ ...effectiveScoring, late_points: latePoints });
                    setScoringError(null);
                  }}
                  onExponentErrorChange={setExponentInputError}
                />

                {scoringError && (
                  <p className="field-hint text-error" role="alert" style={{ margin: 0 }}>
                    {scoringError}
                  </p>
                )}

                <button
                  type="button"
                  className="btn btn-primary btn-full"
                  onClick={() => void handleSaveScoring()}
                  disabled={isLoading}
                >
                  Save Scoring Rules
                </button>
              </section>

              {/* 3. Group Default Location & Method */}
              <section className="card settings-card-stack">
                <h2 className="ss-section-title">Group Default Location &amp; Method</h2>
                <p className="field-hint" style={{ margin: 0 }}>
                  Used as the default for members who haven&apos;t set their own location.
                </p>

                <label className="field">
                  <span className="field-label">Group Name</span>
                  <input
                    type="text"
                    className="input"
                    value={groupName}
                    onChange={(e) => {
                      setGroupName(e.target.value);
                      setGroupDefError(null);
                    }}
                    placeholder="Family Salawat"
                  />
                </label>

                <LocationEditor
                  latText={groupLatText}
                  lonText={groupLonText}
                  timezone={groupTz}
                  method={groupMethod}
                  madhab={groupMadhab}
                  onLatChange={(v) => {
                    setGroupLatText(v);
                    setGroupDefError(null);
                  }}
                  onLonChange={(v) => {
                    setGroupLonText(v);
                    setGroupDefError(null);
                  }}
                  onTimezoneChange={(v) => {
                    setGroupTz(v);
                    setGroupDefError(null);
                  }}
                  onMethodChange={setGroupMethod}
                  onMadhabChange={setGroupMadhab}
                  showGeolocation
                />

                {groupDefError && (
                  <p className="field-hint text-error" role="alert" style={{ margin: 0 }}>
                    {groupDefError}
                  </p>
                )}

                <button
                  type="button"
                  className="btn btn-secondary btn-full"
                  onClick={() => void handleSaveGroupDefaults()}
                  disabled={isLoading}
                >
                  Save Group Defaults
                </button>
              </section>
            </>
          )}

          {/* ================= APP SECTION ================= */}
          {activeSection === 'app' && (
            <>
              {/* 1. Prayer-End Reminder Notifications */}
              <ReminderSettingsCard
                enabled={remindersEnabled}
                minutesBeforeEnd={reminderMinutesBeforeEnd}
                devicePushSubscribed={devicePushSubscribed}
                notificationPermission={notificationPermission}
                platform={platform}
                isSaving={savingReminders}
                isSendingTest={sendingTestReminder}
                onToggle={toggleReminders}
                onChangeMinutes={updateReminderMinutes}
                onSendTest={sendTestReminder}
                onOpenInstallGuide={openInstallGuide}
              />

              {/* 2. Appearance */}
              <section className="card settings-card-stack">
                <h2 className="ss-section-title">Appearance</h2>
                <ThemeModeSelector
                  value={themeMode}
                  resolvedTheme={resolvedTheme}
                  onChange={setThemeMode}
                />
              </section>

              {/* 2. Account */}
              <section className="card settings-card-stack">
                <h2 className="ss-section-title">Account</h2>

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
                          <div style={{ display: 'flex', alignItems: 'center', gap: 6, flexWrap: 'wrap' }}>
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

                <div className="settings-btn-row">
                  <button
                    type="button"
                    className="btn btn-secondary"
                    onClick={leaveActiveGroupView}
                  >
                    <ArrowLeftRight size={17} />
                    All Groups
                  </button>
                  <button
                    type="button"
                    className="btn btn-secondary"
                    onClick={() => void signOut()}
                  >
                    <LogOut size={17} />
                    Sign Out
                  </button>
                </div>
              </section>

              {/* 3. Install App (hidden when already in standalone PWA mode) */}
              {!platform.isStandalone && (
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
                      <h2 className="ss-section-title" style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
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
                        Launch full-screen from your Home Screen with instant startup and offline
                        cached prayer schedules.
                      </p>
                    </div>
                  </div>

                  <button
                    type="button"
                    className="btn btn-tonal btn-full"
                    onClick={() => void handleInstallAction()}
                  >
                    <Download size={17} />
                    {canNativeInstall ? 'Install Salawat' : 'View Install Steps'}
                  </button>
                </section>
              )}
            </>
          )}
        </div>
      </div>

      {/* Confirm Leave Group Modal */}
      {(() => {
        const leaveCopy = buildLeaveConfirmationCopy(activeGroup, currentUser?.id);
        return (
          <SheetModal
            open={leaveConfirmOpen}
            onClose={() => {
              if (!isLoading) setLeaveConfirmOpen(false);
            }}
            title={leaveCopy.title}
            footer={
              <>
                <button
                  type="button"
                  className="btn btn-ghost"
                  onClick={() => setLeaveConfirmOpen(false)}
                  disabled={isLoading}
                >
                  Cancel
                </button>
                <button
                  type="button"
                  className="btn btn-danger btn-pill"
                  disabled={isLoading}
                  onClick={async () => {
                    const ok = await leaveGroup();
                    if (ok) setLeaveConfirmOpen(false);
                  }}
                >
                  {isLoading ? <span className="spinner spinner-sm" /> : <LogOut size={16} />}
                  {leaveCopy.confirmLabel}
                </button>
              </>
            }
          >
            <p style={{ margin: 0, fontSize: 15, lineHeight: 1.5 }}>{leaveCopy.body}</p>
          </SheetModal>
        );
      })()}

      {/* Confirm Kick Member Modal */}
      <SheetModal
        open={kickTarget !== null}
        onClose={() => {
          if (!isLoading) setKickTarget(null);
        }}
        title={kickTarget ? `Kick ${kickTarget.display_name}?` : 'Kick Member'}
        footer={
          <>
            <button
              type="button"
              className="btn btn-ghost"
              onClick={() => setKickTarget(null)}
              disabled={isLoading}
            >
              Cancel
            </button>
            <button
              type="button"
              className="btn btn-danger btn-pill"
              disabled={isLoading || !kickTarget}
              onClick={async () => {
                if (!kickTarget) return;
                const ok = await kickMember(kickTarget.user_id, kickTarget.display_name);
                if (ok) setKickTarget(null);
              }}
            >
              {isLoading ? <span className="spinner spinner-sm" /> : <UserMinus size={16} />}
              Kick Member
            </button>
          </>
        }
      >
        {kickTarget && (
          <p style={{ margin: 0, fontSize: 15, lineHeight: 1.5 }}>
            <strong>{kickTarget.display_name}</strong> will be removed from &ldquo;{activeGroup.name}
            &rdquo; and its leaderboard. They will need a new invite link to rejoin.
          </p>
        )}
      </SheetModal>
    </div>
  );
};

/* ================= SCORING SUBCOMPONENTS ================= */

interface PrayerScoringEditorProps {
  prayer: PrayerName;
  rule: PrayerScoringRule;
  latePoints: number;
  onRuleChange: (rule: PrayerScoringRule) => void;
  onLatePointsChange: (latePoints: number) => void;
  onExponentErrorChange: (error: string | null) => void;
}

const PrayerScoringEditor: React.FC<PrayerScoringEditorProps> = ({
  prayer,
  rule,
  latePoints,
  onRuleChange,
  onLatePointsChange,
  onExponentErrorChange,
}) => {
  const curveKind = getCurveKind(rule.curve);

  // Local text drafts so mobile users can clear & retype numbers effortlessly
  const [maxText, setMaxText] = useState(String(rule.max_points));
  const [minText, setMinText] = useState(String(rule.min_points));
  const [graceText, setGraceText] = useState(String(rule.grace_minutes));
  const [lateText, setLateText] = useState(String(latePoints));
  const [exponentText, setExponentText] = useState(
    rule.curve.type === 'power' ? String(rule.curve.exponent) : '1.5'
  );
  const [localExpError, setLocalExpError] = useState<string | null>(null);

  useEffect(() => {
    setMaxText(String(rule.max_points));
    setMinText(String(rule.min_points));
    setGraceText(String(rule.grace_minutes));
    if (rule.curve.type === 'power') {
      setExponentText(String(rule.curve.exponent));
    }
    setLocalExpError(null);
    onExponentErrorChange(null);
    // Reset text inputs when switching prayer tabs or when Discard/server updates values externally
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [prayer]);

  useEffect(() => {
    if (maxText !== '' && Number.parseInt(maxText, 10) !== rule.max_points) {
      setMaxText(String(rule.max_points));
    }
  }, [rule.max_points, maxText]);

  useEffect(() => {
    if (minText !== '' && Number.parseInt(minText, 10) !== rule.min_points) {
      setMinText(String(rule.min_points));
    }
  }, [rule.min_points, minText]);

  useEffect(() => {
    if (graceText !== '' && Number.parseInt(graceText, 10) !== rule.grace_minutes) {
      setGraceText(String(rule.grace_minutes));
    }
  }, [rule.grace_minutes, graceText]);

  useEffect(() => {
    if (rule.curve.type === 'power') {
      const parsed = Number.parseFloat(exponentText.replace(',', '.'));
      if (parsed !== rule.curve.exponent) {
        setExponentText(String(rule.curve.exponent));
      }
      setLocalExpError(null);
      onExponentErrorChange(null);
    } else {
      setLocalExpError(null);
      onExponentErrorChange(null);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [rule.curve]);

  useEffect(() => {
    if (lateText !== '' && Number.parseInt(lateText, 10) !== latePoints) {
      setLateText(String(latePoints));
    }
  }, [latePoints, lateText]);

  const handleIntChange = (raw: string, setText: (s: string) => void, onCommit: (n: number) => void) => {
    const cleaned = raw.replace(/[^\d]/g, '');
    setText(cleaned);
    if (cleaned !== '') {
      const parsed = Number.parseInt(cleaned, 10);
      if (!Number.isNaN(parsed) && parsed >= 0) {
        onCommit(parsed);
      }
    }
  };

  const handleSelectCurve = (kind: CurveKind) => {
    let nextCurve: DecayCurve;
    switch (kind) {
      case 'linear':
        nextCurve = { type: 'linear' };
        break;
      case 'early_drop':
        nextCurve = { type: 'power', exponent: 0.5 };
        break;
      case 'late_drop':
        nextCurve = { type: 'power', exponent: 2.0 };
        break;
      case 'custom_power': {
        const parsed = Number.parseFloat(exponentText.replace(',', '.'));
        const safeExp = Number.isFinite(parsed) && parsed > 0 && parsed <= 20 ? parsed : 1.5;
        setExponentText(String(safeExp));
        nextCurve = { type: 'power', exponent: safeExp };
        break;
      }
      case 'stepped':
        nextCurve =
          rule.curve.type === 'stepped'
            ? rule.curve
            : { type: 'stepped', steps: defaultStepsForRule(rule) };
        break;
      case 'flat':
        nextCurve = { type: 'flat' };
        break;
    }
    onRuleChange({ ...rule, curve: nextCurve });
  };

  return (
    <div className="settings-card-stack">
      <div className="scoring-num-grid">
        <label className="field">
          <span className="field-label">Max Pts</span>
          <input
            type="text"
            inputMode="numeric"
            className="input ss-tabular"
            value={maxText}
            onChange={(e) =>
              handleIntChange(e.target.value, setMaxText, (v) =>
                onRuleChange({ ...rule, max_points: v })
              )
            }
            onBlur={() => setMaxText(String(rule.max_points))}
          />
        </label>

        <label className="field">
          <span className="field-label">Min Pts</span>
          <input
            type="text"
            inputMode="numeric"
            className="input ss-tabular"
            value={minText}
            onChange={(e) =>
              handleIntChange(e.target.value, setMinText, (v) =>
                onRuleChange({ ...rule, min_points: v })
              )
            }
            onBlur={() => setMinText(String(rule.min_points))}
          />
        </label>

        <label className="field">
          <span className="field-label">Grace (m)</span>
          <input
            type="text"
            inputMode="numeric"
            className="input ss-tabular"
            value={graceText}
            onChange={(e) =>
              handleIntChange(e.target.value, setGraceText, (v) =>
                onRuleChange({ ...rule, grace_minutes: v })
              )
            }
            onBlur={() => setGraceText(String(rule.grace_minutes))}
          />
        </label>
      </div>

      <label className="field">
        <span className="field-label">
          Late Points (after window ends, applies to all prayers)
        </span>
        <input
          type="text"
          inputMode="numeric"
          className="input ss-tabular"
          value={lateText}
          onChange={(e) => handleIntChange(e.target.value, setLateText, onLatePointsChange)}
          onBlur={() => setLateText(String(latePoints))}
        />
      </label>

      <div className="field">
        <span className="field-label">Decay Curve for {PRAYER_LABELS[prayer]}</span>
        <div className="chip-row">
          {CURVE_KINDS.map((kind) => (
            <button
              key={kind}
              type="button"
              className={`chip ${curveKind === kind ? 'chip-selected' : ''}`}
              aria-pressed={curveKind === kind}
              onClick={() => handleSelectCurve(kind)}
            >
              {CURVE_KIND_LABELS[kind]}
            </button>
          ))}
        </div>
      </div>

      {curveKind === 'custom_power' && (
        <label className="field">
          <span className="field-label">
            Power Exponent (&lt;1 drops fast early, &gt;1 stays high longer)
          </span>
          <input
            type="text"
            inputMode="decimal"
            className="input ss-tabular"
            value={exponentText}
            onChange={(e) => {
              const raw = e.target.value;
              setExponentText(raw);
              const parsed = Number.parseFloat(raw.replace(',', '.'));
              if (Number.isFinite(parsed) && parsed > 0 && parsed <= 20) {
                setLocalExpError(null);
                onExponentErrorChange(null);
                onRuleChange({ ...rule, curve: { type: 'power', exponent: parsed } });
              } else {
                const msg = `${PRAYER_LABELS[prayer]}: Power exponent must be greater than 0 and at most 20.`;
                setLocalExpError(msg);
                onExponentErrorChange(msg);
              }
            }}
            placeholder="1.5"
          />
          <span className={`field-hint ${localExpError ? 'text-error' : ''}`}>
            {localExpError ?? 'Allowed range: greater than 0 up to 20.'}
          </span>
        </label>
      )}

      {rule.curve.type === 'stepped' && (() => {
        const steps = rule.curve.steps;
        return (
          <div className="field" style={{ gap: 8 }}>
            <span className="field-label">Stepped Tiers (within X minutes → points)</span>
            {steps.map((step, idx) => (
              <div key={idx} className="step-row">
                <label className="field">
                  <span className="field-hint">Within (m)</span>
                  <input
                    type="text"
                    inputMode="numeric"
                    className="input ss-tabular"
                    value={String(step.within_minutes)}
                    onChange={(e) => {
                      const cleaned = e.target.value.replace(/[^\d]/g, '');
                      const mins = cleaned === '' ? 0 : Number.parseInt(cleaned, 10);
                      const next = steps.map((s, i) =>
                        i === idx ? { ...s, within_minutes: Math.max(0, mins) } : s
                      );
                      onRuleChange({ ...rule, curve: { type: 'stepped', steps: next } });
                    }}
                  />
                </label>

                <label className="field">
                  <span className="field-hint">Points</span>
                  <input
                    type="text"
                    inputMode="numeric"
                    className="input ss-tabular"
                    value={String(step.points)}
                    onChange={(e) => {
                      const cleaned = e.target.value.replace(/[^\d]/g, '');
                      const pts = cleaned === '' ? 0 : Number.parseInt(cleaned, 10);
                      const next = steps.map((s, i) =>
                        i === idx ? { ...s, points: Math.max(0, pts) } : s
                      );
                      onRuleChange({ ...rule, curve: { type: 'stepped', steps: next } });
                    }}
                  />
                </label>

                {steps.length > 1 && (
                  <button
                    type="button"
                    className="btn btn-danger-ghost"
                    aria-label={`Remove tier ${idx + 1}`}
                    onClick={() => {
                      const next = steps.filter((_, i) => i !== idx);
                      onRuleChange({ ...rule, curve: { type: 'stepped', steps: next } });
                    }}
                  >
                    <Trash2 size={16} />
                    <span className="step-remove-label">Remove</span>
                  </button>
                )}
              </div>
            ))}

            <div>
              <button
                type="button"
                className="btn btn-ghost btn-sm"
                onClick={() => {
                  const maxWithin = steps.reduce((acc, s) => Math.max(acc, s.within_minutes), 0);
                  const next = [
                    ...steps,
                    { within_minutes: maxWithin + 30, points: rule.min_points },
                  ];
                  onRuleChange({ ...rule, curve: { type: 'stepped', steps: next } });
                }}
              >
                <Plus size={16} />
                Add Step
              </button>
            </div>
          </div>
        );
      })()}

      {/* Visual SVG Decay Curve Chart + 90m Preview */}
      <div className="scoring-chart-box">
        <DecayCurveChart rule={rule} />
        <span className="scoring-preview-text ss-tabular">
          {formatScoringPreviewLine(rule, 90)}
        </span>
      </div>
    </div>
  );
};

interface ReadOnlyScoringSummaryProps {
  prayer: PrayerName;
  rule: PrayerScoringRule;
  latePoints: number;
}

const ReadOnlyScoringSummary: React.FC<ReadOnlyScoringSummaryProps> = ({
  prayer,
  rule,
  latePoints,
}) => (
  <div className="settings-card-stack">
    <div className="scoring-summary-grid">
      <div className="scoring-summary-cell">
        <span className="lb-stat-label">Max</span>
        <span className="ss-tabular" style={{ fontWeight: 700, fontSize: 15 }}>
          {rule.max_points} pts
        </span>
      </div>
      <div className="scoring-summary-cell">
        <span className="lb-stat-label">Min</span>
        <span className="ss-tabular" style={{ fontWeight: 700, fontSize: 15 }}>
          {rule.min_points} pts
        </span>
      </div>
      <div className="scoring-summary-cell">
        <span className="lb-stat-label">Grace</span>
        <span className="ss-tabular" style={{ fontWeight: 700, fontSize: 15 }}>
          {rule.grace_minutes}m
        </span>
      </div>
      <div className="scoring-summary-cell">
        <span className="lb-stat-label">Late</span>
        <span className="ss-tabular" style={{ fontWeight: 700, fontSize: 15 }}>
          {latePoints} pts
        </span>
      </div>
    </div>

    <div className="field-hint">
      {PRAYER_LABELS[prayer]} curve: <strong>{formatCurveLabel(rule.curve)}</strong>
    </div>

    <div className="scoring-chart-box">
      <DecayCurveChart rule={rule} />
      <span className="scoring-preview-text ss-tabular">{formatScoringPreviewLine(rule, 90)}</span>
    </div>
  </div>
);

interface DecayCurveChartProps {
  rule: PrayerScoringRule;
  sampleWindow?: number;
}

const DecayCurveChart: React.FC<DecayCurveChartProps> = ({ rule, sampleWindow = 90 }) => {
  const gradId = useId();
  const width = 320;
  const height = 122;
  const padLeft = 36;
  const padRight = 14;
  const padTop = 12;
  const padBottom = 24;
  const plotW = width - padLeft - padRight;
  const plotH = height - padTop - padBottom;

  const { linePath, areaPath, yMax, checkpoints, graceWidth } = useMemo(() => {
    const samples: Array<{ m: number; pts: number }> = [];
    for (let m = 0; m <= sampleWindow; m += 1) {
      samples.push({ m, pts: previewPoints(rule, sampleWindow, m) });
    }

    const peakSample = samples.reduce((acc, s) => Math.max(acc, s.pts), rule.max_points);
    const computedYMax = Math.max(10, peakSample);

    const xFor = (m: number) => padLeft + (m / sampleWindow) * plotW;
    const yFor = (pts: number) => padTop + plotH - (Math.max(0, pts) / computedYMax) * plotH;

    const pathSegments = samples.map((s, idx) => {
      const x = xFor(s.m).toFixed(1);
      const y = yFor(s.pts).toFixed(1);
      return `${idx === 0 ? 'M' : 'L'}${x},${y}`;
    });
    const dLine = pathSegments.join(' ');
    const baseY = (padTop + plotH).toFixed(1);
    const dArea = `${dLine} L${xFor(sampleWindow).toFixed(1)},${baseY} L${xFor(0).toFixed(1)},${baseY} Z`;

    const cps = buildPreviewCheckpoints(rule, sampleWindow).map((cp) => ({
      ...cp,
      cx: xFor(cp.minutes),
      cy: yFor(cp.points),
    }));

    const showGrace =
      (rule.curve.type === 'linear' || rule.curve.type === 'power') && rule.grace_minutes > 0;
    const gWidth = showGrace
      ? (Math.min(sampleWindow, rule.grace_minutes) / sampleWindow) * plotW
      : 0;

    return {
      linePath: dLine,
      areaPath: dArea,
      yMax: computedYMax,
      checkpoints: cps,
      graceWidth: gWidth,
    };
  }, [plotH, plotW, rule, sampleWindow]);

  const yBottom = padTop + plotH;
  const yMid = padTop + plotH / 2;

  return (
    <svg
      viewBox={`0 0 ${width} ${height}`}
      width="100%"
      role="img"
      aria-label={`Score decay curve over a ${sampleWindow} minute window`}
      style={{ display: 'block', height: 'auto', overflow: 'visible' }}
    >
      <defs>
        <linearGradient id={gradId} x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stopColor="var(--color-primary)" stopOpacity="0.28" />
          <stop offset="100%" stopColor="var(--color-primary)" stopOpacity="0.02" />
        </linearGradient>
      </defs>

      {/* Horizontal reference gridlines */}
      {[
        { y: padTop, label: String(yMax) },
        { y: yMid, label: String(Math.round(yMax / 2)) },
        { y: yBottom, label: '0' },
      ].map((grid) => (
        <g key={grid.y}>
          <line
            x1={padLeft}
            y1={grid.y}
            x2={width - padRight}
            y2={grid.y}
            stroke="var(--color-outline-variant)"
            strokeWidth="1"
            strokeDasharray={grid.y === yBottom ? undefined : '3 3'}
          />
          <text
            x={padLeft - 6}
            y={grid.y + 3.5}
            textAnchor="end"
            fontSize="10"
            fill="var(--color-on-surface-variant)"
            fontFamily="var(--font-mono)"
          >
            {grid.label}
          </text>
        </g>
      ))}

      {/* Grace period band */}
      {graceWidth > 0 && (
        <rect
          x={padLeft}
          y={padTop}
          width={graceWidth}
          height={plotH}
          fill="var(--color-primary)"
          fillOpacity="0.10"
          rx="2"
        />
      )}

      {/* Filled curve area & stroke */}
      <path d={areaPath} fill={`url(#${gradId})`} />
      <path
        d={linePath}
        fill="none"
        stroke="var(--color-primary)"
        strokeWidth="2.5"
        strokeLinecap="round"
        strokeLinejoin="round"
      />

      {/* Key checkpoint dots */}
      {checkpoints.map((cp) => (
        <circle
          key={cp.minutes}
          cx={cp.cx}
          cy={cp.cy}
          r="3.5"
          fill="var(--color-surface)"
          stroke="var(--color-primary)"
          strokeWidth="2"
        >
          <title>{`${cp.label}: ${cp.points} pts`}</title>
        </circle>
      ))}

      {/* X-axis tick labels */}
      {[
        { m: 0, label: '0m', anchor: 'start' as const },
        { m: 30, label: '30m', anchor: 'middle' as const },
        { m: 60, label: '60m', anchor: 'middle' as const },
        { m: sampleWindow, label: '90m End', anchor: 'end' as const },
      ].map((tick) => (
        <text
          key={tick.m}
          x={padLeft + (tick.m / sampleWindow) * plotW}
          y={height - 5}
          textAnchor={tick.anchor}
          fontSize="10"
          fill="var(--color-on-surface-variant)"
          fontFamily="var(--font-mono)"
        >
          {tick.label}
        </text>
      ))}
    </svg>
  );
};
