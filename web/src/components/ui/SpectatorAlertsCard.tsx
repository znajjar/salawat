import React, { useEffect, useMemo, useState } from 'react';
import { Bell, BellOff, BellRing, Download, Info, MapPinOff, Users } from 'lucide-react';
import type { PlatformInfo } from '../../lib/platform';
import {
  DEFAULT_ISHA_BEDTIME_ENABLED,
  MAX_REMINDER_MINUTES,
  MIN_REMINDER_MINUTES,
  REMINDER_PRESET_MINUTES,
  formatBedtimeLabel,
  getNotificationCapabilities,
  normalizeBedtimeHHMM,
  validateReminderMinutes,
  type BrowserNotificationPermission,
} from '../../lib/reminders';
import type {
  SpectatorAlertGroupDto,
  SpectatorAlertParticipantDto,
  UpdateSpectatorGroupAlertRequest,
} from '../../types/api';
import { IshaBedtimeSection } from './IshaBedtimeSection';
import { UserAvatar } from './UserAvatar';

export interface SpectatorAlertsCardProps {
  groups: SpectatorAlertGroupDto[];
  use24Hour: boolean;
  devicePushSubscribed: boolean;
  notificationPermission: BrowserNotificationPermission;
  platform: PlatformInfo;
  isSaving: boolean;
  isSendingTest: boolean;
  onUpdateGroup: (
    groupId: string,
    payload: UpdateSpectatorGroupAlertRequest
  ) => Promise<boolean>;
  onSendTest: (groupId?: string | null) => Promise<boolean>;
  onOpenInstallGuide: () => void;
}

interface SpectatorAlertGroupRowProps {
  group: SpectatorAlertGroupDto;
  use24Hour: boolean;
  disabled: boolean;
  isSaving: boolean;
  onUpdateGroup: (
    groupId: string,
    payload: UpdateSpectatorGroupAlertRequest
  ) => Promise<boolean>;
}

