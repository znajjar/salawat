import React, { useEffect, useId, useMemo, useState } from 'react';
import {
  ArrowLeft,
  ChevronDown,
  Copy,
  Eye,
  Flame,
  LogOut,
  Plus,
  Share2,
  ShieldCheck,
  Trash2,
  UserCheck,
  UserMinus,
  UserPlus,
  Users,
} from 'lucide-react';
import {
  SegmentedControl,
  SheetModal,
  SpectatorAlertsCard,
  TimezonePickerField,
  UserAvatar,
} from '../components/ui';
import { buildLeaveConfirmationCopy, canChangeMemberRole, canKickMember } from '../lib/groupActions';
import { copyToClipboard, shareOrCopy } from '../lib/platform';
import {
  formatMemberRoleLabel,
  getRoleBadgeClass,
  isSpectatorRole,
  partitionGroupMembers,
  resolveSpectatorAlertGroupForActiveGroup,
} from '../lib/spectatorMode';
import {
  CURVE_KINDS,
  CURVE_KIND_LABELS,
  MAX_DAY_COMPLETION_BONUS,
  MAX_STREAK_MULTIPLIER_START_PCT,
  MAX_STREAK_MULTIPLIER_STEP_PCT,
  MIN_STREAK_MULTIPLIER_START_PCT,
  applyMultiplierPoints,
  buildPreviewCheckpoints,
  buildWeeklyMultiplierCurve,
  defaultStepsForRule,
  formatCurveLabel,
  formatMultiplierPct,
  formatScoringPreviewLine,
  getCurveKind,
  getRuleForPrayer,
  normalizeScoringConfig,
  previewPoints,
  setRuleForPrayer,
  type CurveKind,
} from '../lib/scoring';
import { useApp } from '../state/AppContext';
import {
  PRAYER_LABELS,
  PRAYER_NAMES,
  type AssignableGroupRole,
  type DecayCurve,
  type GroupMemberDto,
  type GroupScoringConfig,
  type PrayerName,
  type PrayerScoringRule,
} from '../types/api';
import './SocialSettings.css';

type GroupSettingsSection = 'group' | 'admin';

interface SectionDef {
  id: GroupSettingsSection;
  label: string;
  subtitle: string;
  Icon: React.ComponentType<{ size?: number }>;
}

const ADMIN_SECTIONS: readonly SectionDef[] = [
  { id: 'group', label: 'Group', subtitle: 'Members, spectators & leave', Icon: Users },
  { id: 'admin', label: 'Admin', subtitle: 'Invites, scoring & details', Icon: ShieldCheck },
];

const INVITE_ROLE_OPTIONS: ReadonlyArray<{ value: AssignableGroupRole; label: string }> = [
  { value: 'member', label: 'Member (Competing)' },
  { value: 'spectator', label: 'Spectator (View-Only)' },
];

