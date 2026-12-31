import React, { useEffect, useMemo, useState } from 'react';
import { Bell, BellOff, BellRing, Download, Info } from 'lucide-react';
import type { PlatformInfo } from '../../lib/platform';
import {
  MAX_REMINDER_MINUTES,
  MIN_REMINDER_MINUTES,
  REMINDER_PRESET_MINUTES,
  getNotificationCapabilities,
  validateReminderMinutes,
  type BrowserNotificationPermission,
} from '../../lib/reminders';
import { IshaBedtimeSection } from './IshaBedtimeSection';

export interface ReminderSettingsCardProps {
  enabled: boolean;
  minutesBeforeEnd: number;
  ishaBedtimeEnabled: boolean;
  ishaBedtime: string;
  use24Hour: boolean;
  devicePushSubscribed: boolean;
  notificationPermission: BrowserNotificationPermission;
  platform: PlatformInfo;
  isSaving: boolean;
  isSendingTest: boolean;
  onToggle: (enabled: boolean) => Promise<boolean>;
  onChangeMinutes: (minutes: number) => Promise<boolean>;
  onUpdateIshaBedtime: (opts: { enabled?: boolean; bedtime?: string }) => Promise<boolean>;
  onSendTest: () => Promise<boolean>;
  onOpenInstallGuide: () => void;
}

export const ReminderSettingsCard: React.FC<ReminderSettingsCardProps> = ({
  enabled,
  minutesBeforeEnd,
  ishaBedtimeEnabled,
  ishaBedtime,
  use24Hour,
  devicePushSubscribed,
  notificationPermission,
  platform,
  isSaving,
  isSendingTest,
  onToggle,
  onChangeMinutes,
  onUpdateIshaBedtime,
  onSendTest,
  onOpenInstallGuide,
}) => {
  const [customText, setCustomText] = useState(String(minutesBeforeEnd));
  const [inputError, setInputError] = useState<string | null>(null);

  useEffect(() => {
    setCustomText(String(minutesBeforeEnd));
    setInputError(null);
  }, [minutesBeforeEnd]);

  const capabilities = useMemo(
    () => getNotificationCapabilities(platform, { permission: notificationPermission }),
    [notificationPermission, platform]
  );

  const parsedCustom = customText.trim() === '' ? NaN : Number.parseInt(customText, 10);
  const customDirty = Number.isInteger(parsedCustom) && parsedCustom !== minutesBeforeEnd;

  const statusBadge = useMemo(() => {
    if (enabled && devicePushSubscribed) {
      return { label: 'Active · Push', className: 'badge badge-primary' };
    }
    if (enabled) {
      return { label: 'Active · In-app', className: 'badge badge-secondary' };
    }
    if (notificationPermission === 'denied') {
      return { label: 'Blocked', className: 'badge badge-secondary' };
    }
    return { label: 'Off', className: 'badge badge-secondary' };
  }, [devicePushSubscribed, enabled, notificationPermission]);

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
    await onChangeMinutes(parsedCustom);
  };

  const minuteWord = minutesBeforeEnd === 1 ? 'minute' : 'minutes';
  const toggleDisabled =
    isSaving || capabilities.needsIOSHomeScreenInstall || !capabilities.notificationSupported;

  return (
    <section className="card settings-card-stack">
      <div className="reminder-card-header">
        <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
          {enabled ? (
            <Bell size={18} className="text-primary" aria-hidden="true" />
          ) : (
            <BellOff size={18} className="text-muted" aria-hidden="true" />
          )}
          <h2 className="ss-section-title">Prayer Reminders</h2>
        </div>
        <span className={statusBadge.className} style={{ fontSize: 12 }}>
          {statusBadge.label}
        </span>
      </div>

      {/* Main on/off switch row */}
      <div className="reminder-switch-row">
        <div className="reminder-switch-copy">
          <span className="reminder-switch-title">Remind before prayer ends</span>
          <span className="field-hint">
            Only notifies you if you haven&apos;t logged the prayer yet.
          </span>
        </div>
        <button
          type="button"
          role="switch"
          aria-checked={enabled}
          aria-label="Enable prayer-end reminder notifications"
          className={`ios-switch ${enabled ? 'ios-switch-on' : ''}`}
          disabled={toggleDisabled}
          onClick={() => void onToggle(!enabled)}
        >
          <span className="ios-switch-thumb" />
        </button>
      </div>

      {/* Platform / permission guidance banners */}
      {capabilities.needsIOSHomeScreenInstall && (
        <div className="reminder-callout">
          <div className="reminder-callout-text">
            <Info size={16} className="text-primary" style={{ flexShrink: 0, marginTop: 2 }} />
            <span>
              On {platform.isIPad ? 'iPad' : 'iPhone'}, install Salawat to your Home Screen first to
              receive background prayer reminder notifications.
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
            notification settings, then turn reminders on again.
          </p>
        )}

      <hr className="ss-divider" />

      {/* Lead-time presets + custom input */}
      <div className="field" style={{ gap: 8 }}>
        <span className="field-label">Remind me before prayer time ends</span>
        <div className="chip-row" role="group" aria-label="Reminder lead time presets">
          {REMINDER_PRESET_MINUTES.map((preset) => {
            const selected = minutesBeforeEnd === preset;
            return (
              <button
                key={preset}
                type="button"
                className={`chip ss-tabular ${selected ? 'chip-selected' : ''}`}
                aria-pressed={selected}
                disabled={isSaving}
                onClick={() => void onChangeMinutes(preset)}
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
              aria-label="Custom reminder minutes before prayer ends"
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

        {inputError ? (
          <span className="field-hint text-error" role="alert">
            {inputError}
          </span>
        ) : (
          <span className="field-hint">
            Alerts fire <strong>{minutesBeforeEnd} {minuteWord}</strong> before each unlogged prayer
            window closes (allowed: {MIN_REMINDER_MINUTES}–{MAX_REMINDER_MINUTES} min).
          </span>
        )}
      </div>

      <hr className="ss-divider" />

      {/* Isha Bedtime */}
      <IshaBedtimeSection
        enabled={ishaBedtimeEnabled}
        bedtime={ishaBedtime}
        minutesBeforeEnd={minutesBeforeEnd}
        use24Hour={use24Hour}
        isSaving={isSaving}
        onToggle={(nextEnabled) => onUpdateIshaBedtime({ enabled: nextEnabled })}
        onChangeBedtime={(nextBedtime) => onUpdateIshaBedtime({ bedtime: nextBedtime })}
      />

      {enabled && (
        <button
          type="button"
          className="btn btn-secondary btn-full"
          disabled={isSendingTest || isSaving}
          onClick={() => void onSendTest()}
        >
          <BellRing size={17} />
          {isSendingTest ? 'Sending Test...' : 'Send Test Notification'}
        </button>
      )}
    </section>
  );
};