const SpectatorAlertGroupRow: React.FC<SpectatorAlertGroupRowProps> = ({
  group,
  use24Hour,
  disabled,
  isSaving,
  onUpdateGroup,
}) => {
  const [customText, setCustomText] = useState(String(group.minutes_before_end));
  const [inputError, setInputError] = useState<string | null>(null);

  useEffect(() => {
    setCustomText(String(group.minutes_before_end));
    setInputError(null);
  }, [group.minutes_before_end]);

  const parsedCustom = customText.trim() === '' ? NaN : Number.parseInt(customText, 10);
  const customDirty = Number.isInteger(parsedCustom) && parsedCustom !== group.minutes_before_end;

  const watchedCount = group.participants.filter((p) => p.watched).length;
  const totalCount = group.participants.length;
  const ishaBedtimeEnabled =
    typeof group.isha_bedtime_enabled === 'boolean'
      ? group.isha_bedtime_enabled
      : DEFAULT_ISHA_BEDTIME_ENABLED;
  const ishaBedtime = normalizeBedtimeHHMM(group.isha_bedtime);
  const ishaBedtimeLabel = formatBedtimeLabel(ishaBedtime, use24Hour);
  const participantSummary =
    totalCount === 0
      ? 'No competing participants yet'
      : watchedCount === totalCount
        ? `Watching all ${totalCount} ${totalCount === 1 ? 'participant' : 'participants'}`
        : watchedCount === 0
          ? 'All participants muted'
          : `Watching ${watchedCount} of ${totalCount} participants`;

  const handleApplyCustom = async (e: React.FormEvent) => {
    e.preventDefault();
    if (customText.trim() === '') {
      setInputError(
        `Enter a value between ${MIN_REMINDER_MINUTES} and ${MAX_REMINDER_MINUTES} minutes.`
      );
      return;
    }
    const err = validateReminderMinutes(parsedCustom);
    if (err) {
      setInputError(err);
      return;
    }
    setInputError(null);
    await onUpdateGroup(group.group_id, { minutes_before_end: parsedCustom });
  };

  const handleToggleParticipant = (participant: SpectatorAlertParticipantDto) => {
    const nextMutedIds = group.participants
      .filter((item) =>
        item.user_id === participant.user_id ? participant.watched : !item.watched
      )
      .map((item) => item.user_id);
    void onUpdateGroup(group.group_id, { muted_participant_ids: nextMutedIds });
  };

  return (
    <div className="spectator-alert-group">
      <div className="reminder-switch-row">
        <div className="reminder-switch-copy">
          <span className="reminder-switch-title truncate">{group.group_name}</span>
          <span className="field-hint">
            {group.enabled
              ? `${group.minutes_before_end} min before end${
                  ishaBedtimeEnabled ? ` · Isha ${ishaBedtimeLabel}` : ''
                } · ${participantSummary}`
              : `Off · ${totalCount} ${totalCount === 1 ? 'participant' : 'participants'}`}
          </span>
        </div>
        <button
          type="button"
          role="switch"
          aria-checked={group.enabled}
          aria-label={`Enable participant prayer alerts for ${group.group_name}`}
          className={`ios-switch ${group.enabled ? 'ios-switch-on' : ''}`}
          disabled={disabled}
          onClick={() => void onUpdateGroup(group.group_id, { enabled: !group.enabled })}
        >
          <span className="ios-switch-thumb" />
        </button>
      </div>

      {group.enabled && (
        <div className="spectator-alert-group-body">
          {/* Per-group lead time presets + custom input */}
          <div className="field" style={{ gap: 8 }}>
            <span className="field-label">Alert before prayer window ends</span>
            <div
              className="chip-row"
              role="group"
              aria-label={`Alert lead time presets for ${group.group_name}`}
            >
              {REMINDER_PRESET_MINUTES.map((preset) => {
                const selected = group.minutes_before_end === preset;
                return (
                  <button
                    key={preset}
                    type="button"
                    className={`chip ss-tabular ${selected ? 'chip-selected' : ''}`}
                    aria-pressed={selected}
                    disabled={isSaving}
                    onClick={() =>
                      void onUpdateGroup(group.group_id, { minutes_before_end: preset })
                    }
                  >
                    {preset}m
                  </button>
                );
              })}
            </div>

            <form className="reminder-custom-row" onSubmit={(e) => void handleApplyCustom(e)}>
              <div className="reminder-custom-input-wrap">
                <input
                  type="text"
                  inputMode="numeric"
                  className="input ss-tabular"
                  aria-label={`Custom alert minutes for ${group.group_name}`}
                  value={customText}
                  onChange={(e) => {
                    const cleaned = e.target.value.replace(/[^\d]/g, '').slice(0, 3);
                    setCustomText(cleaned);
                    setInputError(null);
                  }}
                  placeholder="15"
                  disabled={isSaving}
                />
                <span className="reminder-custom-unit">min before end</span>
              </div>
              <button
                type="submit"
                className="btn btn-primary btn-sm"
                disabled={isSaving || !customDirty}
              >
                Save
              </button>
            </form>

            {inputError && (
              <span className="field-hint text-error" role="alert">
                {inputError}
              </span>
            )}
          </div>

          <hr className="ss-divider" />

          {/* Per-group Isha Bedtime */}
          <IshaBedtimeSection
            enabled={ishaBedtimeEnabled}
            bedtime={ishaBedtime}
            minutesBeforeEnd={group.minutes_before_end}
            use24Hour={use24Hour}
            isSaving={isSaving}
            scopeLabel={group.group_name}
            onToggle={(nextEnabled) =>
              onUpdateGroup(group.group_id, { isha_bedtime_enabled: nextEnabled })
            }
            onChangeBedtime={(nextBedtime) =>
              onUpdateGroup(group.group_id, { isha_bedtime: nextBedtime })
            }
          />

          <hr className="ss-divider" />

          {/* Per-participant mute/unmute switches */}
          <div className="field" style={{ gap: 6 }}>
            <span className="field-label" style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
              <Users size={14} aria-hidden="true" />
              Watched Participants
            </span>

            {group.participants.length === 0 ? (
              <span className="field-hint">
                No competing participants in this group yet. New members are watched automatically.
              </span>
            ) : (
              <div className="spectator-alert-participants">
                {group.participants.map((p) => (
                  <div key={p.user_id} className="spectator-alert-participant-row">
                    <div className="spectator-alert-participant-info">
                      <UserAvatar
                        displayName={p.display_name}
                        avatarUrl={p.avatar_url}
                        size={32}
                      />
                      <div className="spectator-alert-participant-text">
                        <span className="spectator-alert-participant-name truncate">
                          {p.display_name}
                        </span>
                        {p.location_configured ? (
                          <span className="field-hint truncate">
                            {p.timezone || group.group_timezone}
                          </span>
                        ) : (
                          <span className="spectator-alert-no-loc">
                            <MapPinOff size={11} aria-hidden="true" />
                            Location not set yet
                          </span>
                        )}
                      </div>
                    </div>
                    <button
                      type="button"
                      role="switch"
                      aria-checked={p.watched}
                      aria-label={`Alert me for ${p.display_name} in ${group.group_name}`}
                      className={`ios-switch ios-switch-compact ${p.watched ? 'ios-switch-on' : ''}`}
                      disabled={isSaving}
                      onClick={() => handleToggleParticipant(p)}
                    >
                      <span className="ios-switch-thumb" />
                    </button>
                  </div>
                ))}
              </div>
            )}
          </div>
        </div>
      )}
    </div>
  );
};