function validateScoringConfig(config: GroupScoringConfig): string | null {
  if (!Number.isInteger(config.late_points) || config.late_points < 0) {
    return 'Late points must be a whole number of 0 or more.';
  }
  if (
    !Number.isInteger(config.day_completion_bonus) ||
    config.day_completion_bonus < 0 ||
    config.day_completion_bonus > MAX_DAY_COMPLETION_BONUS
  ) {
    return `Full-day completion bonus must be a whole number between 0 and ${MAX_DAY_COMPLETION_BONUS.toLocaleString()}.`;
  }
  if (
    !Number.isInteger(config.streak_multiplier_start_pct) ||
    config.streak_multiplier_start_pct < MIN_STREAK_MULTIPLIER_START_PCT ||
    config.streak_multiplier_start_pct > MAX_STREAK_MULTIPLIER_START_PCT
  ) {
    return 'Day 2 multiplier must be between 1.0× and 10.0×.';
  }
  if (
    !Number.isInteger(config.streak_multiplier_step_pct) ||
    config.streak_multiplier_step_pct < 0 ||
    config.streak_multiplier_step_pct > MAX_STREAK_MULTIPLIER_STEP_PCT
  ) {
    return 'Daily multiplier step must be between 0.0× and 5.0×.';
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

export interface GroupSettingsViewProps {
  onBack: () => void;
}

export const GroupSettingsView: React.FC<GroupSettingsViewProps> = ({ onBack }) => {
  const {
    activeGroup,
    currentUser,
    latestInvite,
    isLoading,
    resolvedTimeFormat,
    platform,
    devicePushSubscribed,
    notificationPermission,
    spectatorAlertGroups,
    savingSpectatorAlerts,
    sendingTestSpectatorAlert,
    generateInvite,
    saveGroupDetails,
    saveScoringConfig,
    leaveGroup,
    kickMember,
    updateMemberRole,
    refreshSpectatorAlertSettings,
    updateSpectatorGroupAlert,
    sendTestSpectatorAlert,
    openInstallGuide,
    showToast,
  } = useApp();

  const isAdmin = activeGroup?.my_role === 'admin';
  const isSpectator = isSpectatorRole(activeGroup?.my_role);
  const [selectedSection, setSelectedSection] = useState<GroupSettingsSection>('group');
  const activeSection: GroupSettingsSection = isAdmin ? selectedSection : 'group';

  const [selectedPrayer, setSelectedPrayer] = useState<PrayerName>('fajr');
  const [inviteRole, setInviteRole] = useState<AssignableGroupRole>('member');

  // --- Admin Group Details draft (Name + Timezone only) ---
  const [groupName, setGroupName] = useState('');
  const [groupTz, setGroupTz] = useState('');
  const [groupDetailsError, setGroupDetailsError] = useState<string | null>(null);

  // --- Admin Scoring draft ---
  const normalizedServerScoring = useMemo(
    () => (activeGroup ? normalizeScoringConfig(activeGroup.scoring_config) : null),
    [activeGroup]
  );
  const [scoringDraft, setScoringDraft] = useState<GroupScoringConfig | null>(null);
  const [scoringError, setScoringError] = useState<string | null>(null);
  const [exponentInputError, setExponentInputError] = useState<string | null>(null);
  const [streakInputError, setStreakInputError] = useState<string | null>(null);
  const [scoringResetVersion, setScoringResetVersion] = useState(0);

  // --- Leave Group, Role Change & Kick Member confirmation modals ---
  const [leaveConfirmOpen, setLeaveConfirmOpen] = useState(false);
  const [kickTarget, setKickTarget] = useState<GroupMemberDto | null>(null);
  const [roleChangeTarget, setRoleChangeTarget] = useState<{
    member: GroupMemberDto;
    nextRole: AssignableGroupRole;
  } | null>(null);

  // Sync admin group details draft when active group changes
  useEffect(() => {
    if (!activeGroup) return;
    setGroupName(activeGroup.name);
    setGroupTz(activeGroup.timezone);
    setGroupDetailsError(null);
  }, [activeGroup?.id, activeGroup?.name, activeGroup?.timezone]);

  // Sync scoring draft when group or server scoring_config changes
  useEffect(() => {
    if (!normalizedServerScoring) return;
    setScoringDraft(normalizedServerScoring);
    setScoringError(null);
    setExponentInputError(null);
    setStreakInputError(null);
    setScoringResetVersion((v) => v + 1);
  }, [activeGroup?.id, normalizedServerScoring]);

  // Reset selected section & invite role if switching groups
  useEffect(() => {
    setSelectedSection('group');
    setInviteRole('member');
    setRoleChangeTarget(null);
    setKickTarget(null);
  }, [activeGroup?.id]);

  // Refresh spectator alert settings when opening Group Settings as a spectator
  useEffect(() => {
    if (isSpectator && activeGroup?.id) {
      void refreshSpectatorAlertSettings();
    }
  }, [activeGroup?.id, isSpectator, refreshSpectatorAlertSettings]);

  const activeSpectatorAlertGroup = useMemo(
    () => resolveSpectatorAlertGroupForActiveGroup(activeGroup, spectatorAlertGroups),
    [activeGroup, spectatorAlertGroups]
  );

  const hasScoringChanges = useMemo(() => {
    if (!normalizedServerScoring || !scoringDraft) return false;
    return (
      Boolean(exponentInputError || streakInputError) ||
      JSON.stringify(scoringDraft) !== JSON.stringify(normalizedServerScoring)
    );
  }, [exponentInputError, normalizedServerScoring, scoringDraft, streakInputError]);

  if (!activeGroup || !normalizedServerScoring) return null;

  const effectiveScoring = scoringDraft ?? normalizedServerScoring;

  const handleSaveGroupDetails = async () => {
    if (!groupName.trim()) {
      setGroupDetailsError('Group name cannot be empty.');
      return;
    }
    if (!groupTz.trim()) {
      setGroupDetailsError('Please choose an IANA timezone.');
      return;
    }
    setGroupDetailsError(null);
    await saveGroupDetails({
      name: groupName.trim(),
      timezone: groupTz.trim(),
    });
  };

  const handleSaveScoring = async () => {
    if (exponentInputError) {
      setScoringError(exponentInputError);
      return;
    }
    if (streakInputError) {
      setScoringError(streakInputError);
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
    const isSpectatorInvite = latestInvite.role === 'spectator';
    const result = await shareOrCopy({
      title: isSpectatorInvite
        ? `Watch "${activeGroup.name}" on Salawat`
        : `Join "${activeGroup.name}" on Salawat`,
      text: isSpectatorInvite
        ? `Watch our Salawat group "${activeGroup.name}" as a spectator!\nInvite code: ${latestInvite.code}`
        : `Join our Salawat group "${activeGroup.name}"!\nInvite code: ${latestInvite.code}`,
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

  const { competing: competingMembers, spectators: spectatorMembers } = partitionGroupMembers(
    activeGroup.members
  );

  const readOnlyScoringInner = (
    <>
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
        rule={getRuleForPrayer(normalizedServerScoring, selectedPrayer)}
        latePoints={normalizedServerScoring.late_points}
      />

      <hr className="ss-divider" />

      <ReadOnlyStreakScoringSummary
        dayCompletionBonus={normalizedServerScoring.day_completion_bonus}
        startPct={normalizedServerScoring.streak_multiplier_start_pct}
        stepPct={normalizedServerScoring.streak_multiplier_step_pct}
      />
    </>
  );

  const groupSectionContent = (
    <>
      {/* 0. Spectator Participant Prayer Alerts (spectators only) */}
      {isSpectator && activeSpectatorAlertGroup && (
        <SpectatorAlertsCard
          group={activeSpectatorAlertGroup}
          use24Hour={resolvedTimeFormat === '24h'}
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

      {/* 1. Competing Members List */}
      <section className="card settings-card-stack">
        <h2 className="ss-section-title">Competing Members ({competingMembers.length})</h2>
        {competingMembers.length === 0 ? (
          <p className="field-hint" style={{ margin: 0 }}>
            No competing members yet.
          </p>
        ) : (
          <div className="member-list">
            {competingMembers.map((member) => {
              const isMe = member.user_id === currentUser?.id;
              const kickable = canKickMember(activeGroup, currentUser?.id, member);
              const roleToggleable = canChangeMemberRole(
                activeGroup.my_role,
                member,
                currentUser?.id
              );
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
                        {member.email && (
                          <>
                            <span>{member.email}</span>
                            <span aria-hidden="true">•</span>
                          </>
                        )}
                        <span className="font-mono">
                          {member.timezone || 'Location not set'}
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
                      {formatMemberRoleLabel(member.role, { detailedAdmin: true })}
                    </span>
                    {roleToggleable && (
                      <button
                        type="button"
                        className="btn btn-secondary btn-sm"
                        style={{ minHeight: 34, padding: '0 10px', fontSize: 12.5 }}
                        disabled={isLoading}
                        aria-label={`Make ${member.display_name} a Spectator`}
                        onClick={() =>
                          setRoleChangeTarget({ member, nextRole: 'spectator' })
                        }
                      >
                        <Eye size={14} />
                        Make Spectator
                      </button>
                    )}
                    {kickable && (
                      <button
                        type="button"
                        className="btn btn-danger-ghost btn-sm"
                        style={{ minHeight: 34, padding: '0 10px', fontSize: 13 }}
                        disabled={isLoading}
                        aria-label={`Remove ${member.display_name}`}
                        onClick={() => setKickTarget(member)}
                      >
                        <UserMinus size={14} />
                        Remove
                      </button>
                    )}
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </section>

      {/* 2. Spectators List */}
      {(spectatorMembers.length > 0 || isAdmin) && (
        <section className="card settings-card-stack">
          <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
            <Eye size={18} style={{ color: 'var(--spectator-fg)' }} aria-hidden="true" />
            <h2 className="ss-section-title">Spectators ({spectatorMembers.length})</h2>
          </div>
          <p className="field-hint" style={{ margin: 0 }}>
            View-only — can follow daily prayer progress and the monthly leaderboard without
            competing.
          </p>

          {spectatorMembers.length === 0 ? (
            <p className="field-hint" style={{ margin: 0 }}>
              No spectators yet. Generate a Spectator invite in the Admin tab to invite parents or
              family.
            </p>
          ) : (
            <div className="member-list">
              {spectatorMembers.map((member) => {
                const isMe = member.user_id === currentUser?.id;
                const kickable = canKickMember(activeGroup, currentUser?.id, member);
                const roleToggleable = canChangeMemberRole(
                  activeGroup.my_role,
                  member,
                  currentUser?.id
                );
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
                          {member.email && (
                            <>
                              <span>{member.email}</span>
                              <span aria-hidden="true">•</span>
                            </>
                          )}
                          <span>Viewing only</span>
                        </div>
                      </div>
                    </div>

                    <div className="member-row-actions">
                      <span
                        className="badge badge-spectator"
                        style={{ fontSize: 12, padding: '3px 8px' }}
                      >
                        <Eye size={12} aria-hidden="true" />
                        Spectator
                      </span>
                      {roleToggleable && (
                        <button
                          type="button"
                          className="btn btn-secondary btn-sm"
                          style={{ minHeight: 34, padding: '0 10px', fontSize: 12.5 }}
                          disabled={isLoading}
                          aria-label={`Make ${member.display_name} a Participant`}
                          onClick={() =>
                            setRoleChangeTarget({ member, nextRole: 'member' })
                          }
                        >
                          <UserCheck size={14} />
                          Make Participant
                        </button>
                      )}
                      {kickable && (
                        <button
                          type="button"
                          className="btn btn-danger-ghost btn-sm"
                          style={{ minHeight: 34, padding: '0 10px', fontSize: 13 }}
                          disabled={isLoading}
                          aria-label={`Remove ${member.display_name}`}
                          onClick={() => setKickTarget(member)}
                        >
                          <UserMinus size={14} />
                          Remove
                        </button>
                      )}
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </section>
      )}

      {/* 3. Read-only Scoring Rules (collapsed by default for spectators to keep UI calm) */}
      {!isAdmin &&
        (isSpectator ? (
          <details className="card gs-scoring-details">
            <summary className="gs-scoring-summary">
              <span>How Group Scoring Works</span>
              <ChevronDown size={17} className="gs-scoring-chevron" aria-hidden="true" />
            </summary>
            <div className="gs-scoring-body">{readOnlyScoringInner}</div>
          </details>
        ) : (
          <section className="card settings-card-stack">
            <h2 className="ss-section-title">Scoring Rules</h2>
            {readOnlyScoringInner}
          </section>
        ))}

      {/* 4. Leave Group */}
      <button
        type="button"
        className="btn btn-danger-outline btn-full"
        onClick={() => setLeaveConfirmOpen(true)}
        disabled={isLoading}
      >
        <LogOut size={17} />
        Leave Group
      </button>
    </>
  );

  const adminSectionContent = (
    <>
      {/* 1. Invite Members / Spectators */}
      <section className="card settings-card-stack">
        <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
          {inviteRole === 'spectator' ? (
            <Eye size={18} style={{ color: 'var(--spectator-fg)' }} aria-hidden="true" />
          ) : (
            <UserPlus size={18} className="text-primary" aria-hidden="true" />
          )}
          <h2 className="ss-section-title">Invite to Group</h2>
        </div>

        <SegmentedControl
          options={INVITE_ROLE_OPTIONS}
          value={inviteRole}
          onChange={setInviteRole}
          ariaLabel="Invite role"
        />

        <p className="field-hint" style={{ margin: 0 }}>
          {inviteRole === 'spectator'
            ? `Spectators (such as parents) can view "${activeGroup.name}" in a simplified read-only mode without logging prayers.`
            : `Competing members log daily prayers and appear on "${activeGroup.name}"'s monthly leaderboard.`}
        </p>

        <button
          type="button"
          className="btn btn-primary btn-full"
          onClick={() => void generateInvite({ role: inviteRole })}
          disabled={isLoading}
        >
          {inviteRole === 'spectator' ? 'Generate Spectator Invite' : 'Generate Member Invite'}
        </button>

        {latestInvite && (() => {
          const isSpectatorInvite = latestInvite.role === 'spectator';
          return (
            <div className="invite-box">
              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                  flexWrap: 'wrap',
                  gap: 8,
                }}
              >
                <span
                  className={`badge ${isSpectatorInvite ? 'badge-spectator' : 'badge-primary'}`}
                  style={{ fontSize: 12 }}
                >
                  {isSpectatorInvite ? <Eye size={12} aria-hidden="true" /> : null}
                  {isSpectatorInvite ? 'Spectator Invite' : 'Member Invite'}
                </span>
                {(latestInvite.expires_at || latestInvite.max_uses != null) && (
                  <span className="field-hint">
                    {[
                      latestInvite.expires_at
                        ? `Expires ${formatExpiry(latestInvite.expires_at)}`
                        : null,
                      latestInvite.max_uses != null ? `Max ${latestInvite.max_uses} uses` : null,
                    ]
                      .filter(Boolean)
                      .join(' · ')}
                  </span>
                )}
              </div>

              <div>
                <span className="field-label" style={{ display: 'block' }}>
                  Invite Code
                </span>
                <span className="invite-code-display">{latestInvite.code}</span>
              </div>

              <hr className="ss-divider" />

              <div className="invite-link-line">
                <strong>Web Link:</strong> <span className="font-mono">{latestInvite.web_link}</span>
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
          );
        })()}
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
                  setScoringDraft(normalizedServerScoring);
                  setScoringError(null);
                  setExponentInputError(null);
                  setStreakInputError(null);
                  setScoringResetVersion((v) => v + 1);
                }}
              >
                Discard
              </button>
            </div>
          )}
        </div>

        <p className="field-hint" style={{ margin: 0 }}>
          Scores are calculated dynamically from each member&apos;s personal prayer logs.
        </p>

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
          key={`${activeGroup.id}-${scoringResetVersion}`}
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

        <hr className="ss-divider" />

        <StreakScoringEditor
          resetVersion={scoringResetVersion}
          dayCompletionBonus={effectiveScoring.day_completion_bonus}
          startPct={effectiveScoring.streak_multiplier_start_pct}
          stepPct={effectiveScoring.streak_multiplier_step_pct}
          onBonusChange={(day_completion_bonus) => {
            setScoringDraft({ ...effectiveScoring, day_completion_bonus });
            setScoringError(null);
          }}
          onStartPctChange={(streak_multiplier_start_pct) => {
            setScoringDraft({ ...effectiveScoring, streak_multiplier_start_pct });
            setScoringError(null);
          }}
          onStepPctChange={(streak_multiplier_step_pct) => {
            setScoringDraft({ ...effectiveScoring, streak_multiplier_step_pct });
            setScoringError(null);
          }}
          onErrorChange={setStreakInputError}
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

      {/* 3. Group Name & Leaderboard Timezone */}
      <section className="card settings-card-stack">
        <h2 className="ss-section-title">Group Details</h2>
        <p className="field-hint" style={{ margin: 0 }}>
          The group timezone determines monthly leaderboard cutoffs. Each member&apos;s own prayer
          times come from their personal App Settings.
        </p>

        <label className="field">
          <span className="field-label">Group Name</span>
          <input
            type="text"
            className="input"
            value={groupName}
            onChange={(e) => {
              setGroupName(e.target.value);
              setGroupDetailsError(null);
            }}
            placeholder="Family Salawat"
          />
        </label>

        <TimezonePickerField
          label="Leaderboard Timezone (IANA)"
          timezone={groupTz}
          onTimezoneChange={(v) => {
            setGroupTz(v);
            setGroupDetailsError(null);
          }}
        />

        {groupDetailsError && (
          <p className="field-hint text-error" role="alert" style={{ margin: 0 }}>
            {groupDetailsError}
          </p>
        )}

        <button
          type="button"
          className="btn btn-secondary btn-full"
          onClick={() => void handleSaveGroupDetails()}
          disabled={isLoading}
        >
          Save Group Details
        </button>
      </section>
    </>
  );

  return (
    <div className="ss-screen">
      {/* Sub-view Back Bar + Header */}
      <div className="gs-back-row">
        <button
          type="button"
          className="btn btn-ghost btn-sm"
          onClick={onBack}
          style={{ paddingLeft: 4 }}
        >
          <ArrowLeft size={17} />
          Back to Leaderboard
        </button>
      </div>

      <header className="ss-header">
        <div style={{ minWidth: 0 }}>
          <h1 className="ss-title">Group Settings</h1>
          <p className="ss-subtitle truncate">{activeGroup.name}</p>
        </div>
        <span className={`badge ${getRoleBadgeClass(activeGroup.my_role)}`}>
          {isSpectator && <Eye size={13} aria-hidden="true" />}
          {formatMemberRoleLabel(activeGroup.my_role)}
        </span>
      </header>

      {/* Admin: Group + Admin sections (Segmented <900px, Split-pane >=900px) */}
      {isAdmin ? (
        <>
          <div className="settings-compact-nav">
            <SegmentedControl
              options={ADMIN_SECTIONS.map((s) => ({ value: s.id, label: s.label }))}
              value={activeSection}
              onChange={setSelectedSection}
              ariaLabel="Group settings sections"
            />
          </div>

          <div className="settings-split">
            <nav className="card settings-split-nav" aria-label="Group settings sections">
              {ADMIN_SECTIONS.map(({ id, label, subtitle, Icon }) => {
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
              {activeSection === 'group' ? groupSectionContent : adminSectionContent}
            </div>
          </div>
        </>
      ) : (
        /* Non-admin: render Group content directly without a 1-tab bar */
        <div className="settings-split-pane">{groupSectionContent}</div>
      )}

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

      {/* Confirm Remove Member / Spectator Modal */}
      <SheetModal
        open={kickTarget !== null}
        onClose={() => {
          if (!isLoading) setKickTarget(null);
        }}
        title={kickTarget ? `Remove ${kickTarget.display_name}?` : 'Remove Member'}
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
              {kickTarget?.role === 'spectator' ? 'Remove Spectator' : 'Remove Member'}
            </button>
          </>
        }
      >
        {kickTarget && (
          <p style={{ margin: 0, fontSize: 15, lineHeight: 1.5 }}>
            {kickTarget.role === 'spectator' ? (
              <>
                <strong>{kickTarget.display_name}</strong> will no longer be able to view &ldquo;
                {activeGroup.name}&rdquo;. They will need a new invite link to watch again.
              </>
            ) : (
              <>
                <strong>{kickTarget.display_name}</strong> will be removed from &ldquo;
                {activeGroup.name}&rdquo; and its leaderboard. They will need a new invite link to
                rejoin.
              </>
            )}
          </p>
        )}
      </SheetModal>

      {/* Confirm Role Change Modal (Member <-> Spectator) */}
      <SheetModal
        open={roleChangeTarget !== null}
        onClose={() => {
          if (!isLoading) setRoleChangeTarget(null);
        }}
        title={
          roleChangeTarget
            ? roleChangeTarget.nextRole === 'spectator'
              ? `Make ${roleChangeTarget.member.display_name} a Spectator?`
              : `Make ${roleChangeTarget.member.display_name} a Participant?`
            : 'Change Member Role'
        }
        footer={
          <>
            <button
              type="button"
              className="btn btn-ghost"
              onClick={() => setRoleChangeTarget(null)}
              disabled={isLoading}
            >
              Cancel
            </button>
            <button
              type="button"
              className="btn btn-primary btn-pill"
              disabled={isLoading || !roleChangeTarget}
              onClick={async () => {
                if (!roleChangeTarget) return;
                const ok = await updateMemberRole(
                  activeGroup.id,
                  roleChangeTarget.member.user_id,
                  roleChangeTarget.nextRole,
                  roleChangeTarget.member.display_name
                );
                if (ok) setRoleChangeTarget(null);
              }}
            >
              {isLoading ? (
                <span className="spinner spinner-sm" />
              ) : roleChangeTarget?.nextRole === 'spectator' ? (
                <Eye size={16} />
              ) : (
                <UserCheck size={16} />
              )}
              {roleChangeTarget?.nextRole === 'spectator' ? 'Make Spectator' : 'Make Participant'}
            </button>
          </>
        }
      >
        {roleChangeTarget && (
          <p style={{ margin: 0, fontSize: 15, lineHeight: 1.5 }}>
            {roleChangeTarget.nextRole === 'spectator' ? (
              <>
                <strong>{roleChangeTarget.member.display_name}</strong> will be hidden from the
                monthly leaderboard and rankings, and will have view-only access to &ldquo;
                {activeGroup.name}&rdquo;. Their personal prayer logs will stay intact.
              </>
            ) : (
              <>
                <strong>{roleChangeTarget.member.display_name}</strong> will become an active
                participant in &ldquo;{activeGroup.name}&rdquo; and appear on the monthly
                leaderboard.
              </>
            )}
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

  const handleIntChange = (
    raw: string,
    setText: (s: string) => void,
    onCommit: (n: number) => void
  ) => {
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

      <path d={areaPath} fill={`url(#${gradId})`} />
      <path
        d={linePath}
        fill="none"
        stroke="var(--color-primary)"
        strokeWidth="2.5"
        strokeLinecap="round"
        strokeLinejoin="round"
      />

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

/* ================= STREAK BONUS & WEEKLY MULTIPLIER EDITOR ================= */

function formatPctAsInput(pct: number): string {
  const val = pct / 100;
  return pct % 10 === 0 ? val.toFixed(1) : val.toFixed(2);
}

interface StreakScoringEditorProps {
  resetVersion: number;
  dayCompletionBonus: number;
  startPct: number;
  stepPct: number;
  onBonusChange: (bonus: number) => void;
  onStartPctChange: (pct: number) => void;
  onStepPctChange: (pct: number) => void;
  onErrorChange: (error: string | null) => void;
}

const StreakScoringEditor: React.FC<StreakScoringEditorProps> = ({
  resetVersion,
  dayCompletionBonus,
  startPct,
  stepPct,
  onBonusChange,
  onStartPctChange,
  onStepPctChange,
  onErrorChange,
}) => {
  const [bonusText, setBonusText] = useState(String(dayCompletionBonus));
  const [startText, setStartText] = useState(formatPctAsInput(startPct));
  const [stepText, setStepText] = useState(formatPctAsInput(stepPct));
  const [startErr, setStartErr] = useState<string | null>(null);
  const [stepErr, setStepErr] = useState<string | null>(null);

  useEffect(() => {
    setBonusText(String(dayCompletionBonus));
    setStartText(formatPctAsInput(startPct));
    setStepText(formatPctAsInput(stepPct));
    setStartErr(null);
    setStepErr(null);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [resetVersion]);

  useEffect(() => {
    if (bonusText !== '' && Number.parseInt(bonusText, 10) !== dayCompletionBonus) {
      setBonusText(String(dayCompletionBonus));
    }
  }, [bonusText, dayCompletionBonus]);

  useEffect(() => {
    const parsed = Number.parseFloat(startText.replace(',', '.'));
    if (!Number.isFinite(parsed) || Math.round(parsed * 100) !== startPct) {
      setStartText(formatPctAsInput(startPct));
      setStartErr(null);
    }
  }, [startPct]); // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    const parsed = Number.parseFloat(stepText.replace(',', '.'));
    if (!Number.isFinite(parsed) || Math.round(parsed * 100) !== stepPct) {
      setStepText(formatPctAsInput(stepPct));
      setStepErr(null);
    }
  }, [stepPct]); // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    onErrorChange(startErr || stepErr);
  }, [onErrorChange, startErr, stepErr]);

  const curvePoints = useMemo(
    () => buildWeeklyMultiplierCurve(startPct, stepPct),
    [startPct, stepPct]
  );

  const monPts = applyMultiplierPoints(100, curvePoints[1].multiplierPct);
  const satPts = applyMultiplierPoints(100, curvePoints[6].multiplierPct);

  return (
    <div className="settings-card-stack">
      <div style={{ display: 'flex', alignItems: 'center', gap: 7 }}>
        <Flame size={16} className="text-primary" aria-hidden="true" />
        <h3 className="ss-section-title" style={{ fontSize: 15.5 }}>
          Streak Bonus &amp; Weekly Multiplier
        </h3>
      </div>

      <p className="field-hint" style={{ margin: 0 }}>
        Award a flat bonus when all 5 prayers are completed on time, and scale prayer points over
        the Sun–Sat week as continuous on-time days accumulate.
      </p>

      <div className="scoring-num-grid">
        <label className="field">
          <span className="field-label">Full-Day Bonus</span>
          <div className="input-wrap">
            <input
              type="text"
              inputMode="numeric"
              className="input input-with-unit ss-tabular"
              value={bonusText}
              onChange={(e) => {
                const cleaned = e.target.value.replace(/[^\d]/g, '');
                setBonusText(cleaned);
                if (cleaned !== '') {
                  const parsed = Number.parseInt(cleaned, 10);
                  if (!Number.isNaN(parsed) && parsed >= 0) {
                    onBonusChange(Math.min(MAX_DAY_COMPLETION_BONUS, parsed));
                  }
                }
              }}
              onBlur={() => setBonusText(String(dayCompletionBonus))}
            />
            <span className="input-unit" aria-hidden="true">
              pts
            </span>
          </div>
        </label>

        <label className="field">
          <span className="field-label">Day 2 Mult.</span>
          <div className="input-wrap">
            <input
              type="text"
              inputMode="decimal"
              className="input input-with-unit ss-tabular"
              value={startText}
              onChange={(e) => {
                const raw = e.target.value;
                setStartText(raw);
                const parsed = Number.parseFloat(raw.replace(',', '.'));
                const pct = Math.round(parsed * 100);
                if (
                  Number.isFinite(parsed) &&
                  pct >= MIN_STREAK_MULTIPLIER_START_PCT &&
                  pct <= MAX_STREAK_MULTIPLIER_START_PCT
                ) {
                  setStartErr(null);
                  onStartPctChange(pct);
                } else {
                  setStartErr('Day 2 multiplier must be between 1.0× and 10.0×.');
                }
              }}
              onBlur={() => {
                if (!startErr) setStartText(formatPctAsInput(startPct));
              }}
              placeholder="1.5"
            />
            <span className="input-unit" aria-hidden="true">
              ×
            </span>
          </div>
        </label>

        <label className="field">
          <span className="field-label">Daily Step</span>
          <div className="input-wrap">
            <input
              type="text"
              inputMode="decimal"
              className="input input-with-unit ss-tabular"
              value={stepText}
              onChange={(e) => {
                const raw = e.target.value;
                setStepText(raw);
                const parsed = Number.parseFloat(raw.replace(',', '.'));
                const pct = Math.round(parsed * 100);
                if (
                  Number.isFinite(parsed) &&
                  pct >= 0 &&
                  pct <= MAX_STREAK_MULTIPLIER_STEP_PCT
                ) {
                  setStepErr(null);
                  onStepPctChange(pct);
                } else {
                  setStepErr('Daily multiplier step must be between 0.0× and 5.0×.');
                }
              }}
              onBlur={() => {
                if (!stepErr) setStepText(formatPctAsInput(stepPct));
              }}
              placeholder="0.1"
            />
            <span className="input-unit" aria-hidden="true">
              +×
            </span>
          </div>
        </label>
      </div>

      {(startErr || stepErr) && (
        <p className="field-hint text-error" role="alert" style={{ margin: 0 }}>
          {startErr || stepErr}
        </p>
      )}

      <WeeklyMultiplierPreviewBox
        dayCompletionBonus={dayCompletionBonus}
        startPct={startPct}
        stepPct={stepPct}
        monPts={monPts}
        satPts={satPts}
      />

      <p className="field-hint" style={{ margin: 0 }}>
        Same-day late prayers hold the streak without bonus or advancing the multiplier. Set Day 2
        to 1.0× and Step to 0.0× to disable multipliers.
      </p>
    </div>
  );
};

interface ReadOnlyStreakScoringSummaryProps {
  dayCompletionBonus: number;
  startPct: number;
  stepPct: number;
}

const ReadOnlyStreakScoringSummary: React.FC<ReadOnlyStreakScoringSummaryProps> = ({
  dayCompletionBonus,
  startPct,
  stepPct,
}) => {
  const curvePoints = useMemo(
    () => buildWeeklyMultiplierCurve(startPct, stepPct),
    [startPct, stepPct]
  );
  const monPts = applyMultiplierPoints(100, curvePoints[1].multiplierPct);
  const satPts = applyMultiplierPoints(100, curvePoints[6].multiplierPct);

  return (
    <div className="settings-card-stack">
      <div style={{ display: 'flex', alignItems: 'center', gap: 7 }}>
        <Flame size={16} className="text-primary" aria-hidden="true" />
        <h3 className="ss-section-title" style={{ fontSize: 15.5 }}>
          Streak Bonus &amp; Weekly Multiplier
        </h3>
      </div>

      <div className="scoring-summary-grid streak-summary-3">
        <div className="scoring-summary-cell">
          <span className="lb-stat-label">Full-Day Bonus</span>
          <span className="ss-tabular" style={{ fontWeight: 700, fontSize: 15 }}>
            +{dayCompletionBonus.toLocaleString()} pts
          </span>
        </div>
        <div className="scoring-summary-cell">
          <span className="lb-stat-label">Day 2 Mult.</span>
          <span className="ss-tabular" style={{ fontWeight: 700, fontSize: 15 }}>
            {formatMultiplierPct(startPct)}
          </span>
        </div>
        <div className="scoring-summary-cell">
          <span className="lb-stat-label">Daily Step</span>
          <span className="ss-tabular" style={{ fontWeight: 700, fontSize: 15 }}>
            +{formatMultiplierPct(stepPct)}
          </span>
        </div>
      </div>

      <WeeklyMultiplierPreviewBox
        dayCompletionBonus={dayCompletionBonus}
        startPct={startPct}
        stepPct={stepPct}
        monPts={monPts}
        satPts={satPts}
      />
    </div>
  );
};

interface WeeklyMultiplierPreviewBoxProps {
  dayCompletionBonus: number;
  startPct: number;
  stepPct: number;
  monPts: number;
  satPts: number;
}

const WeeklyMultiplierPreviewBox: React.FC<WeeklyMultiplierPreviewBoxProps> = ({
  dayCompletionBonus,
  startPct,
  stepPct,
  monPts,
  satPts,
}) => {
  const gradId = useId();
  const points = useMemo(
    () => buildWeeklyMultiplierCurve(startPct, stepPct),
    [startPct, stepPct]
  );

  const width = 320;
  const height = 104;
  const padLeft = 36;
  const padRight = 14;
  const padTop = 12;
  const padBottom = 20;
  const plotW = width - padLeft - padRight;
  const plotH = height - padTop - padBottom;

  const { linePath, areaPath, coords, yMinPct, yMaxPct } = useMemo(() => {
    const peakPct = points.reduce((acc, p) => Math.max(acc, p.multiplierPct), 100);
    const minPct = 100;
    const maxPct = Math.max(150, Math.ceil((peakPct + 10) / 50) * 50);
    const span = Math.max(50, maxPct - minPct);

    const xFor = (idx: number) => padLeft + (idx / 6) * plotW;
    const yFor = (pct: number) => padTop + plotH - ((pct - minPct) / span) * plotH;

    const mapped = points.map((pt, idx) => ({
      ...pt,
      cx: xFor(idx),
      cy: yFor(pt.multiplierPct),
    }));

    const dLine = mapped
      .map((pt, idx) => `${idx === 0 ? 'M' : 'L'}${pt.cx.toFixed(1)},${pt.cy.toFixed(1)}`)
      .join(' ');
    const baseY = (padTop + plotH).toFixed(1);
    const dArea = `${dLine} L${mapped[mapped.length - 1].cx.toFixed(1)},${baseY} L${mapped[0].cx.toFixed(1)},${baseY} Z`;

    return {
      linePath: dLine,
      areaPath: dArea,
      coords: mapped,
      yMinPct: minPct,
      yMaxPct: maxPct,
    };
  }, [plotH, plotW, points]);

  const yBottom = padTop + plotH;

  return (
    <div className="scoring-chart-box">
      <div className="curve-preview-header">
        <span>Weekly Multiplier Curve</span>
        <span>Resets every Sunday</span>
      </div>

      <svg
        viewBox={`0 0 ${width} ${height}`}
        width="100%"
        role="img"
        aria-label="Weekly streak multiplier curve from Sunday to Saturday"
        style={{ display: 'block', height: 'auto', overflow: 'visible' }}
      >
        <defs>
          <linearGradient id={gradId} x1="0" y1="0" x2="0" y2="1">
            <stop offset="0%" stopColor="var(--color-secondary)" stopOpacity="0.30" />
            <stop offset="100%" stopColor="var(--color-secondary)" stopOpacity="0.02" />
          </linearGradient>
        </defs>

        {[
          { y: padTop, label: formatMultiplierPct(yMaxPct) },
          { y: yBottom, label: formatMultiplierPct(yMinPct) },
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

        <path d={areaPath} fill={`url(#${gradId})`} />
        <path
          d={linePath}
          fill="none"
          stroke="var(--color-secondary)"
          strokeWidth="2.5"
          strokeLinecap="round"
          strokeLinejoin="round"
        />

        {coords.map((pt) => (
          <g key={pt.weekday}>
            <circle
              cx={pt.cx}
              cy={pt.cy}
              r="3.6"
              fill="var(--color-surface)"
              stroke={pt.isBoosted ? 'var(--color-secondary)' : 'var(--color-outline)'}
              strokeWidth="2"
            >
              <title>{`${pt.weekday}: ${formatMultiplierPct(pt.multiplierPct)}`}</title>
            </circle>
            <text
              x={pt.cx}
              y={height - 4}
              textAnchor="middle"
              fontSize="9.5"
              fill="var(--color-on-surface-variant)"
              fontFamily="var(--font-mono)"
            >
              {pt.weekday}
            </text>
          </g>
        ))}
      </svg>

      <div className="curve-week-grid">
        {points.map((pt) => (
          <div
            key={pt.weekday}
            className={`curve-day-tile ${pt.isBoosted ? 'boosted' : ''}`.trim()}
          >
            <span className="curve-day-name">{pt.weekday}</span>
            <span className="curve-day-val ss-tabular">
              {formatMultiplierPct(pt.multiplierPct)}
            </span>
          </div>
        ))}
      </div>

      <span className="scoring-preview-text ss-tabular">
        100-pt prayer: Sun 100 → Mon {monPts} → Sat {satPts} pts · Full-day bonus: +
        {dayCompletionBonus.toLocaleString()} pts
      </span>
    </div>
  );
};