export const SpectatorAlertsCard: React.FC<SpectatorAlertsCardProps> = ({
  groups,
  use24Hour,
  devicePushSubscribed,
  notificationPermission,
  platform,
  isSaving,
  isSendingTest,
  onUpdateGroup,
  onSendTest,
  onOpenInstallGuide,
}) => {
  const capabilities = useMemo(
    () => getNotificationCapabilities(platform, { permission: notificationPermission }),
    [notificationPermission, platform]
  );

  const enabledGroups = useMemo(() => groups.filter((g) => g.enabled), [groups]);
  const anyEnabled = enabledGroups.length > 0;

  const statusBadge = useMemo(() => {
    if (anyEnabled && devicePushSubscribed) {
      return { label: 'Active · Push', className: 'badge badge-primary' };
    }
    if (anyEnabled && notificationPermission === 'granted') {
      return { label: 'Active', className: 'badge badge-secondary' };
    }
    if (notificationPermission === 'denied') {
      return { label: 'Blocked', className: 'badge badge-secondary' };
    }
    return { label: 'Off', className: 'badge badge-secondary' };
  }, [anyEnabled, devicePushSubscribed, notificationPermission]);

  if (groups.length === 0) {
    return null;
  }

  const toggleDisabled =
    isSaving || capabilities.needsIOSHomeScreenInstall || !capabilities.notificationSupported;
  const needsDevicePushActivation =
    anyEnabled &&
    !devicePushSubscribed &&
    capabilities.pushSupported &&
    notificationPermission !== 'denied';

  return (
    <section className="card settings-card-stack">
      <div className="reminder-card-header">
        <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
          {anyEnabled ? (
            <Bell size={18} className="text-primary" aria-hidden="true" />
          ) : (
            <BellOff size={18} className="text-muted" aria-hidden="true" />
          )}
          <h2 className="ss-section-title">Participant Prayer Alerts</h2>
        </div>
        <span className={statusBadge.className} style={{ fontSize: 12 }}>
          {statusBadge.label}
        </span>
      </div>

      <p className="field-hint" style={{ margin: 0, lineHeight: 1.45 }}>
        Get alerted when a watched participant hasn&apos;t logged a prayer before its window ends.
        Multiple unlogged participants with the same prayer time are combined into one notification.
      </p>

      {/* Platform / permission guidance banners */}
      {capabilities.needsIOSHomeScreenInstall && (
        <div className="reminder-callout">
          <div className="reminder-callout-text">
            <Info size={16} className="text-primary" style={{ flexShrink: 0, marginTop: 2 }} />
            <span>
              On {platform.isIPad ? 'iPad' : 'iPhone'}, install Salawat to your Home Screen first to
              receive background participant prayer alerts.
            </span>
          </div>
          <button
            type="button"
            className="btn btn-tonal btn-sm"
            onClick={onOpenInstallGuide}
          >
            <Download size={15} />
            View Install Steps
          </button>
        </div>
      )}

      {!capabilities.needsIOSHomeScreenInstall && !capabilities.isSecureContext && (
        <p className="field-hint text-error" style={{ margin: 0 }}>
          Browser notifications require a secure HTTPS connection (or localhost).
        </p>
      )}

      {!capabilities.needsIOSHomeScreenInstall &&
        capabilities.isSecureContext &&
        notificationPermission === 'denied' && (
          <p className="field-hint text-error" role="alert" style={{ margin: 0 }}>
            Notifications are currently blocked for Salawat. Re-enable them in your browser or device
            notification settings, then turn alerts on again.
          </p>
        )}

      {needsDevicePushActivation && (
        <div className="reminder-callout">
          <div className="reminder-callout-text">
            <Info size={16} className="text-primary" style={{ flexShrink: 0, marginTop: 2 }} />
            <span>
              Participant alerts are turned on for your account, but push isn&apos;t connected on
              this browser yet.
            </span>
          </div>
          <button
            type="button"
            className="btn btn-tonal btn-sm"
            disabled={isSaving}
            onClick={() =>
              void onUpdateGroup(enabledGroups[0].group_id, { enabled: true })
            }
          >
            <BellRing size={15} />
            Enable Push on This Device
          </button>
        </div>
      )}

      <div className="spectator-alert-groups-list">
        {groups.map((group) => (
          <SpectatorAlertGroupRow
            key={group.group_id}
            group={group}
            use24Hour={use24Hour}
            disabled={toggleDisabled}
            isSaving={isSaving}
            onUpdateGroup={onUpdateGroup}
          />
        ))}
      </div>

      {anyEnabled && (
        <button
          type="button"
          className="btn btn-secondary btn-full"
          disabled={isSendingTest || isSaving}
          onClick={() => void onSendTest(enabledGroups[0]?.group_id ?? null)}
        >
          <BellRing size={17} />
          {isSendingTest ? 'Sending Test...' : 'Send Test Alert'}
        </button>
      )}
    </section>
  );
};
